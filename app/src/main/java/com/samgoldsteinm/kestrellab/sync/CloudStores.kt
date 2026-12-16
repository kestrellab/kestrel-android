package com.samgoldsteinm.kestrellab.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking

/** What came from elsewhere, read from a copy here that goes when it is closed. */
private class Fetched(private val file: File) : FileInputStream(file) {
    override fun close() { super.close(); file.delete() }
}

private fun staging(): File = File(KestrelApp.context.cacheDir, "sync-fetch-" + UUID.randomUUID())

/**
 * The sync folder in the player's Google Drive: "Kestrel Lab Sync" in My Drive, marked as the iPhone marks it, with the
 * format's folders inside (Texel/Sync/AccountSyncStorage.swift). The app sees only what apps of its own Google project made.
 * Each new file is made once and found again by the hash in its name; the lists are written over in place.
 */
class DriveStore(private val account: String) : Store {
    private var ids = HashMap<String, String>()
    private var folders = HashMap<String, String>()

    override fun names(): Collection<String> {
        val tree = runBlocking { Google.tree(account) }
        ids = HashMap<String, String>().also { map -> tree.files.forEach { map.putIfAbsent(it.path, it.id) } }
        folders = HashMap(tree.folders)
        return ids.keys.filter { name -> name.split('/').none { it.startsWith(".") } }
    }

    private fun patiently(work: () -> Unit) = runBlocking { Google.patiently { work(); true } }

    override fun text(name: String): String? {
        val id = ids[name] ?: return null
        return runBlocking { Google.text(account, Google.content(id)) }
    }

    override fun open(name: String): InputStream {
        val id = ids[name] ?: throw IOException("$name is gone")
        val copy = staging()
        runBlocking { Google.patiently { Google.open(account, Google.content(id)) { input, _ -> copy.outputStream().use { input.copyTo(it, 1 shl 16) } }; true } }
        return Fetched(copy)
    }

    /** The Drive folder for a path, made where it is missing ("" is the sync folder). */
    private fun folder(path: String): String {
        folders[path]?.let { return it }
        val id = if (path.isEmpty()) Google.folder(account, "Kestrel Lab Sync", null)
            else Google.folder(account, path.substringAfterLast('/'), folder(path.substringBeforeLast('/', "")))
        folders[path] = id
        return id
    }

    override fun write(name: String, text: String) {
        val bytes = text.toByteArray()
        val id = ids[name]
        if (id != null) return patiently { Google.replace(account, id, bytes) }
        val copy = staging()
        try {
            copy.writeBytes(bytes)
            upload(name, copy)
        } finally {
            copy.delete()
        }
    }

    override fun upload(name: String, file: File, at: (Long) -> Unit) {
        val parent = folder(name.substringBeforeLast('/', ""))
        var made: String? = null
        patiently { made = Google.create(account, name.substringAfterLast('/'), parent, file, at) }
        made?.let { ids[name] = it }
    }

    override fun delete(name: String) {
        val id = ids.remove(name) ?: return
        patiently { Google.delete(account, id) }
    }

    /** What is left of the account's storage; null where it has no limit, or it can't be told. */
    override fun room(): Long? = runBlocking { Google.free(account) }
}

/**
 * A folder the player chose through Android's own folder picker: on this device, an SD card, a USB drive, or a folder another
 * app keeps in step with a cloud (the iPhone's "Files folder", Texel/Sync/SyncStorage.swift). The library is in "Kestrel Lab
 * Sync" inside it, or the chosen folder itself when it has that name.
 */
class FolderStore(private val tree: Uri) : Store {
    private val context: Context get() = KestrelApp.context
    private val resolver get() = context.contentResolver
    private var docs = HashMap<String, String>()
    private var folders = HashMap<String, String>()

    private fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private class Child(val id: String, val name: String, val folder: Boolean)

