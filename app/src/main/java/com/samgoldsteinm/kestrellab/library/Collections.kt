package com.samgoldsteinm.kestrellab.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A list of games the player made ("Couch co-op", "Finish this year"). A game can be in any number of them. */
@Serializable
data class GameCollection(val id: String, val name: String, val games: List<String> = emptyList(), val createdAt: Long = 0)

/** The library's filters besides the console and the search. Null is any. */
data class LibraryFilter(
    val collection: GameCollection? = null,
    val genre: String? = null,
    /** At least this many players. */
    val players: Int? = null,
    /** 1990 is 1990 to 1999. */
    val decade: Int? = null,
) {
    /** Whether anything besides the collection narrows the games shown (the filter button shows it). */
    val narrowing: Boolean get() = genre != null || players != null || decade != null

    fun matches(game: Game): Boolean =
        (collection == null || game.id in collection.games) &&
            (genre == null || game.genre == genre) &&
            (players == null || (game.players ?: 0) >= players) &&
            (decade == null || game.year?.let { it / 10 * 10 } == decade)

    companion object {
        /** The genres the games have, A to Z. */
        fun genres(games: List<Game>): List<String> = games.mapNotNullTo(sortedSetOf(String.CASE_INSENSITIVE_ORDER)) { it.genre }.toList()
        /** The decades the games came out in, oldest first. */
        fun decades(games: List<Game>): List<Int> = games.mapNotNullTo(sortedSetOf()) { game -> game.year?.let { it / 10 * 10 } }.toList()
        /** The player counts worth filtering by, of those the games have. */
        fun playerCounts(games: List<Game>): List<Int> = listOf(2, 3, 4).filter { count -> games.any { (it.players ?: 0) >= count } }
    }
}

/**
 * The player's collections, kept on this device in collections.json beside the library. As on the iPhone, they are shown
 * on the home screen under the consoles.
 */
object Collections {
    private val json = Json { ignoreUnknownKeys = true }
    private val file get() = File(KestrelApp.context.filesDir, "collections.json")
    private val writing = Mutex()
    private val serializer = ListSerializer(GameCollection.serializer())

    var all by mutableStateOf(emptyList<GameCollection>())
        private set

    suspend fun load() {
        val read = withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString(serializer, file.readText()) }.getOrElse {
                if (file.exists()) file.copyTo(File(file.path + ".unreadable"), overwrite = true)
                emptyList()
            }
        }
        all = read
    }

    private fun change(next: List<GameCollection>) {
        all = next
        KestrelApp.scope.launch {
            writing.withLock {
                val latest = all
                withContext(Dispatchers.IO) {
                    val part = File(file.path + ".part")
                    part.writeText(json.encodeToString(serializer, latest))
                    if (!part.renameTo(file)) part.copyTo(file, overwrite = true)
                }
            }
        }
    }

    fun find(id: String?) = all.firstOrNull { it.id == id }
    /** The collections a game is in. */
    fun of(game: String) = all.filter { game in it.games }

    /** A new collection, with these games in it. Its id, or null for an empty name. */
    fun create(name: String, games: List<String> = emptyList()): String? {
        val made = Edits.create(all, name, games, UUID.randomUUID().toString(), System.currentTimeMillis()) ?: return null
        change(made.first)
        return made.second
    }

    fun rename(id: String, name: String) = change(Edits.rename(all, id, name))
    fun delete(id: String) = change(Edits.delete(all, id))
    /** In, or out again. */
    fun toggle(game: String, id: String) = change(Edits.toggle(all, game, id))
    fun add(games: Collection<String>, id: String) = change(Edits.add(all, games, id))
    fun remove(games: Collection<String>, id: String) = change(Edits.remove(all, games, id))

    /** The changes, on their own, so they can be tried without files. */
    object Edits {
        fun create(all: List<GameCollection>, name: String, games: List<String>, id: String, now: Long): Pair<List<GameCollection>, String>? {
            val plain = name.trim().ifEmpty { return null }
            return (all + GameCollection(id, plain, games.distinct(), now)) to id
        }

        fun rename(all: List<GameCollection>, id: String, name: String): List<GameCollection> {
            val plain = name.trim().ifEmpty { return all }
            return all.map { if (it.id == id) it.copy(name = plain) else it }
        }

        fun delete(all: List<GameCollection>, id: String) = all.filter { it.id != id }

        fun toggle(all: List<GameCollection>, game: String, id: String) = all.map {
            if (it.id != id) it else if (game in it.games) it.copy(games = it.games - game) else it.copy(games = it.games + game)
        }

        fun add(all: List<GameCollection>, games: Collection<String>, id: String) = all.map {
            if (it.id != id) it else it.copy(games = (it.games + games).distinct())
        }

        fun remove(all: List<GameCollection>, games: Collection<String>, id: String) = all.map {
            if (it.id != id) it else it.copy(games = it.games.filter { game -> game !in games })
        }
    }
}
