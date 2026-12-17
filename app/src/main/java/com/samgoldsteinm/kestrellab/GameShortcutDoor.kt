package com.samgoldsteinm.kestrellab

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Where a game's home screen shortcut opens (library/HomeShortcuts.kt). Launchers start shortcuts clearing the app's task,
 * which would close a game being played and every open page; this hands the shortcut to the app as it is instead, and is
 * gone before anything is drawn.
 */
class GameShortcutDoor : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        startActivity(Intent(this, MainActivity::class.java).setAction(intent.action).putExtras(intent.extras ?: Bundle())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
