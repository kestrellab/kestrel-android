package com.samgoldsteinm.kestrellab.sync

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What Cloud Sync did, kept on this device for the player to send when something goes wrong (Texel/Sync/SyncLog.swift):
 * steps, what came and went, and problems. No passes, keys or account details are ever written here.
 */
object SyncLog {
    private const val LIMIT = 256L * 1024
    private val folder get() = File(KestrelApp.context.filesDir, "logs")
    private val file get() = File(folder, "sync.log")
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @Synchronized
    fun write(text: String) {
        runCatching {
            folder.mkdirs()
            if (file.length() > LIMIT) {
                val keep = file.readText().takeLast((LIMIT / 2).toInt())
                file.writeText(keep.substringAfter('\n'))
            }
            file.appendText("${stamp.format(Date())} ${text.replace('\n', ' ')}\n")
        }
    }

    fun text(): String = runCatching { file.readText() }.getOrDefault("")

    /** Through Android's share sheet, to wherever the player chooses. */
    fun share(context: Context) {
        val copy = runCatching {
            File(folder, "share").mkdirs()
            File(folder, "share/sync-log.txt").also { it.writeText(text().ifEmpty { "Nothing yet.\n" }) }
        }.getOrNull() ?: run { App.notice = "The sync log couldn't be put together."; return }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".logs", copy)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Kestrel Lab sync log (${BuildConfig.VERSION_NAME})")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", uri)
        runCatching { context.startActivity(Intent.createChooser(send, "Send the sync log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { App.notice = "No app here can take the log." }
    }
}
