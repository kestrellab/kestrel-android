package com.samgoldsteinm.kestrellab.sync

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.sync.WifiServer.Companion.bytes
import com.samgoldsteinm.kestrellab.sync.WifiServer.Companion.text
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where Cloud Sync keeps the folder. The PC's key is a secret: this is kept out of backups, and never logged. */
@Serializable
data class CloudPlace(
    /** `drive`, `dropbox`, `folder` or `pc`. */
    val kind: String,
    /** The Google account, by its address. */
    val account: String? = null,
    /** The folder chosen with Android's picker, and its name to show. */
    val folder: String? = null,
    val folderName: String? = null,
    /** The PC: its name, last address, this device's id there and the key from pairing. */
    val pc: String? = null,
    val host: String? = null,
    val phone: String? = null,
    val key: String? = null,
    /** Dropbox: the lasting pass from the player's sign-in. A secret like the PC's key. */
    val token: String? = null,
    /** BIOS, system files and firmware go both ways with every sync, as the owner asked (notes/drive-sync-system-files.md). */
    val bios: Boolean = true,
    /** Seconds since 1970 of the last sync that went through. */
    val last: Long? = null,
) {
    val title get() = when (kind) {
        DRIVE -> "Google Drive" + (account?.let { " ($it)" } ?: "")
        FOLDER -> folderName ?: "A folder on this device"
        DROPBOX -> "Dropbox"
        else -> pc ?: "Your PC"
    }

    companion object {
        const val DRIVE = "drive"
        const val FOLDER = "folder"
        const val PC = "pc"
        const val DROPBOX = "dropbox"
    }
}

/**
 * Cloud Sync: the same sync as with the iPhone over Wi-Fi, through a folder kept elsewhere, as the iPhone and the PC do it:
 * Google Drive, a folder the player chose (any place Android's folder picker offers), or Kestrel Lab on their PC over Wi-Fi.
 * In-game saves, save states, play time and the player's system files go both ways by themselves; games from the other
 * devices are chosen to be added. This device's games go there as on the iPhone: the ones the player chose to send, and the
 * ones another device asks for; the rest are offered by name. Nothing is sent while Cloud Sync is off.
 */
object Cloud : Syncer("cloud.json") {
    private val json = Json { ignoreUnknownKeys = true }
    private val placeFile get() = File(KestrelApp.context.noBackupFilesDir, "cloud-place.json")

    var place by mutableStateOf(runCatching { json.decodeFromString<CloudPlace>(placeFile.readText()) }.getOrNull())
        private set

    /** Google's own question, for the page to open. */
    var question by mutableStateOf<Intent?>(null)
        private set

    @Synchronized
    private fun keep(place: CloudPlace?) {
        this.place = place
        if (place == null) { placeFile.delete(); return }
        val part = File(placeFile.path + ".part")
        part.writeText(json.encodeToString(CloudPlace.serializer(), place))
        part.renameTo(placeFile)
    }

    override val on get() = place != null
    override val sendsGames get() = place != null
    override fun systemToSend(): Set<String> = if (place?.bios == true) held().map { it.id }.toSet() else emptySet()
    override val systemComes get() = place?.bios == true
    override val nothing get() = if (status != null) "Looking in the sync folder." else "Nothing yet. What your other devices sync there shows up here once their sync is done."
    override fun waiting(offer: Offer) = "Waiting for ${offer.from} to sync"

    override fun store(): Store {
        val place = place ?: throw SyncProblem("Cloud Sync is off.")
        return when (place.kind) {
            CloudPlace.DRIVE -> DriveStore(place.account ?: throw SyncProblem("Connect Google Drive again."))
            CloudPlace.DROPBOX -> DropboxStore(place.token ?: throw SyncProblem("Connect Dropbox again."))
            CloudPlace.FOLDER -> FolderStore(Uri.parse(place.folder ?: throw SyncProblem("Choose the folder again.")))
            else -> {
                val key = place.key?.bytes() ?: throw SyncProblem("Pair this device with your PC again.")
                val store = PcStore(place.host.orEmpty(), place.pc.orEmpty(), place.phone.orEmpty(), key)
                val now = store.reach()
                if (now != place.host) keep(place.copy(host = now))
                store
            }
        }
    }

