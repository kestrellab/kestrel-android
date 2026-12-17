package com.samgoldsteinm.kestrellab.sync

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Where Dropbox's page sends the player back after they sign in (db-<app key>://2/token). It hands the answer to Cloud Sync
 * and brings the app back as it was, and is gone before anything is drawn.
 */
class DropboxDoor : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val answer = intent?.data
        if (Dropbox.isAnswer(answer)) KestrelApp.scope.launch {
            val problem = withContext(Dispatchers.IO) {
                runCatching { Dropbox.finish(answer!!) }.fold({ token -> withContext(Dispatchers.Main) { Cloud.connectDropbox(token) }; null }) {
                    (it as? SyncProblem)?.message ?: "Dropbox couldn't be reached. Check the connection and try again."
                }
            }
            App.notice = problem ?: "Connected to Dropbox."
        }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        finish()
    }
}
