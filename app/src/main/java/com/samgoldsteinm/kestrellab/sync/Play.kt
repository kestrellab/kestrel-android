package com.samgoldsteinm.kestrellab.sync

import kotlin.math.roundToLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** How long a game was played on one device, and when it last was on any (seconds since 2001, as in the rest of the folder). */
data class Played(val seconds: Double, val last: Double?)

/**
 * Play time, as the iPhone and the PC keep it (Texel/Sync/SyncPlay.swift). Each device writes only its own file, with only the
 * time it counted itself, so the sum of all the files counts nothing twice. The device has an id of its own here.
 */
class PlayTimes(val device: String, val games: Map<String, Played>) {
    val name get() = "play-$device.json"

    fun json(): String = buildJsonObject {
        put("format", 1)
        put("device", device)
        putJsonObject("games") {
            games.toSortedMap().forEach { (key, played) ->
                putJsonObject(key) {
                    played.last?.let { put("lastPlayed", it) }
                    put("seconds", played.seconds)
                }
            }
        }
    }.toString()

    companion object {
        private val place = Regex("""Devices/[^/]+ \[[0-9A-F-]{36}]/play-([0-9A-F-]{36})\.json""")
        private val key = Regex("[0-9a-f]{64}")

        fun isOne(path: String) = place.matches(path)

        /** Null when it isn't one this version understands: then it is left out, and never stops a sync. */
        fun read(path: String, text: String): PlayTimes? = runCatching {
            val device = place.matchEntire(path)!!.groupValues[1]
            val json = Json.parseToJsonElement(text).jsonObject
            require(json.getValue("format").jsonPrimitive.int == 1 && json.getValue("device").jsonPrimitive.content == device)
            PlayTimes(device, json.getValue("games").jsonObject.mapValues { (id, value) ->
                val played = Played(value.jsonObject.getValue("seconds").jsonPrimitive.double, value.jsonObject["lastPlayed"]?.jsonPrimitive?.doubleOrNull)
                require(key.matches(id) && played.seconds >= 0 && played.seconds < 1e9 && played.last?.isFinite() != false)
                played
            })
        }.getOrNull()

        fun time(last: Double) = ((last + 978_307_200.0) * 1000).roundToLong()
    }
}
