package com.samgoldsteinm.kestrellab.library

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Game manuals from ScreenScraper.fr, found by console plus the game file's name, size and checksum, as the iPhone app
 * finds them. Its API wants the program's own login, which a build gets from CI's secrets, and takes the player's free
 * account too, for a daily allowance of their own.
 *
 * Its addresses carry the logins, the ones it answers with included: no address, and no exception that may quote one, is
 * ever logged or shown.
 */
object ScreenScraper {
    private const val NAME = "KestrelLab"

    class Login(val user: String, val password: String)

    /** Null in a copy built without it: looking for manuals online is off there. */
    private val developer: Login? by lazy {
        fun plain(value: String) = String(Base64.decode(value, Base64.DEFAULT))
        val user = plain(BuildConfig.SCREENSCRAPER_ID).trim()
        val password = plain(BuildConfig.SCREENSCRAPER_PASSWORD)
        if (user.isEmpty() || password.isEmpty()) null else Login(user, password)
    }
    val ready: Boolean get() = developer != null

    // ---- The player's own account ---------------------------------------------------------------------------------

    private const val KEY = "kestrel.screenscraper"
    private val store by lazy { KestrelApp.context.getSharedPreferences("screenscraper", Context.MODE_PRIVATE) }
    private var known: Login? = null
    private var looked = false

