package com.samgoldsteinm.kestrellab.ui

/**
 * docs/whats-new.md as the What's New page reads it, with nothing of Android in it so the unit tests can check it. The file
 * is the release notes too (the build puts it in the app), newest lines at the top, one "- " line each.
 */
object WhatsNewNotes {
    /** How many lines are marked New the first time, when nothing says which lines the player has read. */
    const val FIRST_TIME = 6

    /** Each "- " line, without the dash; a line that doesn't start so belongs to the one before it. Blank lines are dropped. */
    fun items(text: String): List<String> {
        val all = ArrayList<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("- ") || line.startsWith("* ")) all += line.drop(2).trim()
            else if (all.isNotEmpty()) all[all.lastIndex] = all.last() + " " + line
        }
        return all
    }

    /** What marks a line as read: short, and the same for the same words on every device. */
    fun mark(item: String): String = Integer.toHexString(item.hashCode())

    /**
     * Which lines are new: those whose mark isn't among the ones already read. With no record at all (the first build that
     * has the page) only the top few count, rather than the whole history.
     */
    fun fresh(items: List<String>, read: Set<String>?): Set<Int> =
        if (read == null) items.indices.take(FIRST_TIME).toSet()
        else items.indices.filter { mark(items[it]) !in read }.toSet()

    /**
     * Whether the page opens by itself at this start: once for each new build, for someone who used the app before and
     * only when there is something new. A new player's first build is recorded without it.
     */
    fun opens(seenBuild: Int?, build: Int, returning: Boolean, freshCount: Int): Boolean = when {
        seenBuild == build -> false
        seenBuild == null && !returning -> false
        else -> freshCount > 0
    }
}
