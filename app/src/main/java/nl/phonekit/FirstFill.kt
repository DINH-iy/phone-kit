package nl.phonekit

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore

/**
 * Fills the pages the first time, from the apps that are on the phone, in the same order as in the design.
 * It only looks at names of apps and at what kind of app they say they are.
 */
class FirstFill(private val c: Context, private val apps: List<App>) {
    /** A place on the main page: one app, or a folder when there is a [folder] name. [words] are parts of package names. */
    private class Slot(val folder: String?, words: String, val category: Int = NONE) {
        val words = words.split(' ').filter { it.isNotEmpty() }
    }

    private val used = HashSet<App>()

    fun make(): Desk {
        val dock = List(DOCK.size) { pick(DOCK[it])?.key.orEmpty() }
        val top = pick(MUSIC)?.key
        // Single apps choose first, so they don't end up in a folder.
        val singles = MAIN.filter { it.folder == null }.associateWith { pick(it)?.key }
        // Tools chooses last: it takes everything from Google that has no better place.
        val folders = MAIN.filter { it.folder != null }.sortedBy { it.folder == TOOLS }
            .associateWith { slot -> apps.filter { it !in used && fits(it, slot) }.also { used += it } }
        val made = ArrayList<Folder>()
        val items = MAIN.mapNotNull { slot ->
            val inside = folders[slot].orEmpty()
            when {
                slot.folder == null -> singles[slot]
                inside.size < 2 -> inside.firstOrNull()?.key
                else -> "#f${made.size}".also { made += Folder(it.drop(1), slot.folder, inside.map { a -> a.key }) }
            }
        }
        val rest = apps.filter { it !in used }.map { it.key }
        val pages = listOf(DeskPage("left", Kind.LEFT), DeskPage("main", Kind.MAIN))
        return Desk(pages, "main", items + rest, made, top, dock).roomy()
    }

    /** The best app for a place in the dock, for when the app that was there is gone. */
    fun dock(place: Int): App? = pick(DOCK[place])
    fun music(): App? = pick(MUSIC)

    private fun pick(slot: Slot): App? {
        val free = apps.filter { it !in used }
        val usual = usual(slot)
        val found = free.find { it.component.packageName == usual }
            ?: slot.words.firstNotNullOfOrNull { w -> free.find { w in it.name } }
            ?: free.find { slot.category != NONE && category(it) == slot.category }
        return found?.also { used += it }
    }

    /** The app Android itself opens for this. */
    private fun usual(slot: Slot): String? {
        val i = when (slot) {
            DOCK[0] -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            DOCK[1] -> Intent(Intent.ACTION_DIAL)
            DOCK[3] -> Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
            DOCK[4] -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            else -> return null
        }
        return c.packageManager.resolveActivity(i, 0)?.activityInfo?.packageName
    }

    private fun fits(a: App, slot: Slot) = slot.words.any { it in a.name } || slot.category != NONE && category(a) == slot.category

    private val App.name get() = component.packageName.lowercase()

    /** Google's own apps say odd things here: its search app calls itself a video app. */
    private fun category(a: App) =
        if (a.name.startsWith("com.google.") || a.name.startsWith("com.android.")) NONE
        else runCatching { c.packageManager.getApplicationInfo(a.component.packageName, 0).category }.getOrDefault(NONE)

    private companion object {
        const val NONE = ApplicationInfo.CATEGORY_UNDEFINED
        const val TOOLS = "Tools"

        val MUSIC = Slot(null, "spotify youtube.music deezer tidal soundcloud .music", ApplicationInfo.CATEGORY_AUDIO)

        /** Camera, phone, files, browser and clock. */
        val DOCK = listOf(
            Slot(null, "camera"),
            Slot(null, "dialer .phone"),
            Slot(null, "nbu.files documentsui myfiles filemanager"),
            Slot(null, "android.chrome firefox browser brave opera duckduckgo"),
            Slot(null, "deskclock clock"),
        )

        val MAIN = listOf(
            Slot(null, "odido tmobile t_mobile kpn vodafone simyo lebara hollandsnieuwe youfone simpel nl.ben"),
            Slot(null, "buienradar buienalarm weerplaza weeronline knmi weather meteo"),
            Slot(
                "Bankieren", "com.ing. nl.ing rabobank rabo. abnamro snsbank asnbank regiobank bunq knab triodos revolut n26 " +
                    "paypal transferwise tikkie klarna walletnfc wallet digid creditcard banking",
            ),
            Slot(
                "Reizen", "maps nl.ns. 9292 ubercab bolt. flitsmeister anwb booking airbnb klm transavia waze skyscanner " +
                    "trainline tripadvisor ovfiets ovpay swapfiets fietsersbond parkmobile yellowbrick",
                ApplicationInfo.CATEGORY_MAPS,
            ),
            Slot(
                "Social media", "whatsapp instagram facebook snapchat musically tiktok twitter reddit linkedin discord telegram " +
                    "thoughtcrime pinterest bluesky mastodon barcelona bereal messaging tumblr twitch",
                ApplicationInfo.CATEGORY_SOCIAL,
            ),
            Slot(
                "Home control", "chromecast.app philips.lighting signify ikea tado smartthings sonos mytoon homewizard " +
                    "homeassistant tuya smartlife roborock dreame ecovacs lgeha ringapp eufy resideo miele homeconnect",
            ),
            Slot(null, "password bitwarden lastpass keepass dashlane proton.android.pass"),
            Slot(null, "nl.nos nunl nu.nl telegraaf volkskrant nrc rtlnieuws magazines", ApplicationInfo.CATEGORY_NEWS),
            Slot(null, "contacts"),
            Slot(
                "Series", "netflix primevideo avod disney com.hbo wbd videoland uitzendinggemist nl.npo ziggo viaplay skyshowtime plexapp " +
                    "crunchyroll android.youtube cinema pathe",
                ApplicationInfo.CATEGORY_VIDEO,
            ),
            Slot(TOOLS, "com.google.android com.android. calculator", ApplicationInfo.CATEGORY_PRODUCTIVITY),
            Slot(
                "Werk", "outlook microsoft.teams slack us.zoom authenticator notion trello jira asana office.word office.excel " +
                    "office.powerpoint afas nmbrs dyflexis planday",
            ),
            Slot("Sporten", "strava fitbit komoot garmin health fitness runkeeper polar zwift adidas nike .sport hevy basicfit"),
            Slot(null, "degiro getbux traderepublic etoro coinbase bitvavo binance invest"),
            Slot(null, "com.android.vending"),
            Slot("Games", "", ApplicationInfo.CATEGORY_GAME),
        )
    }
}
