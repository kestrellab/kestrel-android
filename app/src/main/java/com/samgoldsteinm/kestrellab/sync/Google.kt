package com.samgoldsteinm.kestrellab.sync

import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Google wants the player to say yes first: this opens its own question. */
class Consent(val question: Intent) : Exception()

/** An answer worth another try. */
private class Busy(val wait: Long?, message: String) : IOException(message)

/**
 * Google Drive, read with an account that is on this device already. Android's own account manager hands out the passes, so
 * the app holds no password, no client secret and nothing of Google's code. Google knows the app by its package name and its
 * signing certificate. Nothing is logged here that names the player, their files or a pass.
 */
object Google {
    private const val SCOPE = "oauth2:https://www.googleapis.com/auth/drive.file"
    private const val KIND = "com.google"
    private const val TAG = "kestrel-drive"

    /** For the self-test: a stand-in for Google on this device, and its passes. Asked with true when the last one was refused. */
    @Volatile var host = "https://www.googleapis.com"
    @Volatile var passes: ((Boolean) -> String)? = null

    /** Android's list of the accounts on this device. Choosing one lets this app use it. */
    fun chooser(): Intent = AccountManager.newChooseAccountIntent(null, null, arrayOf(KIND), null, null, null, null)

    @Volatile private var last: String? = null
    fun forget() { last = null }

    /** Never on the main thread. */
    @Synchronized
    private fun pass(account: String, refused: String?): String {
        last?.let { if (it != refused) return it }
        passes?.let { give -> return give(refused != null).also { last = it } }
        val manager = AccountManager.get(KestrelApp.context)
        if (refused != null) manager.invalidateAuthToken(KIND, refused)
        val answer = try {
            manager.getAuthToken(Account(account, KIND), SCOPE, Bundle(), false, null, null).result
        } catch (_: OperationCanceledException) {
            throw SyncProblem("Google didn't give access. Look again to try once more.")
        } catch (error: AuthenticatorException) {
            Log.w(TAG, "no pass", error)
            throw SyncProblem("Google doesn't accept Kestrel Lab on this device yet. It can take a few hours after the app is added to the Google project. (${error.message})")
        }
        answer.getString(AccountManager.KEY_AUTHTOKEN)?.let { last = it; return it }
        @Suppress("DEPRECATION")
        val question = answer.getParcelable<Intent>(AccountManager.KEY_INTENT) ?: throw SyncProblem("Google didn't give access. Look again to try once more.")
        // With this flag the answer would come back before the question was asked.
        question.flags = question.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
        throw Consent(question)
    }

    /** One request. `from`: the first byte wanted; the answer says whether the service kept to that. */
    fun <T> open(account: String, path: String, from: Long = 0, use: (InputStream, Boolean) -> T): T {
        var refused: String? = null
        while (true) {
            val pass = pass(account, refused)
            val connection = URL(host + path).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 20_000
                connection.readTimeout = 60_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Authorization", "Bearer $pass")
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (from > 0) connection.setRequestProperty("Range", "bytes=$from-")
                val status = connection.responseCode
                if (status == 200 || status == 206) return connection.inputStream.use { use(it, status == 206) }
                // A pass lasts an hour.
                if (status == 401 && refused == null) {
                    refused = pass
                    continue
                }
                val words = runCatching { connection.errorStream?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
                val reason = runCatching {
                    Json.parseToJsonElement(words).jsonObject["error"]!!.jsonObject["errors"]!!.jsonArray.first().jsonObject["reason"]!!.jsonPrimitive.content
                }.getOrDefault("")
                Log.w(TAG, "HTTP $status $reason")
                if (status == 429 || status >= 500 || (status == 403 && reason in setOf("rateLimitExceeded", "userRateLimitExceeded")))
                    throw Busy(connection.getHeaderField("Retry-After")?.toLongOrNull()?.times(1000), "HTTP $status")
                throw SyncProblem(if (status == 404) "A file isn't in Google Drive any more. Sync again from the iPhone."
                    else "Google Drive refused (HTTP $status${if (reason.isEmpty()) "" else ", $reason"}). Disconnect and connect again.")
            } finally {
                connection.disconnect()
            }
        }
    }

    /** Tries again, waiting longer each time, when the connection drops or Google asks for patience. False from `work`: it got further, but isn't done. */
    suspend fun patiently(work: suspend () -> Boolean) {
        var wait = 1000L
        var left = TRIES
        while (true) {
            val error = try {
                if (work()) return
                left = TRIES
                wait = 1000L
                null
            } catch (problem: IOException) {
                if (left-- == 0) throw problem
                problem
            }
            delay(maxOf(wait, minOf((error as? Busy)?.wait ?: 0, 60_000)) + Random.nextLong(300))
            if (error != null) wait *= 2
        }
    }
    private const val TRIES = 5

