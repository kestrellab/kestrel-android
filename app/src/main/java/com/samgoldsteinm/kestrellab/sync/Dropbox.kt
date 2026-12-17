package com.samgoldsteinm.kestrellab.sync

import android.net.Uri
import android.util.Base64
import android.util.Log
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Dropbox, signed in by the player on Dropbox's own page in their browser (OAuth with PKCE, as the iPhone's CloudSignIn):
 * the app never sees a password, and has no secret of its own. Its app key is public by design for this kind of sign-in;
 * it comes from the build (the DROPBOX_APP_KEY secret), and is the iPhone's, so both reach the same app folder. Nothing
 * here logs a pass, a code or a file's name.
 */
object Dropbox {
    private const val TAG = "kestrel-dropbox"

    /** The app's key, letters and digits only; empty in a build without one. */
    val appKey: String get() = BuildConfig.DROPBOX_APP_KEY
    val configured get() = appKey.isNotEmpty()
    /** Where Dropbox sends the player back: the address the iPhone uses too (SyncService.redirect). */
    val redirect get() = "db-$appKey://2/token"

    /** For the self-test: a stand-in for Dropbox on this device. */
    @Volatile var api = "https://api.dropboxapi.com"
    @Volatile var content = "https://content.dropboxapi.com"
    @Volatile var site = "https://www.dropbox.com"
    /** For the self-test: the key, where the build has none. */
    @Volatile var testKey: String? = null
    private val key get() = testKey ?: appKey

    /** The sign-in under way: its verifier and state, kept until Dropbox answers, in case Android closes the app meanwhile. */
    private val pendingFile get() = File(KestrelApp.context.noBackupFilesDir, "dropbox-signin.json")

