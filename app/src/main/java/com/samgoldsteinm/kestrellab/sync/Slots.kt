package com.samgoldsteinm.kestrellab.sync

/**
 * A game's saves in the folder, by slot, as the iPhone names them (Texel/Sync/SyncCatalog.swift, SyncSlot): `battery` is the
 * in-game save (file `sav`), `manual-<n>` and `auto-<n>` are save states (file `state`, with its picture `png` beside it).
 * Each slot has its own versions and its own clock.
 */
object Slots {
    const val BATTERY = "battery"

    /** `manual-3` or `auto-0`: a number with nothing else, as the iPhone writes it. */
    fun isState(name: String): Boolean {
        val parts = name.split('-')
        if (parts.size != 2 || (parts[0] != "manual" && parts[0] != "auto")) return false
        val number = parts[1].toIntOrNull() ?: return false
        return number >= 0 && number.toString() == parts[1]
    }

    /** Whether a version's files are what the iPhone accepts for that slot. */
    fun valid(name: String, files: Map<String, Blob>): Boolean = when {
        name == BATTERY -> files.isEmpty() || files.keys == setOf("sav")
        isState(name) -> files.isEmpty() || ((files["state"]?.size ?: 0) > 0 && files.keys.all { it == "state" || it == "png" })
        else -> false
    }

    /** What this device remembers a slot's last version by. A battery save keeps the game's key alone, as before states came. */
    fun seen(key: String, slot: String) = if (slot == BATTERY) key else "$key/$slot"

    /** The words for a slot in the folder's file names and on screen, as the iPhone's. */
    fun title(slot: String): String = ConsoleSlots.title(slot) ?: when {
        slot == BATTERY -> "Battery save"
        slot.startsWith("manual-") -> "Save slot " + slot.removePrefix("manual-")
        slot.startsWith("auto-") -> "Auto save " + slot.removePrefix("auto-")
        else -> slot
    }

    /** The versions no other one has seen: one means nothing to choose, several mean the player chooses. */
    fun heads(all: Collection<Revision>): List<Revision> {
        val distinct = all.distinctBy { it.id }
        return distinct.filter { one -> distinct.none { it.id != one.id && it.includes(one) && !one.includes(it) } }.sortedBy { it.id }
    }

    /** Every device's highest count among these versions. */
    fun joined(versions: Collection<Revision>): Map<String, Long> =
        versions.flatMap { it.clock.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.max() }

    /** The clock of a new version made here on top of `parents`, after the last one this device published for the slot. */
    fun next(me: String, parents: Collection<Revision>, published: Revision?): Map<String, Long> {
        val clock = joined(parents).toMutableMap()
        clock[me] = maxOf(clock[me] ?: 0, published?.clock?.get(me) ?: 0) + 1
        return clock
    }

    /** Held saves moving to the list once their game is in the folder: a slot moves unless the list has a newer version of it. */
    fun settle(listed: Map<String, Revision>?, held: Map<String, Revision>): Map<String, Revision> {
        val result = sortedMapOf<String, Revision>()
        listed?.let { result.putAll(it) }
        for ((slot, revision) in held) {
            val old = result[slot]
            if (old == null || revision.includes(old)) result[slot] = revision
        }
        return result
    }
}
