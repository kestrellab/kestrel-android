package com.samgoldsteinm.kestrellab.library

import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Whether two files are the same game: for the same console, with the same name. The name is the database's when the file
 * was recognised, else the file's own (or the one the player gave it), so a renamed, zipped or second copy is found out.
 *
 * Another region, language, revision or dump of a game is the same game. Anything else a name says in brackets (a hack, a
 * translation, a demo, another disc, an update) makes it a game of its own. A file whose name says nothing ("disc.gdi",
 * "EBOOT.PBP") is only compared once it is recognised.
 */
object SameGame {
    /** Off only while the self-test adds its one folder a second time, as a cloud's. */
    @Volatile var watching = true

    /** What a game goes by: its names, plain, and what sets it apart from others of that name. */
    data class Name(val titles: Set<String>, val apart: Set<String>)

    private val names = ConcurrentHashMap<Triple<String?, String, String>, Name>()

    fun name(game: Game): Name = names.getOrPut(Triple(game.known, game.title, game.fileName)) { name(game.known, game.title, game.fileName) }

    internal fun name(known: String?, title: String, fileName: String): Name {
        // A name in the database is a whole name: what follows its last full stop isn't a file's ending.
        val said = known ?: fileName.substringBeforeLast('.').replace(COPY, "")
        val titles = setOfNotNull(plain(title), plain(if (known != null) GameIndex.displayTitle(known) else Library.titleOf("$said.x")))
        return Name(titles, TAG.findAll(said).mapNotNull { apart(it.groupValues[1].trim(), it.value.trim().startsWith("[")) }.toSet())
    }

    /** "Zelda - Copy", as Windows names a second copy. */
    private val COPY = Regex("""\s+-\s+copy$""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("""[(\[]([^)\]]*)[)\]]""")
    private val ACCENTS = Regex("[\u0300-\u036F]")
    private val ARTICLE = Regex("""^(the|an|a)\s+(?=\S)""")
    /** Names many different games' files have. */
    private val SAYS_NOTHING = Regex("""(eboot|boot|main|default|game|rom|disc|disk|cd|dvd|gd|track|image|img|iso|file|download|backup|dump|unknown|untitled|index|param|content|data|base|floppy|tape|autorun)\d*""")

    /** A title as letters and digits only: no case, accents, punctuation or leading article. Null when it says nothing. */
    internal fun plain(title: String): String? {
        val flat = Normalizer.normalize(Normalizer.normalize(title, Normalizer.Form.NFD).replace(ACCENTS, ""), Normalizer.Form.NFC)
            .lowercase().replace("&", " and ").replace("+", " plus ").trim().replace(ARTICLE, "")
        return flat.filter { it.isLetterOrDigit() }.takeIf { it.isNotEmpty() && !SAYS_NOTHING.matches(it) }
    }

    private val PLACES = setOf("U", "E", "J", "W", "K", "G", "F", "S", "I", "UE", "EU", "JU", "UJ", "JE", "JUE", "UEJ", "US", "JP", "UK", "PAL", "NTSC", "NTSC-U", "NTSC-J")
    private val LANGUAGE = Regex("""[A-Z][a-z](-[A-Z][A-Za-z]+)?(\+[A-Z][a-z])*|M\d{1,2}|english|french|german|spanish|italian|japanese""")
    private val SAME = listOf(
        // Revisions and versions, years, and the number a browser gives a file downloaded twice.
        Regex("""(rev|version|ver|v)[\s.]*[a-z0-9][\d.]*[a-z]?""", RegexOption.IGNORE_CASE), Regex("""\d{1,2}|(19|20)\d\d(-\d\d(-\d\d)?)?"""),
        // Reprints, and what the cartridge can do besides.
        Regex("""re-?release|reprint|greatest hits|platinum( hits)?|player'?s choice|nintendo selects|the best|virtual console|unl|aftermarket|alt( \d+)?|(sgb|gb|ndsi|cgb|gba|rumble)[ -](enhanced|compatible|version)|made in .*""", RegexOption.IGNORE_CASE),
        // A disc's serial: each region has its own.
        Regex("""[A-Z]{4}[-_ ]?\d{3}\.?\d{2}"""))
    private val DUMP = Regex("""!|[abfo]\d*""")
    private val DISC_CODE = Regex("""(?=.*\d)[A-Z][A-Z0-9]{3}[A-Z0-9]{2}""")
    /** A Switch game's own number; an update's or add-on's ends otherwise. */
    private val BASE_ID = Regex("""[0-9A-F]{13}000""", RegexOption.IGNORE_CASE)
    private val DISC = Regex("""(?:disc|disk|cd)\s*0*(\d{1,2})(?:\s*(?:of|/)\s*\d{1,2})?""", RegexOption.IGNORE_CASE)

    /** What a tag says that makes this another game, or null when it doesn't. */
    private fun apart(tag: String, square: Boolean): String? {
        if (tag.isEmpty() || BASE_ID.matches(tag) || square && (DUMP.matches(tag) || DISC_CODE.matches(tag))) return null
        // A game's first disc stands for the game, as a list of its discs does.
        DISC.matchEntire(tag)?.let { return if (it.groupValues[1].toInt() == 1) null else "disc ${it.groupValues[1].toInt()}" }
        val same = tag.split(',').map { it.trim() }.all { part -> GameIndex.isRegion(part) || part in PLACES || LANGUAGE.matches(part) || SAME.any { it.matches(part) } }
        return if (same) null else tag.lowercase()
    }

    /** Whether another of these games may play from this game's very file: the same name and size, however it is reached. */
    fun fileInUse(game: Game, games: Collection<Game>): Boolean = games.any {
        it.id != game.id && it.size == game.size && it.fileName.substringAfterLast('/').equals(game.fileName.substringAfterLast('/'), ignoreCase = true)
    }

    /** Games to compare others with, found by console and name. */
    class Index(games: Collection<Game>, private val folderOf: (Game) -> String = DiscSets::folderOf) {
        private val by = HashMap<Pair<GameSystem, String>, MutableList<Game>>()
        init { games.forEach(::add) }

        fun add(game: Game) { for (title in name(game).titles) by.getOrPut(game.system to title) { mutableListOf() } += game }

        /** The game here that this one is a copy of, or null. */
        fun find(game: Game): Game? {
            if (!watching) return null
            val own = name(game)
            return own.titles.firstNotNullOfOrNull { title -> by[game.system to title]?.firstOrNull { it.id != game.id && name(it).apart == own.apart && !parts(it, game) } }
        }

        /** A list of discs and a disc beside it belong together: DiscSets shows them as one. */
        private fun parts(one: Game, other: Game) = (one.extension == "m3u") != (other.extension == "m3u") && folderOf(one) == folderOf(other)
    }
}
