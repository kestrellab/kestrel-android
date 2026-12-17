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
    /** Reading the whole Drive, for Add games › Google Drive (DriveGames), as the iPhone's GoogleDriveGames asks. */
    const val READ_ALL = "oauth2:https://www.googleapis.com/auth/drive.readonly"
    private const val KIND = "com.google"
    private const val TAG = "kestrel-drive"

    /** For the self-test: a stand-in for Google on this device, and its passes. Asked with true when the last one was refused. */
    @Volatile var host = "https://www.googleapis.com"
    @Volatile var passes: ((Boolean) -> String)? = null

    /** Android's list of the accounts on this device. Choosing one lets this app use it. */
    fun chooser(): Intent = AccountManager.newChooseAccountIntent(null, null, arrayOf(KIND), null, null, null, null)

    private val last = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun forget() { last.clear() }

    /** Never on the main thread. */
    @Synchronized
    private fun pass(account: String, refused: String?, scope: String = SCOPE): String {
        last[scope]?.let { if (it != refused) return it }
        passes?.let { give -> return give(refused != null).also { last[scope] = it } }
        val manager = AccountManager.get(KestrelApp.context)
        if (refused != null) manager.invalidateAuthToken(KIND, refused)
        val answer = try {
            manager.getAuthToken(Account(account, KIND), scope, Bundle(), false, null, null).result
        } catch (_: OperationCanceledException) {
            throw SyncProblem("Google didn't give access. Look again to try once more.")
        } catch (error: AuthenticatorException) {
            Log.w(TAG, "no pass", error)
            throw SyncProblem("Google doesn't accept Kestrel Lab on this device yet. It can take a few hours after the app is added to the Google project. (${error.message})")
        }
        answer.getString(AccountManager.KEY_AUTHTOKEN)?.let { last[scope] = it; return it }
        @Suppress("DEPRECATION")
        val question = answer.getParcelable<Intent>(AccountManager.KEY_INTENT) ?: throw SyncProblem("Google didn't give access. Look again to try once more.")
        // With this flag the answer would come back before the question was asked.
        question.flags = question.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
        throw Consent(question)
    }

    /** One request. `from`: the first byte wanted; the answer says whether the service kept to that. */
    fun <T> open(account: String, path: String, from: Long = 0, scope: String = SCOPE, use: (InputStream, Boolean) -> T): T {
        var refused: String? = null
        while (true) {
            val pass = pass(account, refused, scope)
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

    suspend fun text(account: String, path: String, scope: String = SCOPE): String {
        var text = ""
        patiently {
            text = open(account, path, scope = scope) { input, _ -> input.readBytes().decodeToString() }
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
    fun create(account: String, name: String, parent: String, file: java.io.File, at: (Long) -> Unit = {}): String {
        val meta = kotlinx.serialization.json.buildJsonObject {
            put("name", kotlinx.serialization.json.JsonPrimitive(name))
            put("parents", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(parent))))
        }.toString()
        if (file.length() <= SMALL) {
            val boundary = "kestrel-" + java.util.UUID.randomUUID()
            val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray()
            val tail = "\r\n--$boundary--\r\n".toByteArray()
            val answer = send(account, "POST", "/upload/drive/v3/files?uploadType=multipart&fields=id", "multipart/related; boundary=$boundary",
                head.size + file.length() + tail.size) { out -> out.write(head); file.inputStream().use { it.copyCounting(out, at) }; out.write(tail) }
            return Json.parseToJsonElement(answer.text).jsonObject.text("id") ?: throw SyncProblem("Google Drive didn't keep the file.")
        }
        val started = send(account, "POST", "/upload/drive/v3/files?uploadType=resumable&fields=id", "application/json; charset=UTF-8",
            meta.toByteArray().size.toLong(), body = jsonBody(meta))
        val target = started.location?.takeIf { it.startsWith("https://www.googleapis.com/") || it.startsWith(host + "/") }
            ?: throw SyncProblem("Google Drive could not start the upload.")
        // A dropped connection carries on from where Google says it got to, as the iPhone's uploads do.
        var from = 0L
        var tries = 0
        while (true) {
            try {
                val done = rest(account, target, file, from, false, at)
                done.id?.let { return it }
                from = done.next
            } catch (error: IOException) {
                if (++tries > TRIES) throw error
                Thread.sleep(maxOf(1000L shl minOf(tries, 5), minOf((error as? Busy)?.wait ?: 0, 60_000)))
                val now = try { rest(account, target, file, 0, true, at) } catch (_: Gone) { throw error }
                now.id?.let { return it }
                from = now.next
            }
        }
    }

    /** Where a resumable upload stands: done, with the file's id, or with the next byte Google wants. */
    private class Upload(val id: String?, val next: Long)
    /** The upload address has expired: it starts again from the beginning. */
    private class Gone : IOException("upload expired")

    /** Sends a resumable upload from `from` to its end, or with `ask` only asks how far it got. */
    private fun rest(account: String, target: String, file: java.io.File, from: Long, ask: Boolean, at: (Long) -> Unit): Upload {
        val size = file.length()
        val pass = pass(account, null)
        val connection = URL(target).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 120_000
            connection.instanceFollowRedirects = false
            connection.requestMethod = "PUT"
            connection.setRequestProperty("Authorization", "Bearer $pass")
            connection.doOutput = true
            if (ask) {
                connection.setRequestProperty("Content-Range", "bytes */$size")
                connection.setFixedLengthStreamingMode(0L)
                connection.outputStream.close()
            } else {
                connection.setRequestProperty("Content-Type", "application/octet-stream")
                if (from > 0) connection.setRequestProperty("Content-Range", "bytes $from-${size - 1}/$size")
                connection.setFixedLengthStreamingMode(size - from)
                connection.outputStream.use { out ->
                    file.inputStream().use { input ->
                        var skip = from
                        while (skip > 0) { val gone = input.skip(skip); if (gone <= 0) throw IOException("the copy is shorter than it was"); skip -= gone }
                        input.copyCounting(out) { at(from + it) }
                    }
                }
            }
            val status = connection.responseCode
            if (status == 200 || status == 201) return Upload(connection.inputStream.use { Json.parseToJsonElement(String(it.readBytes())).jsonObject.text("id") }
                ?: throw SyncProblem("Google Drive didn't keep the file."), size)
            if (status == 308) return Upload(null, Range.next(connection.getHeaderField("Range")))
            Log.w(TAG, "HTTP $status (upload)")
            if (status == 404 || status == 410) throw Gone()
            if (status == 401) { pass(account, pass); throw IOException("HTTP 401") }
            if (status == 429 || status >= 500) throw Busy(connection.getHeaderField("Retry-After")?.toLongOrNull()?.times(1000), "HTTP $status")
            val reason = runCatching {
                Json.parseToJsonElement(connection.errorStream?.use { String(it.readBytes()) }.orEmpty()).jsonObject["error"]!!.jsonObject["errors"]!!.jsonArray.first().jsonObject["reason"]!!.jsonPrimitive.content
            }.getOrDefault("")
            if (reason == "storageQuotaExceeded") throw SyncProblem("Your Google Drive is full. Free up space or add storage, then sync again.")
            if (status == 403 && reason in setOf("rateLimitExceeded", "userRateLimitExceeded")) throw Busy(null, "HTTP $status")
            throw SyncProblem("Google Drive refused (HTTP $status${if (reason.isEmpty()) "" else ", $reason"}). Disconnect and connect again.")
        } finally {
            connection.disconnect()
        }
    }

    /** What is left of the account's storage. Null where it has no limit, or it can't be told: then nothing is held back. */
    suspend fun free(account: String): Long? = runCatching {
        val quota = Json.parseToJsonElement(text(account, "/drive/v3/about?fields=" + encode("storageQuota(limit,usage)"))).jsonObject["storageQuota"]!!.jsonObject
        Range.free(quota.text("limit"), quota.text("usage"))
    }.getOrNull()

    /** New contents for a file that is there: a list, which keeps its place and its id. */
    fun replace(account: String, id: String, bytes: ByteArray) {
        send(account, "PATCH", "/upload/drive/v3/files/${encode(id)}?uploadType=media&fields=id", "application/octet-stream", bytes.size.toLong()) { it.write(bytes) }
    }

    fun delete(account: String, id: String) { send(account, "DELETE", "/drive/v3/files/${encode(id)}", null, 0, missingIsFine = true, body = null) }

    private const val SMALL = 4L shl 20

    /** Google's answers about an upload and the space left, read the way the iPhone reads them. */
    object Range {
        /** The next byte after "bytes=0-N"; with no header, Google has none yet. */
        fun next(header: String?): Long = header?.substringAfter("bytes=", "")?.substringAfter('-', "")?.trim()?.toLongOrNull()?.plus(1) ?: 0L
        fun free(limit: String?, usage: String?): Long? {
            val most = limit?.toLongOrNull() ?: return null
            val used = usage?.toLongOrNull() ?: return null
            return maxOf(0L, most - used)
        }
    }

    fun content(id: String) = "/drive/v3/files/${encode(id)}?alt=media"
}
