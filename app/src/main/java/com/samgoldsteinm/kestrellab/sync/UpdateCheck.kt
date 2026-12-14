package com.samgoldsteinm.kestrellab.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * What the update check decides, apart from Android (Updates.kt does the asking and installing): this project's newest
 * GitHub release, its build number, whether it is newer, and whether a download is the very file GitHub lists.
 */
object UpdateCheck {
    const val LATEST = "https://api.github.com/repos/kestrellab/kestrel-android/releases/latest"
    /** Downloads come only from here. */
    const val DOWNLOADS = "https://github.com/kestrellab/kestrel-android/releases/download/"
    const val FILE = "KestrelLab.apk"

    /** A release: its build number, title, and its app file with the size and SHA-256 GitHub lists for it. */
    data class Release(val build: Int, val title: String, val url: String?, val size: Long, val sha256: String?)

    /** The build number in a release tag ("v0.1.0-build114" -> 114). */
    fun buildOf(tag: String): Int? {
        val at = tag.lastIndexOf("-build", ignoreCase = true)
        return if (at < 0) null else tag.substring(at + 6).toIntOrNull()?.takeIf { it > 0 }
    }

    /** Newer only when both are known: a copy without a build number never offers an update. */
    fun newer(latest: Int?, mine: Int?) = latest != null && mine != null && latest > mine

    /** The hex in GitHub's "sha256:<hex>"; null when it is missing or isn't one. */
    fun digestOf(listed: String?): String? = listed?.takeIf { it.startsWith("sha256:") }?.substring(7)?.lowercase()
        ?.takeIf { hex -> hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' } }

    fun allowed(url: String?) = url != null && url.startsWith(DOWNLOADS) && ".." !in url && '?' !in url && '#' !in url

    /** True only when the hash is the one listed. No listed hash never matches. */
    fun matches(hash: ByteArray, expected: String?) =
        expected != null && hash.joinToString("") { "%02x".format(it) } == expected.lowercase()

    /** GitHub's answer for the newest release; null when its tag has no build number. */
    fun release(json: String): Release? {
        val root = Json.parseToJsonElement(json).jsonObject
        fun JsonObject.text(key: String) = get(key)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        val tag = root.text("tag_name").orEmpty()
        val build = buildOf(tag) ?: return null
        val asset = root["assets"]?.let { runCatching { it.jsonArray }.getOrNull() }.orEmpty()
            .mapNotNull { runCatching { it.jsonObject }.getOrNull() }.firstOrNull { it.text("name") == FILE }
        return Release(build, root.text("name")?.takeIf { it.isNotBlank() } ?: tag, asset?.text("browser_download_url"),
            asset?.get("size")?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() } ?: 0L, digestOf(asset?.text("digest")))
    }
}