    /** A folder elsewhere can lag: a list older than one seen before is still on its way. One that has gone was forgotten. */
    override fun checkLists(lists: Map<String, Long>, found: List<Catalog>) {
        for ((writer, last) in lists) {
            val now = found.filter { it.writer == writer }.maxOfOrNull { it.generation } ?: continue
            if (now < last) throw SyncProblem("The sync folder is still catching up with one of your devices. Sync again in a while.")
        }
    }

    override fun log(text: String) = SyncLog.write(text)

    override fun finished(problem: String?) {
        if (problem == null) place?.let { keep(it.copy(last = System.currentTimeMillis() / 1000)) }
        SyncLog.write(problem?.let { "stopped: $it" } ?: "done")
    }

    override fun goingOn(games: Int) {
        place?.let { keep(it.copy(last = System.currentTimeMillis() / 1000)) }
        SyncLog.write("one round done, still to check: $games games")
    }

    override fun asked(ask: Consent): String {
        question = ask.question
        return "Google needs your permission before Kestrel Lab can use its sync folder."
    }

    override fun stopped(error: Exception): String {
        SyncLog.write("stopped: ${error.javaClass.simpleName}")
        android.util.Log.w("kestrel-sync", "stopped", error)
        return if (error is java.io.IOException) "The connection was lost part of the way. What has arrived is kept: sync again to carry on."
            else "Cloud Sync stopped part of the way. It carries on with the next sync."
    }

    /** No door to open here: this device goes to the folder. */
    override fun foreground() { if (on) sync() }

    override fun sync(choice: Pair<Conflict, Revision>?) {
        if (!on) return
        SyncLog.write("sync with ${place?.kind}")
        super.sync(choice)
    }

    // ---- Connecting ---------------------------------------------------------------------------------------------------

    private fun connect(place: CloudPlace) {
        if (this.place?.let { it.kind != place.kind || it.account != place.account || it.folder != place.folder || it.pc != place.pc || it.token != place.token } != false) forgetFolder()
        keep(place)
        SyncLog.write("connected to ${place.kind}")
        sync()
    }

    fun connectDrive(account: String) {
        Google.forget()
        connect(CloudPlace(CloudPlace.DRIVE, account = account, bios = place?.bios ?: true))
    }

    /** Dropbox's lasting pass, from the player's sign-in on Dropbox's own page. */
    fun connectDropbox(token: String) {
        Dropbox.forget()
        connect(CloudPlace(CloudPlace.DROPBOX, token = token, bios = place?.bios ?: true))
    }

    /** The question was answered, with yes or no. */
    fun answered(yes: Boolean) {
        question = null
        if (yes) sync()
    }

    fun connectFolder(tree: Uri, name: String?) {
        runCatching { KestrelApp.context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        connect(CloudPlace(CloudPlace.FOLDER, folder = tree.toString(), folderName = name, bios = place?.bios ?: true))
    }

    /** Pairs with the PC at that address with the code it shows. Null when it worked, else what went wrong. */
    suspend fun pair(host: String, code: String): String? = withContext(Dispatchers.IO) {
        try {
            val paired = PcSync.pair(host.trim(), code, Share.deviceName)
            withContext(Dispatchers.Main) {
                connect(CloudPlace(CloudPlace.PC, pc = paired.pc, host = host.trim(), phone = paired.phone, key = paired.key.text(), bios = place?.bios ?: true))
                App.notice = "Paired with ${paired.pc}."
            }
            null
        } catch (error: SyncProblem) {
            SyncLog.write("pairing with a PC stopped: ${error.message}")
            error.message
        } catch (error: Exception) {
            SyncLog.write("pairing with a PC stopped: ${error.javaClass.simpleName}")
            android.util.Log.w("kestrel-sync", "pairing", error)
            "Your PC couldn't be reached. Check the address, and that both are on the same Wi-Fi." + PcSync.away()
        }
    }

    fun bios(on: Boolean) {
        place?.let { keep(it.copy(bios = on)) }
        if (on) sync()
    }

    /** Stops syncing here. Nothing is deleted, here or in the folder. */
    fun disconnect() {
        val was = place ?: return
        if (was.kind == CloudPlace.FOLDER) runCatching {
            KestrelApp.context.contentResolver.releasePersistableUriPermission(Uri.parse(was.folder), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        stop()
        keep(null)
        forgetFolder()
        question = null
        SyncLog.write("disconnected")
    }
}