    suspend fun text(account: String, path: String): String {
        var text = ""
        patiently {
            text = open(account, path) { input, _ -> input.readBytes().decodeToString() }
            true
        }
        return text
    }

    /** A file in Drive, by the folders it is in. */
    class Item(val path: String, val id: String, val size: Long)

    private const val FOLDER = "application/vnd.google-apps.folder"
    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")
    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.contentOrNull

    /** Everything in the sync folder. Google shows an app only the files made by apps of the same project. */
    suspend fun list(account: String): List<Item> = tree(account).files

    /** The sync folder's files, and its folders by path ("" is the sync folder itself), so new files can be put in them. */
    class Tree(val files: List<Item>, val folders: Map<String, String>)

    suspend fun tree(account: String): Tree {
        val all = mutableListOf<JsonObject>()
        var next: String? = null
        do {
            val answer = Json.parseToJsonElement(text(account, "/drive/v3/files?spaces=drive&pageSize=1000&q=${encode("trashed = false")}&fields=" +
                encode("nextPageToken,files(id,name,size,mimeType,parents,appProperties)") + (next?.let { "&pageToken=" + encode(it) } ?: ""))).jsonObject
            answer["files"]?.jsonArray?.forEach { all += it.jsonObject }
            next = answer.text("nextPageToken")
        } while (next != null)

        val (folders, files) = all.partition { it.text("mimeType") == FOLDER }
        fun parent(file: JsonObject) = file["parents"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
        val marked = folders.filter { (it["appProperties"] as? JsonObject)?.text("kestrel") == "sync" }
        // The mark may only show to the app that made it. Then the folder goes by its name.
        val ids = folders.mapNotNull { it.text("id") }.toSet()
        val roots = marked.ifEmpty { folders.filter { it.text("name") == "Kestrel Lab Sync" && parent(it) !in ids } }
        val paths = HashMap<String, String>()
        roots.forEach { root -> root.text("id")?.let { paths[it] = "" } }
        var waiting = folders.filter { it.text("id") !in paths }
        while (true) {
            val (known, rest) = waiting.partition { parent(it) in paths }
            if (known.isEmpty()) break
            known.forEach { paths[it.text("id")!!] = paths.getValue(parent(it)!!) + it.text("name") + "/" }
            waiting = rest
        }
        val items = files.mapNotNull { file ->
            val folder = parent(file)?.let { paths[it] } ?: return@mapNotNull null
            Item(folder + file.text("name"), file.text("id") ?: return@mapNotNull null, file.text("size")?.toLongOrNull() ?: 0)
        }
        // The first sync folder found, when there are two, as for its files.
        val folderIds = HashMap<String, String>()
        paths.entries.sortedBy { it.key }.forEach { (id, path) -> folderIds.putIfAbsent(path.removeSuffix("/"), id) }
        return Tree(items, folderIds)
    }

    // ---- Writing: Android's own sync to Drive (the iPhone's AccountSyncStorage does the same) ------------------------------

    /** The answer to a request that changes something: its text, and the upload address Google gives for a big file. */
    class Answer(val text: String, val location: String?)

    /**
     * One request with a body. `url` is a whole address or a path on Google's host. Refused passes are asked for again once,
     * as for reading; nothing here is logged but the status.
     */
    fun send(account: String, method: String, url: String, type: String?, length: Long, missingIsFine: Boolean = false, body: ((java.io.OutputStream) -> Unit)?): Answer {
        var refused: String? = null
        while (true) {
            val pass = pass(account, refused)
            val address = if (url.startsWith("https://") || url.startsWith("http://")) url else host + url
            val connection = URL(address).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 20_000
                connection.readTimeout = 120_000
                connection.instanceFollowRedirects = false
                // PATCH isn't one HttpURLConnection knows; Google takes it this way.
                if (method == "PATCH") {
                    connection.requestMethod = "POST"
                    connection.setRequestProperty("X-HTTP-Method-Override", "PATCH")
                } else connection.requestMethod = method
                connection.setRequestProperty("Authorization", "Bearer $pass")
                type?.let { connection.setRequestProperty("Content-Type", it) }
                if (body != null) {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(length)
                    connection.outputStream.use(body)
                } else if (method == "POST" || method == "PUT") {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(0L)
                    connection.outputStream.close()
                }
                val status = connection.responseCode
                if (status in 200..299) return Answer(connection.inputStream.use { String(it.readBytes()) }, connection.getHeaderField("Location"))
                if (status == 401 && refused == null) {
                    refused = pass
                    continue
                }
                if (status == 404 && missingIsFine) return Answer("", null)
                val words = runCatching { connection.errorStream?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
                val reason = runCatching {
                    Json.parseToJsonElement(words).jsonObject["error"]!!.jsonObject["errors"]!!.jsonArray.first().jsonObject["reason"]!!.jsonPrimitive.content
                }.getOrDefault("")
                Log.w(TAG, "HTTP $status $reason ($method)")
                if (reason == "storageQuotaExceeded") throw SyncProblem("Your Google Drive is full. Free up space or add storage, then sync again.")
                if (status == 429 || status >= 500 || (status == 403 && reason in setOf("rateLimitExceeded", "userRateLimitExceeded")))
                    throw Busy(connection.getHeaderField("Retry-After")?.toLongOrNull()?.times(1000), "HTTP $status")
                throw SyncProblem("Google Drive refused (HTTP $status${if (reason.isEmpty()) "" else ", $reason"}). Disconnect and connect again.")
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun jsonBody(text: String): (java.io.OutputStream) -> Unit = { it.write(text.toByteArray()) }

    /** Makes a folder; with no parent, the sync folder itself in My Drive, marked so it is found again however it is renamed. */
    fun folder(account: String, name: String, parent: String?): String {
        val meta = kotlinx.serialization.json.buildJsonObject {
            put("name", kotlinx.serialization.json.JsonPrimitive(name))
            put("mimeType", kotlinx.serialization.json.JsonPrimitive(FOLDER))
            if (parent != null) put("parents", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(parent))))
            else put("appProperties", kotlinx.serialization.json.buildJsonObject { put("kestrel", kotlinx.serialization.json.JsonPrimitive("sync")) })
        }.toString()
        val answer = send(account, "POST", "/drive/v3/files?fields=id", "application/json; charset=UTF-8", meta.toByteArray().size.toLong(), body = jsonBody(meta))
        return Json.parseToJsonElement(answer.text).jsonObject.text("id") ?: throw SyncProblem("Google Drive didn't make the folder.")
    }

    /** A new file in a folder, from a copy on this device: small ones in one request, bigger ones as an upload Google can take its time over. */
    fun create(account: String, name: String, parent: String, file: java.io.File): String {
        val meta = kotlinx.serialization.json.buildJsonObject {
            put("name", kotlinx.serialization.json.JsonPrimitive(name))
            put("parents", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(parent))))
        }.toString()
        if (file.length() <= SMALL) {
            val boundary = "kestrel-" + java.util.UUID.randomUUID()
            val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray()
            val tail = "\r\n--$boundary--\r\n".toByteArray()
            val answer = send(account, "POST", "/upload/drive/v3/files?uploadType=multipart&fields=id", "multipart/related; boundary=$boundary",
                head.size + file.length() + tail.size) { out -> out.write(head); file.inputStream().use { it.copyTo(out, 1 shl 16) }; out.write(tail) }
            return Json.parseToJsonElement(answer.text).jsonObject.text("id") ?: throw SyncProblem("Google Drive didn't keep the file.")
        }
        val started = send(account, "POST", "/upload/drive/v3/files?uploadType=resumable&fields=id", "application/json; charset=UTF-8",
            meta.toByteArray().size.toLong(), body = jsonBody(meta))
        val target = started.location?.takeIf { it.startsWith("https://www.googleapis.com/") || it.startsWith(host + "/") }
            ?: throw SyncProblem("Google Drive could not start the upload.")
        val answer = send(account, "PUT", target, "application/octet-stream", file.length()) { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
        return Json.parseToJsonElement(answer.text).jsonObject.text("id") ?: throw SyncProblem("Google Drive didn't keep the file.")
    }

    /** New contents for a file that is there: a list, which keeps its place and its id. */
    fun replace(account: String, id: String, bytes: ByteArray) {
        send(account, "PATCH", "/upload/drive/v3/files/${encode(id)}?uploadType=media&fields=id", "application/octet-stream", bytes.size.toLong()) { it.write(bytes) }
    }

    fun delete(account: String, id: String) { send(account, "DELETE", "/drive/v3/files/${encode(id)}", null, 0, missingIsFine = true, body = null) }

    private const val SMALL = 4L shl 20

    fun content(id: String) = "/drive/v3/files/${encode(id)}?alt=media"
}