    private fun children(id: String): List<Child> {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val found = mutableListOf<Child>()
        resolver.query(list, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use { rows ->
            while (rows.moveToNext()) found += Child(rows.getString(0), rows.getString(1) ?: continue, rows.getString(2) == Document.MIME_TYPE_DIR)
        } ?: throw SyncProblem("The sync folder can't be read any more. Choose it again.")
        return found
    }

    /** The library's own folder, made inside the chosen one where it is missing. */
    private fun library(): String {
        folders[""]?.let { return it }
        val top = DocumentsContract.getTreeDocumentId(tree)
        val name = resolver.query(uri(top), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        val id = if (name == LIBRARY) top else children(top).firstOrNull { it.folder && it.name == LIBRARY }?.id
            ?: DocumentsContract.createDocument(resolver, uri(top), Document.MIME_TYPE_DIR, LIBRARY)?.let(DocumentsContract::getDocumentId)
            ?: throw SyncProblem("A folder can't be made there. Choose another one.")
        folders[""] = id
        return id
    }

    override fun names(): Collection<String> {
        docs = HashMap()
        folders = HashMap()
        val root = library()
        val waiting = ArrayDeque(listOf("" to root))
        while (waiting.isNotEmpty()) {
            val (path, id) = waiting.removeFirst()
            for (child in children(id)) {
                if (child.name.startsWith(".")) continue
                val full = if (path.isEmpty()) child.name else "$path/${child.name}"
                if (child.folder) { folders[full] = child.id; waiting += full to child.id } else docs.putIfAbsent(full, child.id)
            }
        }
        return docs.keys.toList()
    }

    override fun text(name: String): String? = docs[name]?.let { id -> resolver.openInputStream(uri(id))?.use { String(it.readBytes()) } }

    override fun open(name: String): InputStream {
        val id = docs[name] ?: throw IOException("$name is gone")
        return resolver.openInputStream(uri(id)) ?: throw IOException("$name can't be read")
    }

    private fun folder(path: String): String {
        folders[path]?.let { return it }
        if (path.isEmpty()) return library()
        val parent = folder(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        val id = children(parent).firstOrNull { it.folder && it.name == name }?.id
            ?: DocumentsContract.createDocument(resolver, uri(parent), Document.MIME_TYPE_DIR, name)?.let(DocumentsContract::getDocumentId)
            ?: throw IOException("can't make $path")
        folders[path] = id
        return id
    }

    /** Written under a hidden name first, then given its own, so the others never see half a file; where the folder can't rename, in place. */
    private fun put(name: String, write: (java.io.OutputStream) -> Unit) {
        val parent = folder(name.substringBeforeLast('/', ""))
        val last = name.substringAfterLast('/')
        val staged = DocumentsContract.createDocument(resolver, uri(parent), "application/octet-stream", ".upload-" + UUID.randomUUID())
            ?: throw IOException("can't write $name")
        try {
            (resolver.openOutputStream(staged, "w") ?: throw IOException("can't write $name")).use(write)
            docs[name]?.let { runCatching { DocumentsContract.deleteDocument(resolver, uri(it)) } }
            val renamed = runCatching { DocumentsContract.renameDocument(resolver, staged, last) }.getOrNull()
            if (renamed != null) { docs[name] = DocumentsContract.getDocumentId(renamed); return }
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, staged) }
            throw error
        }
        runCatching { DocumentsContract.deleteDocument(resolver, staged) }
        val made = DocumentsContract.createDocument(resolver, uri(parent), "application/octet-stream", last) ?: throw IOException("can't write $name")
        (resolver.openOutputStream(made, "w") ?: throw IOException("can't write $name")).use(write)
        docs[name] = DocumentsContract.getDocumentId(made)
    }

    override fun write(name: String, text: String) = put(name) { it.write(text.toByteArray()) }
    override fun upload(name: String, file: File, at: (Long) -> Unit) = put(name) { out -> file.inputStream().use { it.copyCounting(out, at) } }

    override fun delete(name: String) {
        val id = docs.remove(name) ?: return
        runCatching { DocumentsContract.deleteDocument(resolver, uri(id)) }
    }

    override fun room(): Long? = null

    companion object {
        const val LIBRARY = "Kestrel Lab Sync"
    }
}
