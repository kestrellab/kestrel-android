package com.samgoldsteinm.kestrellab.emulation

/**
 * The shortcuts strip under the game's picture while the touch buttons show, as on the iPhone: four places, each holding
 * one of these. Settings › Controls picks them; a place whose shortcut the game can't use stays empty, so the others keep
 * their places.
 */
enum class Shortcut(val label: String) {
    None("Nothing"),
    QuickRewind("Quick rewind"),
    Timeline("Rewind timeline"),
    Save("Save state"),
    Load("Load last save"),
    FastForward("Fast forward"),
    Screenshot("Screenshot"),
    /** With Keep a 30-second replay on (Replay). */
    Replay("Save last 30 seconds"),
    Menu("Game menu");

    companion object {
        val defaults = listOf(QuickRewind, Save, Load, FastForward)

        /** The four kept as names with commas between; anything else is the defaults. */
        fun read(saved: String): List<Shortcut> {
            val names = saved.split(',').map { name -> entries.firstOrNull { it.name == name.trim() } }
            return if (names.size == 4 && names.all { it != null }) names.map { it!! } else defaults
        }

        fun write(slots: List<Shortcut>) = slots.joinToString(",") { it.name }

        /** The slots with one place changed. */
        fun change(slots: List<Shortcut>, place: Int, to: Shortcut) = slots.mapIndexed { i, it -> if (i == place) to else it }
    }
}

/**
 * The order of players among the controllers in seats (each a device number, Player 1 first), as on the iPhone: passing
 * Player 1 moves everyone up one and Player 1 to the end, so passing again goes round them all; making one Player 1 swaps
 * it with the one who was.
 */
object Seats {
    fun pass(order: List<Int>): List<Int> = if (order.size < 2) order else order.drop(1) + order.first()

    fun makeFirst(order: List<Int>, id: Int): List<Int> {
        val at = order.indexOf(id)
        if (at <= 0) return order
        return order.toMutableList().also { it[at] = order[0]; it[0] = id }
    }
}