    private fun random(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.let(::base64Url)
    fun base64Url(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    /** PKCE's S256 challenge for a verifier (RFC 7636). */
    fun challenge(verifier: String): String = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    /** Dropbox's page for the player to sign in on, with what the iPhone asks for. */
    fun begin(): Uri {
        val verifier = random()
        val state = random()
        pendingFile.writeText(buildJsonObject { put("verifier", verifier); put("state", state) }.toString())
        return Uri.parse("$site/oauth2/authorize").buildUpon()
            .appendQueryParameter("client_id", key)
            .appendQueryParameter("redirect_uri", "db-$key://2/token")
            .appendQueryParameter("state", state)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge(verifier))
            .appendQueryParameter("scope", "files.metadata.read files.content.read files.content.write")
            .appendQueryParameter("token_access_type", "offline")
            .build()
    }

    /** Whether an address is Dropbox sending the player back here. */
    fun isAnswer(uri: Uri?) = uri != null && uri.scheme == "db-$key" && uri.host == "2" && uri.path == "/token"

    /** Dropbox's answer: the sign-in's lasting pass, for the sync to keep. Never on the main thread. */
    fun finish(answer: Uri): String {
        val pending = runCatching { Json.parseToJsonElement(pendingFile.readText()).jsonObject }.getOrNull()
        pendingFile.delete()
        if (answer.getQueryParameter("error") != null) throw SyncProblem("Dropbox sign-in was not completed.")
        val state = pending?.get("state")?.jsonPrimitive?.contentOrNull
        val code = answer.getQueryParameter("code")
        if (pending == null || state == null || answer.getQueryParameter("state") != state || code.isNullOrEmpty())
            throw SyncProblem("Dropbox sign-in was not completed. Try again.")
        val token = token(mapOf("grant_type" to "authorization_code", "code" to code,
            "code_verifier" to pending.getValue("verifier").jsonPrimitive.content, "redirect_uri" to "db-$key://2/token"))
        return token["refresh_token"]?.jsonPrimitive?.contentOrNull
            ?: throw SyncProblem("Allow offline access so Kestrel Lab can sync between sessions.")
    }

    private fun form(fields: Map<String, String>) = fields.entries.joinToString("&") { (name, value) ->
        URLEncoder.encode(name, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
    }

    private fun token(fields: Map<String, String>): JsonObject {
        val body = form(fields + ("client_id" to key)).toByteArray()
        val connection = URL("$api/oauth2/token").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            if (status !in 200..299) {
                Log.w(TAG, "sign-in HTTP $status")
                throw SyncProblem(if (status in 400..499) "Dropbox no longer accepts this sign-in. Disconnect and connect Dropbox again."
                    else "Dropbox could not authorize Kestrel Lab. Check the connection and sync again.")
            }
            return Json.parseToJsonElement(connection.inputStream.use { String(it.readBytes()) }).jsonObject
        } finally {
            connection.disconnect()
        }
    }

    private class Pass(val token: String, val until: Long)
    private val passes = HashMap<String, Pass>()

    /** A short-lived pass from the lasting one; asked for again when Dropbox refuses the last. */
    @Synchronized
    fun pass(refresh: String, refused: Boolean = false): String {
        val known = passes[refresh]
        if (known != null && !refused && known.until > System.currentTimeMillis()) return known.token
        val answer = token(mapOf("grant_type" to "refresh_token", "refresh_token" to refresh))
        val token = answer["access_token"]?.jsonPrimitive?.contentOrNull ?: throw SyncProblem("Dropbox didn't give access. Connect again.")
        val seconds = answer["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600
        passes[refresh] = Pass(token, System.currentTimeMillis() + (seconds - 60) * 1000)
        return token
    }

    fun forget() = synchronized(this) { passes.clear() }

    /** Dropbox's argument header takes JSON with every letter past ASCII written as \uXXXX. */
    fun header(json: String): String = buildString {
        for (letter in json) if (letter.code < 0x7f) append(letter) else append("\\u%04x".format(letter.code))
    }

    /** A path in the app folder, which is one flat collection on the iPhone too: "/" is kept as "∕" (U+2215). */
    fun stored(name: String) = "/" + name.replace("/", "∕")
    fun path(stored: String) = stored.removePrefix("/").replace("∕", "/")
}

/**
 * The player's Dropbox, in Kestrel Lab's app folder there: the same flat collection the iPhone's Dropbox sync keeps
 * (Texel/Sync/AccountSyncStorage.swift), each file named by its whole path with "/" as "∕".
 */
class DropboxStore(private val refresh: String) : Store {
    private var names = HashMap<String, String>()

    /** An answer worth another try. */
    private class Busy(val wait: Long?, message: String) : IOException(message)

    /** One request, tried again when Dropbox asks for patience or the pass has run out. */
    private fun <T> call(url: String, arg: String?, type: String?, length: Long, body: ((OutputStream) -> Unit)?, missingIsFine: Boolean = false,
                         read: (InputStream?, Int) -> T): T {
        var refused = false
        var tries = 0
        while (true) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 20_000
                connection.readTimeout = 120_000
                connection.requestMethod = "POST"
                connection.setRequestProperty("Authorization", "Bearer " + Dropbox.pass(refresh, refused))
                arg?.let { connection.setRequestProperty("Dropbox-API-Arg", Dropbox.header(it)) }
                connection.doOutput = true
                // Without a type of its own, Android would say it is a form, which Dropbox turns away for a download.
                connection.setRequestProperty("Content-Type", type ?: "text/plain; charset=dropbox-cors-hack")
                connection.setFixedLengthStreamingMode(length)
                connection.outputStream.use { out -> body?.invoke(out) }
                val status = connection.responseCode
                if (status in 200..299) return connection.inputStream.use { read(it, status) }
                val words = runCatching { connection.errorStream?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
                if (status == 401 && !refused) { refused = true; continue }
                if (status == 409 && missingIsFine && "not_found" in words) return read(null, status)
                if (status == 429 || status >= 500) throw Busy(connection.getHeaderField("Retry-After")?.toLongOrNull()?.times(1000), "HTTP $status")
                Log.w("kestrel-dropbox", "HTTP $status")
                if (status == 409 && "insufficient_space" in words) throw SyncProblem("Your Dropbox is full. Free up space, then sync again.")
                throw SyncProblem("Dropbox refused (HTTP $status). Disconnect and connect again.")
            } catch (error: IOException) {
                if (++tries > 5) throw error
                Thread.sleep(maxOf(1000L shl tries, minOf((error as? Busy)?.wait ?: 0, 60_000)))
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun rpc(endpoint: String, args: JsonObject, missingIsFine: Boolean = false): JsonObject? {
        val bytes = args.toString().toByteArray()
        return call("${Dropbox.api}/2/files/$endpoint", null, "application/json", bytes.size.toLong(), { it.write(bytes) }, missingIsFine) { input, _ ->
            input?.let { Json.parseToJsonElement(String(it.readBytes())).jsonObject }
        }
    }

    override fun names(): Collection<String> {
        val found = HashMap<String, String>()
        var page = rpc("list_folder", buildJsonObject { put("path", ""); put("limit", 2000) })!!
        while (true) {
            for (entry in page["entries"]?.jsonArray.orEmpty()) {
                val file = entry.jsonObject
                if (file[".tag"]?.jsonPrimitive?.contentOrNull != "file") continue
                val stored = file["name"]?.jsonPrimitive?.contentOrNull ?: continue
                val name = Dropbox.path(stored)
                if (name.split('/').any { it.isEmpty() || it.startsWith(".") }) continue
                found.putIfAbsent(name, "/$stored")
            }
            if (page["has_more"]?.jsonPrimitive?.contentOrNull != "true") break
            page = rpc("list_folder/continue", buildJsonObject { put("cursor", page.getValue("cursor").jsonPrimitive.content) })!!
        }
        names = found
        return found.keys.toList()
    }

    private fun download(path: String, to: OutputStream) {
        call("${Dropbox.content}/2/files/download", buildJsonObject { put("path", path) }.toString(), null, 0, null) { input, _ -> input!!.copyTo(to, 1 shl 16) }
    }

    override fun text(name: String): String? {
        val path = names[name] ?: return null
        val bytes = java.io.ByteArrayOutputStream()
        download(path, bytes)
        return bytes.toString("UTF-8")
    }

    override fun open(name: String): InputStream {
        val path = names[name] ?: throw IOException("$name is gone")
        val copy = File(KestrelApp.context.cacheDir, "sync-fetch-" + UUID.randomUUID())
        try {
            copy.outputStream().use { download(path, it) }
        } catch (error: Exception) {
            copy.delete()
            throw error
        }
        return object : FileInputStream(copy) { override fun close() { super.close(); copy.delete() } }
    }

    private fun put(name: String, length: Long, body: (OutputStream) -> Unit) {
        val stored = Dropbox.stored(name)
        val arg = buildJsonObject {
            put("path", stored)
            put("mode", "overwrite")
            put("autorename", false)
            put("mute", true)
        }.toString()
        call("${Dropbox.content}/2/files/upload", arg, "application/octet-stream", length, body) { input, _ -> input?.readBytes() }
        names[name] = stored
    }

    override fun write(name: String, text: String) {
        val bytes = text.toByteArray()
        put(name, bytes.size.toLong()) { it.write(bytes) }
    }

    /** One request each: every file here is at most a 32 MB piece (Blob.PART), within what Dropbox takes in one. */
    override fun upload(name: String, file: File, at: (Long) -> Unit) = put(name, file.length()) { out -> file.inputStream().use { it.copyCounting(out, at) } }

    override fun delete(name: String) {
        val path = names.remove(name) ?: return
        rpc("delete_v2", buildJsonObject { put("path", path) }, missingIsFine = true)
    }

    /** Asking would need the account's details, which the sign-in doesn't ask for (as on the iPhone). */
    override fun room(): Long? = null
}
