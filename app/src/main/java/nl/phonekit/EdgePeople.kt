package nl.phonekit

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.provider.Settings
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import java.text.Collator
import java.text.Normalizer
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.phonekit.EdgeStore.panelPeople

// The contacts in the side panel. They stay on the phone, and are only read while the panel shows them.

/** [key] is Android's own lasting name for a contact. [changed] is when something about them last changed. */
data class Person(val key: String, val name: String, val photo: String?, val star: Boolean, val changed: Long) {
    /** Under which letter they are, or # for all others. */
    val letter: Char
        get() = Normalizer.normalize(name.trim(), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'

    val uri: Uri get() = Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, key)
}

/** A phone number, and [kind] is what the phone calls it, like Mobile. */
data class PhoneNumber(val number: String, val kind: String)

/** Somebody who was put in the panel. */
data class Friend(val person: Person, val photo: Bitmap?, val numbers: List<PhoneNumber>)

object People {
    @Volatile private var last = emptyList<Friend>()

    fun kept(size: Int) = last.takeIf { all -> all.all { it.photo == null || it.photo.width == size } }.orEmpty()

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Everybody with a phone number. Slow, like everything below: not on the main thread. */
    fun all(c: Context): List<Person> = c.contentResolver.query(
        Contacts.CONTENT_URI, arrayOf(
            Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.PHOTO_URI, Contacts.STARRED, Contacts.CONTACT_LAST_UPDATED_TIMESTAMP,
        ), "${Contacts.HAS_PHONE_NUMBER} = 1", null, null,
    )?.use { r ->
        List(r.count) {
            r.moveToNext()
            Person(r.getString(0), r.getString(1).orEmpty(), r.getString(2), r.getInt(3) == 1, r.getLong(4))
        }
    }.orEmpty().filter { it.name.isNotBlank() }.sortedWith(compareBy<Person> { it.letter != '#' }.thenBy(Collator.getInstance()) { it.name })

    /** The people in the panel. To start with those with a star in the contacts app. */
    @Synchronized
    fun load(c: Context, size: Int): List<Friend> {
        if (!allowed(c)) return emptyList()
        val all = all(c)
        val saved = c.panelPeople ?: all.filter { it.star }.take(STARS).map { it.key }
        val here = all.associateBy { it.key }
        // Android can give a contact another key, like after a new name. It still knows who the old one was.
        val found = saved.associateWith { here[it] ?: here[now(c, it)] }
        val keys = saved.map { found[it]?.key ?: it }.distinct()
        if (keys != c.panelPeople) c.panelPeople = keys
        val old = kept(size).associateBy { it.person }
        return keys.mapNotNull(here::get).map { old[it] ?: Friend(it, photo(c, it, size), numbers(c, it)) }.also { last = it }
    }

    private fun now(c: Context, key: String): String? = runCatching {
        c.contentResolver.query(Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, key), arrayOf(Contacts.LOOKUP_KEY), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    fun photo(c: Context, p: Person, size: Int): Bitmap? = p.photo?.let {
        runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, Uri.parse(it))) { d, _, _ -> d.setTargetSize(size, size) }
        }.getOrNull()
    }

    /** The number they are normally called on comes first. The same one can be there more than once, from other apps. */
    private fun numbers(c: Context, p: Person): List<PhoneNumber> = c.contentResolver.query(
        Phone.CONTENT_URI, arrayOf(Phone.NUMBER, Phone.TYPE, Phone.LABEL), "${Phone.LOOKUP_KEY} = ?", arrayOf(p.key),
        "${Phone.IS_SUPER_PRIMARY} DESC, ${Phone.IS_PRIMARY} DESC, ${Phone._ID}",
    )?.use { r ->
        List(r.count) {
            r.moveToNext()
            PhoneNumber(r.getString(0).orEmpty(), Phone.getTypeLabel(c.resources, r.getInt(1), r.getString(2)).toString())
        }
    }.orEmpty().filter { it.number.isNotBlank() }.let { all ->
        // 06 and +316 are only the same when it is known which country this is.
        val country = c.getSystemService(TelephonyManager::class.java).run { simCountryIso.ifEmpty { networkCountryIso } }
            .ifEmpty { c.resources.configuration.locales[0].country }.uppercase()
        all.filterIndexed { i, n -> all.take(i).none { PhoneNumberUtils.areSamePhoneNumber(it.number, n.number, country) } }
    }

    private const val STARS = 6
}

/** Somebody's photo, or else the first letter of their name on a colour of their own. */
@SuppressLint("ViewConstructor")
class Face(c: Context) : View(c) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        typeface = figtree(c, 600)
        textAlign = Paint.Align.CENTER
    }
    private var letter = ""
    private var photo: Bitmap? = null

    fun show(p: Person, photo: Bitmap?) {
        this.photo = photo
        letter = p.name.trim().run { if (isEmpty()) "" else substring(0, offsetByCodePoints(0, 1)) }.uppercase()
        val (back, front) = COLOURS[p.name.hashCode().mod(COLOURS.size)]
        shape(context.getColor(back), 100f)
        pen.color = context.getColor(front)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        photo?.let { return canvas.drawBitmap(it, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), pen) }
        pen.textSize = height * .42f
        canvas.drawText(letter, width / 2f, height / 2f - (pen.ascent() + pen.descent()) / 2, pen)
    }

    private companion object {
        val COLOURS = listOf(
            android.R.color.system_accent1_200 to android.R.color.system_accent1_900,
            android.R.color.system_accent3_200 to android.R.color.system_accent3_900,
            android.R.color.system_accent2_200 to android.R.color.system_accent2_900,
            android.R.color.system_accent1_600 to android.R.color.system_accent1_50,
            android.R.color.system_accent3_600 to android.R.color.system_accent3_50,
        )
    }
}

