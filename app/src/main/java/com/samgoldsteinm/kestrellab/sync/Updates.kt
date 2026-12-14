package com.samgoldsteinm.kestrellab.sync

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Updates from inside the app (Settings, About), as on Windows: opt-in. The check asks GitHub for this project's newest
 * release and sends nothing else; the download comes only from this project's releases, into the app's cache, and is
 * installed only when its SHA-256 is the one GitHub lists. Android's own installer then asks the player to confirm.
 */
object Updates {
    private const val MB = 1024 * 1024

    /** This copy's build number: only a release build from CI has one. The self-test build is another app. */
    val mine: Int? = if (BuildConfig.BUILD_TYPE == "release") BuildConfig.BUILD_NUMBER.toIntOrNull() else null

    var checking by mutableStateOf(false); private set
    /** A newer release than this copy, from the last check. */
    var available by mutableStateOf<UpdateCheck.Release?>(null); private set
    /** 0 to 1 while downloading. */
    var progress by mutableStateOf<Float?>(null); private set
    /** Handed to Android's installer: waiting for it. */
    var installing by mutableStateOf(false); private set
    /** The last outcome, in a sentence. */
    var said by mutableStateOf<String?>(null); private set

    private var job: Job? = null
    private var visible = false
    /** Android's confirmation, when it came while Kestrel Lab wasn't on screen: shown when it is again. */
    private var confirm: Intent? = null

    private fun file(context: Context) = File(context.cacheDir, "update.apk")

    /** When the app opens: clears a download left by an earlier run, and checks if the player turned that on. */
    suspend fun start(context: Context) {
        withContext(Dispatchers.IO) { file(context).delete() }
        delay(5000)
        check(quiet = true)
    }

    /** Quiet: at start, only when turned on, and only a notice when there's a newer build. Otherwise every outcome is told. */
    fun check(quiet: Boolean) {
        if (checking || progress != null || (quiet && !Prefs.checkUpdates)) return
        if (mine == null) {
            if (!quiet) said = "This copy has no build number to compare, so it can't be updated from here."
            return
        }
        checking = true
        if (!quiet) said = null
        KestrelApp.scope.launch {
            try {
                val newest = withContext(Dispatchers.IO) { UpdateCheck.release(latest()) }
                available = newest?.takeIf { UpdateCheck.newer(it.build, mine) }
                val found = available
                if (found != null) { if (quiet && App.playing == null) App.notice = "Build ${found.build} is ready: Settings, About" }
                else if (!quiet) said = "You have the newest build."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!quiet) said = "Couldn't reach GitHub to check for updates."
            } finally {
                checking = false
            }
        }
    }

    private fun latest(): String {
        val connection = URL(UpdateCheck.LATEST).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", "KestrelLab")
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            val status = connection.responseCode
            if (status != 200) throw IOException("HTTP $status")
            return connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    /** Downloads the newer build and hands it to Android's installer. */
    fun install(context: Context) {
        val release = available ?: return
        if (job != null || installing) return
        if (App.playing != null) { said = "Close the game first, then update."; return }
        if (!context.packageManager.canRequestPackageInstalls()) {
            said = "Android needs you to allow Kestrel Lab to install apps. Turn it on, come back and tap Download and install again."
            runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) }
            return
        }
        if (!UpdateCheck.allowed(release.url) || release.size <= 0) { said = "This release has no file for Android here. Get it from the release page instead."; return }
        if (release.sha256 == null) { said = "GitHub lists no checksum for this release, so it can't be checked. Get it from the release page instead."; return }
        // The download, and Android's own copy of it while it installs.
        val free = context.cacheDir.usableSpace
        if (free < release.size * 2 + 50L * MB) { said = "Not enough space: it needs about ${release.size * 2 / MB + 50} MB free, and there are ${free / MB} MB."; return }
        said = null
        progress = 0f
        val apk = file(context)
        job = KestrelApp.scope.launch {
            try {
                withContext(Dispatchers.IO) { download(release, apk) }
                progress = null
                installing = true
                withContext(Dispatchers.IO) { hand(context, apk) }
            } catch (e: CancellationException) {
                said = "The download was stopped."
                installing = false
                throw e
            } catch (e: Exception) {
                said = e.message ?: "The update didn't work. Try again."
                installing = false
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { apk.delete() }
                progress = null
                job = null
            }
        }
    }

    fun cancel() { job?.cancel() }

    private suspend fun download(release: UpdateCheck.Release, apk: File) {
        val connection = URL(release.url ?: throw IOException("This release has no file for Android.")).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", "KestrelLab")
        try {
            val status = connection.responseCode
            if (status != 200) throw IOException("GitHub answered with an error ($status). Try again later.")
            val hash = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var shown = -1
            connection.inputStream.use { input ->
                apk.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        done += read
                        if (done > release.size) throw IOException("The download is bigger than GitHub lists, so it wasn't installed.")
                        hash.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        val percent = (done * 100 / release.size).toInt()
                        if (percent != shown) { shown = percent; withContext(Dispatchers.Main) { progress = done.toFloat() / release.size } }
                    }
                }
            }
            if (done != release.size) throw IOException("The download was cut short. Try again.")
            if (!UpdateCheck.matches(hash.digest(), release.sha256)) throw IOException("The download isn't the file GitHub lists, so it wasn't installed. Try again.")
        } finally {
            connection.disconnect()
        }
    }

    /** Streams the file into an installer session and commits it; the answer comes to UpdateReceiver. */
    private fun hand(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // Once Kestrel Lab has installed itself, Android may skip asking again.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            try {
                session.openWrite(UpdateCheck.FILE, 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output, 1 shl 20) }
                    session.fsync(output)
                }
                val answer = PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java).setPackage(context.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(answer.intentSender)
            } catch (e: Exception) {
                session.abandon()
                throw IOException("Android's installer couldn't take the file. Try again.", e)
            }
        }
    }

    /** Android's installer wants the player to confirm: its screen opens now, or when Kestrel Lab is back on screen. */
    internal fun confirm(context: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (visible && runCatching { context.startActivity(intent) }.isSuccess) return
        confirm = intent
    }

    internal fun finished(problem: String?) {
        installing = false
        confirm = null
        said = problem ?: "Updated."
        if (problem == null) available = null
    }

    fun foreground(context: Context) {
        visible = true
        confirm?.let { intent -> confirm = null; runCatching { context.startActivity(intent) } }
    }

    fun background() { visible = false }
}

/** Android's installer's answers for an update. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { Updates.confirm(context, it) }
            return
        }
        if (status == PackageInstaller.STATUS_SUCCESS) { Updates.finished(null); return }
        val plain = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "The update was cancelled."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked the update."
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "It can't replace the Kestrel Lab you have, which may have come from somewhere else."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This device can't run that build."
            PackageInstaller.STATUS_FAILURE_INVALID -> "The file isn't an app Android can install."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough space to install it."
            else -> "The update wasn't installed."
        }
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.takeIf { it.isNotBlank() }
        Updates.finished(if (detail != null && status != PackageInstaller.STATUS_FAILURE_ABORTED) "$plain Android said: $detail" else plain)
    }
}