    /** Kept on this device only, locked with a key that never leaves it. */
    var account: Login?
        get() {
            if (!looked) {
                looked = true
                known = runCatching {
                    val parts = store.getString("login", null)?.split(' ') ?: return@runCatching null
                    val (nonce, locked) = parts.map { Base64.decode(it, Base64.NO_WRAP) }
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, lock(), GCMParameterSpec(128, nonce)) }
                    val text = String(cipher.doFinal(locked))
                    Login(text.substringBefore('\n'), text.substringAfter('\n'))
                }.getOrNull()
            }
            return known
        }
        set(value) {
            looked = true
            known = value
            if (value == null) return store.edit { remove("login") }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, lock()) }
            val locked = cipher.doFinal("${value.user}\n${value.password}".toByteArray())
            store.edit { putString("login", listOf(cipher.iv, locked).joinToString(" ") { Base64.encodeToString(it, Base64.NO_WRAP) }) }
        }

    private fun lock(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(KEY, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    // ---- Consoles -------------------------------------------------------------------------------------------------

    /** ScreenScraper's number for a console; null when it has no list for it. */
    fun console(system: GameSystem, extension: String): Int? = when (system) {
        GameSystem.Genesis -> 1
        GameSystem.SegaCd -> 20
        GameSystem.Msx -> 113
        GameSystem.MasterSystem -> 2
        GameSystem.Nes -> 3
        GameSystem.Snes -> 4
        GameSystem.GameBoy -> 9
        GameSystem.GameBoyColor -> 10
        GameSystem.VirtualBoy -> 11
        GameSystem.GameBoyAdvance -> 12
        GameSystem.N64 -> 14
        GameSystem.Ds -> 15
        GameSystem.Saturn -> 22
        GameSystem.Dreamcast -> 23
        GameSystem.GameGear -> 21
        // The black-and-white machines have lists of their own.
        GameSystem.NeoGeoPocket -> if (extension == "ngp") 25 else 82
        GameSystem.WonderSwan -> if (extension == "ws") 45 else 46
        GameSystem.Atari2600 -> 26
        GameSystem.Jaguar -> 27
        GameSystem.Lynx -> 28
        GameSystem.PcEngine -> 31
        GameSystem.Atari5200 -> 40
        GameSystem.Atari7800 -> 41
        GameSystem.ColecoVision -> 48
        GameSystem.GameAndWatch -> 52
        GameSystem.SuperCassetteVision -> 67
        GameSystem.Ps1 -> 57
        GameSystem.Ps2 -> 58
        GameSystem.Psp -> 61
        GameSystem.Vita -> 62
        GameSystem.GameCube -> 13
        GameSystem.Wii -> 16
        GameSystem.WiiU -> 18
        GameSystem.Xbox -> 32
        GameSystem.Switch -> 225
        GameSystem.N3ds -> 17
        GameSystem.ChannelF -> 80
        GameSystem.MegaDuck -> 90
        GameSystem.Vectrex -> 102
        GameSystem.Odyssey2 -> 104
        GameSystem.Sg1000 -> 109
        GameSystem.Intellivision -> 115
        GameSystem.NeoGeo -> 142
        GameSystem.NeoGeoCd -> 70
        GameSystem.Supervision -> 207
        GameSystem.PokemonMini -> 211
        GameSystem.Tic80 -> 222
        GameSystem.Pico8 -> 234
        GameSystem.CreatiVision -> 241
        GameSystem.Arduboy -> 263
        else -> null
    }

    // ---- Looking --------------------------------------------------------------------------------------------------

    enum class Trouble { NotSetUp, UnknownConsole, UnknownGame, NoManual, Login, Busy, Unreachable }

    class Failure(val trouble: Trouble, detail: String = "") : Exception(when (trouble) {
        Trouble.NotSetUp -> "This copy of Kestrel Lab was built without ScreenScraper's login, so it can't look for manuals."
        Trouble.UnknownConsole -> "ScreenScraper has no list for this console."
        Trouble.UnknownGame -> "ScreenScraper doesn't know this game file."
        Trouble.NoManual -> "ScreenScraper has no manual for this game yet."
        Trouble.Login -> "ScreenScraper refused the login: $detail"
        Trouble.Busy -> "ScreenScraper is busy: $detail"
        Trouble.Unreachable -> "ScreenScraper couldn't be reached. Check the connection and try again."
    })

    /** What the account may still do, as each answer says it. Null for what the answer left out. */
    class Limits(val threads: Int?, val perMinute: Int?, val today: Int?, val perDay: Int?, val missesToday: Int?, val missesPerDay: Int?)
    class Manual(val address: String, val region: String, val size: Long)
    class Found(val manuals: List<Manual>, val limits: Limits?, val failure: Failure?)

    /** Files up to this size are read for their checksum, which tells one copy of a game from another. */
    private const val MOST_HASHED = 96L shl 20

    suspend fun look(game: Game): Found = withContext(Dispatchers.IO) {
        val number = console(game.system, game.extension) ?: return@withContext Found(emptyList(), null, Failure(Trouble.UnknownConsole))
        // A disc is known by its name: its checksum is of the whole disc, not of the file that lists its tracks.
        val sum = if (game.system !in Discs.systems && game.size in 1..MOST_HASHED) runCatching { Library.stream(game).use(::md5) }.getOrNull() else null
        look(number, game.fileName, game.size, sum)
    }

    /** One search: the game's manuals, the player's own region first. Away from the main thread. */
    suspend fun look(console: Int, file: String, size: Long, md5: String?): Found {
        val login = developer ?: return Found(emptyList(), null, Failure(Trouble.NotSetUp))
        val asked = listOfNotNull("devid" to login.user, "devpassword" to login.password, "softname" to NAME, "output" to "json",
            "systemeid" to console.toString(), "romtype" to "rom", "romnom" to file, "romtaille" to size.toString(), md5?.let { "md5" to it },
            account?.let { "ssid" to it.user }, account?.let { "sspassword" to it.password })
        val address = "https://api.screenscraper.fr/api2/jeuInfos.php?" +
            asked.joinToString("&") { (key, value) -> key + "=" + URLEncoder.encode(value, "UTF-8").replace("+", "%20") }
        return try {
            read(open(address) { String(it.readBytes()) })
        } catch (failure: Failure) {
            Found(emptyList(), null, failure)
        }
    }

    internal fun read(body: String): Found {
        val answer = runCatching { (Json.parseToJsonElement(body) as JsonObject)["response"] as JsonObject }.getOrNull()
            // Closed or overloaded, it can answer with a line of text instead.
            ?: return Found(emptyList(), null, if (closed(body)) Failure(Trouble.Busy, words(body)) else Failure(Trouble.UnknownGame))
        fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        val limits = (answer["ssuser"] as? JsonObject)?.let { user ->
            fun number(key: String) = user.text(key)?.trim()?.toIntOrNull()
            Limits(number("maxthreads"), number("maxrequestspermin"), number("requeststoday"), number("maxrequestsperday"),
                number("requestskotoday"), number("maxrequestskoperday"))
        }
        val game = answer["jeu"] as? JsonObject ?: return Found(emptyList(), limits, Failure(Trouble.UnknownGame))
        val order = listOf(Locale.getDefault().country.lowercase(), "us", "wor", "uk", "eu", "ss", "jp")
        val manuals = (game["medias"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { it.text("type") == "manuel" }
            .mapNotNull { media -> media.text("url")?.let { Manual(it, media.text("region").orEmpty(), media.text("size")?.toLongOrNull() ?: 0) } }
            .sortedBy { order.indexOf(it.region).let { place -> if (place < 0) order.size else place } }
        return Found(manuals, limits, if (manuals.isEmpty()) Failure(Trouble.NoManual) else null)
    }

    /** Puts a manual in `into`. A Failure when it can't be had, or isn't a PDF. */
    suspend fun fetch(manual: Manual, into: File) = withContext(Dispatchers.IO) {
        try {
            open(manual.address) { from ->
                into.outputStream().use { out ->
                    val block = ByteArray(65536)
                    while (true) {
                        ensureActive()
                        val count = from.read(block)
                        if (count < 0) break
                        out.write(block, 0, count)
                    }
                }
            }
            val start = ByteArray(4)
            val whole = into.inputStream().use { it.read(start) } == 4 && String(start, Charsets.ISO_8859_1) == "%PDF"
            if (!whole) throw Failure(Trouble.NoManual)
        } catch (error: Throwable) {
            into.delete()
            throw if (error is Failure && error.trouble == Trouble.UnknownGame) Failure(Trouble.NoManual) else error
        }
    }

    private fun <T> open(address: String, use: (InputStream) -> T): T {
        val connection = try {
            URL(address.replaceFirst("http://", "https://")).openConnection() as HttpURLConnection
        } catch (_: java.io.IOException) {
            throw Failure(Trouble.Unreachable)
        }
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", NAME)
            val status = connection.responseCode
            if (status == 200) return connection.inputStream.use(use)
            val body = runCatching { connection.errorStream?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
            throw Failure(when (status) {
                404 -> Trouble.UnknownGame
                // Also how it says that it is closed to visitors while it is overloaded.
                401 -> if (closed(body)) Trouble.Busy else Trouble.Login
                403, 426 -> Trouble.Login
                423, 429, 430, 431, 503 -> Trouble.Busy
                else -> Trouble.Unreachable
            }, words(body).ifEmpty { "HTTP $status" })
        } catch (_: java.io.IOException) {
            // Its own words may quote the address.
            throw Failure(Trouble.Unreachable)
        } finally {
            connection.disconnect()
        }
    }

    /** The answer's first words, unless they quote a login. */
    private fun words(body: String): String {
        val text = body.take(300).replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
        val secrets = listOfNotNull(developer, account).flatMap { listOf(it.user, it.password) }
        return if (secrets.any { it.isNotEmpty() && it in text }) "" else text
    }

    private fun closed(body: String) = body.take(300).lowercase().let { text ->
        listOf("api closed", "api fermé", "api ferme", "fermée", "closed for", "surcharg", "overload").any { it in text }
    }

    private fun md5(from: InputStream): String {
        val sum = MessageDigest.getInstance("MD5")
        val block = ByteArray(1 shl 16)
        while (true) {
            val count = from.read(block)
            if (count < 0) break
            sum.update(block, 0, count)
        }
        return sum.digest().joinToString("") { "%02x".format(it) }
    }
}