@SuppressLint("ViewConstructor")
class PersonCell(c: Context, kit: Kit, private val face: Face = Face(c)) : Cell(c, kit, 8f, 5f, face, 57f) {
    init {
        name.ellipsize = TextUtils.TruncateAt.END
    }

    fun show(p: Person, photo: Bitmap?, chosen: Boolean? = null) {
        face.show(p, photo)
        show(p.key, p.name, chosen)
    }
}

/** The people that were put in the panel. */
@SuppressLint("ViewConstructor")
class PeoplePane(c: Context, private val kit: Kit, dots: Dots, private val open: (PersonCell, Friend) -> Unit, change: () -> Unit) :
    CheckedPane<Friend>(c, kit, dots, "Add or remove contacts", change, People.kept(c.resources.px(FACE))) {
    override var keys: List<String>
        get() = context.panelPeople.orEmpty()
        set(v) {
            context.panelPeople = v
        }

    override fun load() = People.load(context, px(FACE))
    override fun key(item: Friend) = item.person.key
    override fun cell(item: Friend) = PersonCell(context, kit).apply {
        show(item.person, item.photo)
        button(item.person.name) { open(this, item) }
    }
}

/** Everybody with a phone number. */
@SuppressLint("ViewConstructor")
class ChoosePeople(c: Context, private val kit: Kit, done: () -> Unit) :
    Chooser<Person>(c, kit, c.panelPeople.orEmpty(), Person::key, done) {
    private val photos = HashMap<Person, Bitmap>()
    private val letters = Letters(c, kit) { letter -> grid.setSelection(all.indexOfFirst { it.letter == letter }) }
    private var scope: CoroutineScope? = null

    init {
        // The letters take their place from the sides of the names.
        grid.setPadding(0, 0, px(20f), px(15f))
        addView(letters, LayoutParams(px(28f), MATCH_PARENT, Gravity.RIGHT).apply { setMargins(0, px(56f), 0, px(15f)) })
    }

    override fun cell(item: Person, old: View?, chosen: Boolean) =
        (old as? PersonCell ?: PersonCell(context, kit)).apply { show(item, photos[item], chosen) }

    override fun save(chosen: List<String>, added: String?) {
        context.panelPeople = chosen
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scope = MainScope().apply {
            launch {
                all = withContext(Dispatchers.IO) {
                    People.load(context, px(FACE))
                    People.all(context)
                }
                tick(context.panelPeople.orEmpty())
                letters.show(all.map { it.letter }.distinct())
                for (some in all.filter { it.photo != null }.chunked(12)) {
                    val made = withContext(Dispatchers.IO) { some.map { it to People.photo(context, it, px(FACE)) } }
                    for ((person, photo) in made) if (photo != null) photos[person] = photo
                    refresh()
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        scope?.cancel()
        super.onDetachedFromWindow()
    }
}

/** The first letters of all names along the side. The list goes to the one that the finger is on. */
@SuppressLint("ViewConstructor")
private class Letters(c: Context, kit: Kit, private val go: (Char) -> Unit) : View(c) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = kit.text
        typeface = figtree(c, 600)
        textAlign = Paint.Align.CENTER
    }
    private var all = emptyList<Char>()
    private var at = -1

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO // TalkBack goes through the list itself.
    }

    /** With just a few names the letters are of no use. */
    fun show(letters: List<Char>) {
        all = letters
        visibility = if (letters.size < 5) GONE else VISIBLE
        invalidate()
    }

    private fun step() = min(px(24f).toFloat(), height.toFloat() / all.size)

    override fun onDraw(canvas: Canvas) {
        val step = step()
        pen.textSize = min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics), step * .8f)
        val middle = (pen.ascent() + pen.descent()) / 2
        all.forEachIndexed { i, letter -> canvas.drawText(letter.toString(), width / 2f, step * (i + .5f) - middle, pen) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = (e.y / step()).toInt().coerceIn(all.indices)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (e.y > step() * all.size) return false
                parent.requestDisallowInterceptTouchEvent(true)
                at = -1
            }
            MotionEvent.ACTION_MOVE -> Unit
            else -> return true
        }
        if (i != at) go(all[i])
        at = i
        return true
    }
}

private const val FACE = 57f

/** What the side panel has to ask before it can do something, and the panel that needs it. */
enum class Ask(val pane: Pane, vararg val rights: String) {
    /** For the compass. */
    PLACE(Pane.TOOLS, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
    /** Without the second one the phone app opens with the number filled in. */
    PEOPLE(Pane.PEOPLE, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE),
}

/** Invisible. Only there because Android wants to ask something from a screen, not from the side panel. */
class AskActivity : Activity() {
    private val ask get() = Ask.valueOf(intent.getStringExtra(WHAT)!!)
    private var asked = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        asked = SystemClock.uptimeMillis()
        if (state == null) requestPermissions(ask.rights, 1)
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, answers: IntArray) {
        finish()
        val yes = checkSelfPermission(ask.rights[0]) == PackageManager.PERMISSION_GRANTED
        val panel = EdgePanel.current
        when {
            yes && ask == Ask.PEOPLE -> panel?.choose(ask.pane)
            // After saying no twice Android doesn't ask any more. Then only the settings can change it.
            !yes && SystemClock.uptimeMillis() - asked < 400 ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            else -> panel?.open(ask.pane)
        }
    }

    companion object {
        private const val WHAT = "what"
        fun intent(c: Context, ask: Ask): Intent = Intent(c, AskActivity::class.java).putExtra(WHAT, ask.name)
    }
}
