package nl.phonekit

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiopolicy.AudioPolicy
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process

/**
 * Who may play. Normally an app that starts to play makes all others stop. Here that is only so for apps on the same
 * device: a video on the phone doesn't stop the music on the speaker. A phone call or an alarm stops both, as always.
 *
 * Part of [SoundHelper]. Android asks this, and does it by itself again when the helper stops.
 */
class SoundFocus(private val context: Context, private val audio: AudioManager, private val log: (String) -> Unit) {
    /**
     * An app that plays, or that waits until another one is done. [lost] is what it was told last, 0 while it may play.
     * An [old] one played before this started. Android only lets us stop those, not pause them.
     */
    private class Turn(val who: AudioFocusInfo, var lost: Int = 0, val old: Boolean = false) {
        val id: String get() = who.clientId
    }

    /** The one whose turn it is last. */
    private val turns = mutableListOf<Turn>()
    private var policy: Any? = null

    /** The apps that play on the other device. Empty when every app that starts has to stop the others, as always. */
    private var apart = emptySet<Int>()

    /** Apps wait for the answer, so this has its own thread. */
    private val thread by lazy { Handler(HandlerThread("focus").apply { start() }.looper) }

    fun set(new: Set<Int>) = thread.post {
        if (new.isEmpty()) join() else {
            if (policy == null) start()
            apart = new
        }
        leave()
    }.let { }

    private fun start() {
        runCatching {
            val builder = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val b = builder.getConstructor(Context::class.java).newInstance(context)
            builder.getMethod("setLooper", Looper::class.java).invoke(b, thread.looper)
            builder.getMethod("setAudioPolicyFocusListener", AudioPolicy.AudioPolicyFocusListener::class.java).invoke(b, listener)
            builder.getMethod("setIsAudioFocusPolicy", Boolean::class.java).invoke(b, true)
            val made = builder.getMethod("build").invoke(b)
            val done = AudioManager::class.java.getMethod("registerAudioPolicy", AudioPolicy::class.java).invoke(audio, made)
            check(done == 0) { "answer $done" }
            policy = made
            @Suppress("UNCHECKED_CAST")
            val playing = AudioPolicy::class.java.getMethod("getFocusStack").invoke(made) as List<AudioFocusInfo>
            turns += playing.map { Turn(it, old = true) }
        }.onFailure { log("not at the same time: ${it.cause ?: it}") }
    }

    /** From now on only one app plays. Of two that play now, the chosen one goes on. */
    private fun join() {
        val (chosen, others) = turns.filterNot { everywhere(it.who) }.partition { it.who.clientUid in apart }
        apart = emptySet()
        if (chosen.any { it.lost == 0 }) for (t in others) {
            tell(t, AudioManager.AUDIOFOCUS_LOSS)
            turns.remove(t)
        }
    }

    /**
     * Android can't take over what is playing now. So this goes on until that is done, and does what Android would do.
     * The [Turn.old] ones Android still knows.
     */
    private fun leave() {
        val p = policy ?: return
        if (apart.isNotEmpty() || turns.any { !it.old }) return
        turns.clear()
        policy = null
        runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", AudioPolicy::class.java).invoke(audio, p) }
            .onFailure { log("still decides who plays: ${it.cause ?: it}") }
    }

    private val listener = object : AudioPolicy.AudioPolicyFocusListener() {
        override fun onAudioFocusRequest(afi: AudioFocusInfo, requestResult: Int) {
            val answer = runCatching { ask(afi) }.onFailure { log("$it") }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            manager("setFocusRequestResult", afi, answer)
        }

        override fun onAudioFocusAbandon(afi: AudioFocusInfo) {
            done(afi)
            leave()
        }
    }

    private fun ask(who: AudioFocusInfo): Int {
        val before = turns.find { it.id == who.clientId }
        turns.remove(before)
        val call = turns.indexOfFirst { call(it.who) }
        if (call >= 0 && !call(who)) {
            // During a phone call nobody else gets a turn. Whoever can wait, gets it after the call.
            if (who.flags and WAITS == 0) return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            turns.add(call, Turn(who, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))
            return AudioManager.AUDIOFOCUS_REQUEST_DELAYED
        }
        val loss = when (who.gainRequest) {
            AudioManager.AUDIOFOCUS_GAIN -> AudioManager.AUDIOFOCUS_LOSS
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK -> AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
            else -> AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        }
        for (t in turns.filter { together(it.who, who) }) {
            // Stopping is -1, pausing -2 and playing softer -3. Who was told to stop or pause isn't told to play softer.
            if (t.lost == 0 || loss > t.lost) tell(t, loss)
            if (loss == AudioManager.AUDIOFOCUS_LOSS) turns.remove(t)
        }
        turns += Turn(who)
        return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    /** An app is done, or it is gone. The one before it may go on. */
    private fun done(who: AudioFocusInfo) {
        val t = turns.find { it.id == who.clientId } ?: return
        turns.remove(t)
        if (turns.lastOrNull()?.let { everywhere(it.who) } == true) {
            // A call that was waiting for another one.
            val next = turns.last()
            if (next.lost != 0) tell(next, AudioManager.AUDIOFOCUS_GAIN)
            return
        }
        for (device in turns.groupBy { it.who.clientUid in apart }.values) {
            val next = device.last()
            if (next.lost != 0) tell(next, AudioManager.AUDIOFOCUS_GAIN)
        }
    }

    /** Whether these two can't play at the same time. */
    private fun together(a: AudioFocusInfo, b: AudioFocusInfo) =
        everywhere(a) || everywhere(b) || (a.clientUid in apart) == (b.clientUid in apart)

    /** A call, also one in another app, the ringtone and the alarm. */
    private fun everywhere(who: AudioFocusInfo) =
        (AudioFocusInfo::class.java.getMethod("getAttributes").invoke(who) as AudioAttributes).usage in EVERYWHERE

    /** A call or a ringtone that Android itself takes care of. */
    private fun call(who: AudioFocusInfo) = everywhere(who) && who.clientUid == Process.SYSTEM_UID

    private fun tell(t: Turn, what: Int) {
        if (t.old) {
            if (what != AudioManager.AUDIOFOCUS_LOSS && what != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) return
            turns.remove(t)
            runCatching { AudioPolicy::class.java.getMethod("sendFocusLoss", AudioFocusInfo::class.java).invoke(policy, t.who) }
                .onFailure { log("doesn't stop: ${it.cause ?: it}") }
            return
        }
        t.lost = if (what == AudioManager.AUDIOFOCUS_GAIN) 0 else what
        manager("dispatchAudioFocusChange", t.who, what)
    }

    private fun manager(name: String, who: AudioFocusInfo, what: Int) {
        runCatching {
            AudioManager::class.java.getMethod(name, AudioFocusInfo::class.java, Int::class.java, AudioPolicy::class.java).invoke(audio, who, what, policy)
        }.onFailure { log("$name: ${it.cause ?: it}") }
    }

    private companion object {
        val EVERYWHERE = setOf(
            AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING,
            AudioAttributes.USAGE_NOTIFICATION_RINGTONE, AudioAttributes.USAGE_ALARM,
        )

        /** AUDIOFOCUS_FLAG_DELAY_OK, see [AudioFocusRequest.Builder.setAcceptsDelayedFocusGain]. */
        const val WAITS = 1
    }
}
