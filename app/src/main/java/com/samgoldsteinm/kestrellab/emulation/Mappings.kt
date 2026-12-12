package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.ui.consoleButtons
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * A button on a controller that can be given another job. `bit` is its place on the controller, as Pads reads it. The
 * d-pad and sticks keep their meaning, and Start stays Start, so there is always a way to the menu.
 */
enum class PadSource(val label: String, val bit: Int) {
    South("A · bottom", Pad.B), East("B · right", Pad.A), West("X · left", Pad.Y), North("Y · top", Pad.X),
    L1("L1 · left bumper", Pad.L), R1("R1 · right bumper", Pad.R), L2("L2 · left trigger", Pad.L2), R2("R2 · right trigger", Pad.R2),
    L3("L3 · left stick press", Pad.L3), R3("R3 · right stick press", Pad.R3), Select("Select", Pad.SELECT);

    /**
     * What the button does with no mapping: the console's button in the same place. Consoles without a second pair of
     * triggers take L2 and R2 as L and R.
     */
    fun standard(system: GameSystem): Int {
        val apart = consoleButtons(system).any { it.first and (Pad.L2 or Pad.R2 or Pad.L3 or Pad.R3) != 0 }
        return if (apart) bit else when (this) { L2 -> Pad.L; R2 -> Pad.R; L3, R3 -> 0; else -> bit }
    }
}

/** A named set of jobs for one console. A button that isn't listed keeps its standard one; 0 does nothing. */
data class Mapping(val id: String, val name: String, val system: GameSystem, val jobs: Map<PadSource, Int> = emptyMap()) {
    fun job(source: PadSource) = jobs[source] ?: source.standard(system)
}

/** The mappings, the one each console uses, and Standard for those that use none. A game can name its own (GameChoices). */
object Mappings {
    private val store by lazy { KestrelApp.context.getSharedPreferences("mappings", Context.MODE_PRIVATE) }
    var all by mutableStateOf(emptyList<Mapping>())
        private set
    private var chosen by mutableStateOf(emptyMap<String, String>())

    init {
        runCatching {
            val list = JSONArray(store.getString("all", "[]"))
            all = (0 until list.length()).mapNotNull { index ->
                val one = list.getJSONObject(index)
                val jobs = one.getJSONObject("jobs")
                val system = GameSystem.of(one.getString("system")) ?: return@mapNotNull null
                Mapping(one.getString("id"), one.getString("name"), system, PadSource.entries.filter { jobs.has(it.name) }.associateWith { jobs.getInt(it.name) })
            }
            val used = JSONObject(store.getString("chosen", "{}")!!)
            chosen = used.keys().asSequence().associateWith { used.getString(it) }
        }
    }

    private fun save() {
        store.edit {
            putString("all", JSONArray(all.map { one ->
                JSONObject().put("id", one.id).put("name", one.name).put("system", one.system.id)
                    .put("jobs", JSONObject(one.jobs.entries.associate { it.key.name to it.value }))
            }).toString())
            putString("chosen", JSONObject(chosen).toString())
        }
        Session.applySettings()
    }

    fun of(system: GameSystem) = all.filter { it.system == system }.sortedBy { it.name.lowercase() }
    fun find(id: String?) = all.firstOrNull { it.id == id }
    fun chosen(system: GameSystem) = find(chosen[system.id])
    fun active(game: Game) = find(GameSettings[game].mapping)?.takeIf { it.system == game.system } ?: chosen(game.system)

    /** The first mapping made for a console becomes the one it uses. */
    fun add(system: GameSystem): Mapping {
        val names = of(system).map { it.name }
        val name = generateSequence(1) { it + 1 }.map { "Mapping $it" }.first { it !in names }
        val new = Mapping(UUID.randomUUID().toString(), name, system)
        all = all + new
        if (chosen(system) == null) chosen = chosen + (system.id to new.id)
        save()
        return new
    }

    fun update(mapping: Mapping) { all = all.map { if (it.id == mapping.id) mapping else it }; save() }
    fun delete(mapping: Mapping) { all = all - mapping; chosen = chosen.filterValues { it != mapping.id }; save() }
    fun use(system: GameSystem, mapping: Mapping?) { chosen = if (mapping == null) chosen - system.id else chosen + (system.id to mapping.id); save() }
}
