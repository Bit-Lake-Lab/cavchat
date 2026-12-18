/*
 * Ported from Google AI Edge Gallery (customtasks/tinygarden and its web game), Copyright 2025
 * Google LLC, Apache License 2.0: the tools, the system prompt and the game's rules (a 3x3 garden,
 * two waterings to bloom, harvest goals that unlock the next seed).
 */
package com.bitlakelab.iagallery.feature.garden

import com.bitlakelab.cavs.mesh.ToolSpec
import com.bitlakelab.iagallery.feature.agent.ToolResult
import com.bitlakelab.iagallery.feature.chat.ToolCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

enum class Seed(val label: String) { Sunflower("sunflower"), Daisy("daisy"), Rose("rose"), Secret("secret") }

/** The inventory, in Gallery's order (its commands number items from 1). */
enum class GardenItem(val label: String, val seed: Seed? = null) {
    Sunflower("Sunflower", Seed.Sunflower), Daisy("Daisy", Seed.Daisy), Rose("Rose", Seed.Rose),
    Secret("Secret", Seed.Secret), Water("Water"), Harvest("Harvest"),
}

/** A plot: what grows there (stage 0 seed, 1 sprout, 2 bloom) and whether it was watered since. */
data class Plot(val seed: Seed? = null, val stage: Int = 0, val watered: Boolean = false) {
    val grown: Boolean get() = seed != null && stage >= 2
}

data class GardenState(
    val plots: List<Plot> = List(9) { Plot() },
    val selected: GardenItem = GardenItem.Sunflower,
    val harvested: Map<Seed, Int> = emptyMap(),
    val unlocked: Set<Seed> = setOf(Seed.Sunflower),
    /** What the garden says to the player (a locked seed, a goal reached). */
    val message: String? = null,
)

/** The game. [stepMs] paces the plots of one command so it plays out on screen. */
class TinyGarden(private val stepMs: Long = 250) {
    private val _state = MutableStateFlow(GardenState())
    val state: StateFlow<GardenState> = _state.asStateFlow()

    fun select(item: GardenItem) = _state.update { it.copy(selected = item, message = null) }

    fun reset() { _state.value = GardenState() }

    fun unlockAll() = _state.update { it.copy(unlocked = Seed.entries.toSet()) }

    /** Uses [item] on [plots] (1 to 9). Returns what happened, for the model and the log. */
    suspend fun use(item: GardenItem, plots: List<Int>): String {
        val seed = item.seed
        if (seed != null && seed !in _state.value.unlocked) {
            val msg = lockedMessage(seed)
            _state.update { it.copy(message = msg) }
            return msg
        }
        _state.update { it.copy(selected = item, message = null) }
        val valid = plots.filter { it in 1..9 }.distinct()
        val done = mutableListOf<Int>()
        for (p in valid) {
            val i = p - 1
            val plot = _state.value.plots[i]
            val changed = when {
                seed != null -> if (plot.seed == null) Plot(seed) else null
                item == GardenItem.Water -> if (plot.seed != null && !plot.grown) plot.copy(stage = plot.stage + 1, watered = true) else if (plot.seed != null) plot.copy(watered = true) else null
                else -> if (plot.seed != null) Plot() else null
            }
            if (changed != null) {
                if (item == GardenItem.Harvest && plot.grown) harvest(plot.seed!!)
                _state.update { s -> s.copy(plots = s.plots.toMutableList().also { it[i] = changed }) }
                done += p
                if (stepMs > 0) delay(stepMs)
            }
        }
        val what = when {
            seed != null -> "planted ${seed.label} in"
            item == GardenItem.Water -> "watered"
            else -> "harvested"
        }
        return if (done.isEmpty()) "nothing to do on plots ${valid.joinToString()}" else "$what plots ${done.joinToString()}"
    }

    private fun harvest(seed: Seed) {
        _state.update { s ->
            val count = (s.harvested[seed] ?: 0) + 1
            val next = when (seed) {
                Seed.Sunflower -> Seed.Daisy.takeIf { count >= GOALS.getValue(Seed.Sunflower) }
                Seed.Daisy -> Seed.Rose.takeIf { count >= GOALS.getValue(Seed.Daisy) }
                Seed.Rose -> Seed.Secret.takeIf { count >= GOALS.getValue(Seed.Rose) }
                Seed.Secret -> null
            }
            val unlockedNow = next != null && next !in s.unlocked
            s.copy(
                harvested = s.harvested + (seed to count),
                unlocked = if (next != null) s.unlocked + next else s.unlocked,
                message = if (unlockedNow) "${next!!.label.replaceFirstChar { it.uppercase() }} seeds unlocked!" else s.message,
            )
        }
    }

    private fun lockedMessage(seed: Seed): String = when (seed) {
        Seed.Daisy -> "Daisy is locked: harvest ${GOALS.getValue(Seed.Sunflower)} sunflowers first."
        Seed.Rose -> "Rose is locked: harvest ${GOALS.getValue(Seed.Daisy)} daisies first."
        Seed.Secret -> "The secret seed is locked: harvest ${GOALS.getValue(Seed.Rose)} roses first."
        Seed.Sunflower -> ""
    }

    companion object {
        /** Gallery's harvest goals. */
        val GOALS = mapOf(Seed.Sunflower to 5, Seed.Daisy to 6, Seed.Rose to 8)
    }
}

/** The model's side of the game: Gallery's three tools and its system prompt. */
class GardenTools(private val garden: TinyGarden) {
    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "water_plots", "Water one or more garden plots.",
            """{"type":"OBJECT","properties":{"plots":{"type":"ARRAY","items":{"type":"INTEGER"},"description":"The IDs of the plots to water."}},"required":["plots"]}""",
        ),
        ToolSpec(
            "plant_seed", "Plant a seed in one or more garden plots.",
            """{"type":"OBJECT","properties":{"seed":{"type":"STRING","description":"The name of the seed to plant."},"plots":{"type":"ARRAY","items":{"type":"INTEGER"},"description":"The IDs of the plots to plant a seed in."}},"required":["seed","plots"]}""",
        ),
        ToolSpec(
            "harvest_plots", "Harvest one or more garden plots.",
            """{"type":"OBJECT","properties":{"plots":{"type":"ARRAY","items":{"type":"INTEGER"},"description":"The IDs of the plots to harvest."}},"required":["plots"]}""",
        ),
    )

    /** What the last command did, for the next prompt (Gallery passes it the same way). */
    var last: Triple<String, String, String>? = null
        private set

    fun systemPrompt(): String {
        val parts = mutableListOf(SYSTEM_PROMPT)
        last?.let { (seed, plots, action) ->
            parts += "Here is the info about user's last action:"
            if (seed.isNotEmpty()) parts += "- seed: $seed"
            if (plots.isNotEmpty()) parts += "- plots: $plots"
            if (action.isNotEmpty()) parts += "- action: $action"
        }
        return parts.joinToString("\n")
    }

    private val json = Json { isLenient = true }

    suspend fun call(name: String, argumentsJson: String): ToolResult {
        val a = runCatching { json.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        val plots = when (val p = a["plots"] ?: a["plot"]) {
            is JsonArray -> p.mapNotNull { (it as? JsonPrimitive)?.intOrNull ?: (it as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull() }
            is JsonPrimitive -> p.contentOrNull.orEmpty().split(Regex("[^0-9]+")).mapNotNull { it.toIntOrNull() }
            else -> emptyList()
        }
        val n = name.lowercase().replace("_", "")
        val (item, seedName) = when (n) {
            "waterplots" -> GardenItem.Water to ""
            "harvestplots" -> GardenItem.Harvest to ""
            "plantseed" -> {
                val seed = (a["seed"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                // the names Gallery takes; a word around them ("da daisy", "sunflowers") is tolerated
                val s = seed.lowercase()
                val item = when {
                    "sunflower" in s -> GardenItem.Sunflower
                    "daisy" in s || "daisies" in s -> GardenItem.Daisy
                    "rose" in s -> GardenItem.Rose
                    "special" in s || "edge gallery" in s || "secret" in s -> GardenItem.Secret
                    // no seed named: the one selected in the inventory, as a tap on a plot would plant
                    s.isBlank() -> garden.state.value.selected.takeIf { it.seed != null }
                    else -> null
                } ?: return ToolResult("""{"error":"there is no seed called $seed"}""", ToolCard(title = "Unknown seed", text = seed))
                item to item.seed!!.label
            }
            else -> return ToolResult("""{"error":"no tool named $name"}""")
        }
        val outcome = garden.use(item, plots)
        val action = when (item) { GardenItem.Water -> "water"; GardenItem.Harvest -> "harvest"; else -> "plant" }
        last = Triple(seedName, plots.joinToString(", "), action)
        val result = buildJsonObject {
            put("result", if (outcome.startsWith("nothing") || outcome.contains("locked")) outcome else "success")
            if (seedName.isNotEmpty()) put("seed", seedName)
            put("plots", plots.joinToString(","))
        }
        return ToolResult(result.toString(), ToolCard(title = "${item.label} · plots ${plots.joinToString()}", text = outcome.replaceFirstChar { it.uppercase() }))
    }

    companion object {
        // Gallery's prompt, as written there (its doubled quotes included).
        val SYSTEM_PROMPT = """You are an assistant helping the user play a game about gardening.

The environment is a 3x3 grid of garden plots. The plots are numbered 1 through 9.

**Garden Plot Layout**:

- Row 1: Plots 1, 2, 3 (top row)
- Row 2: Plots 4, 5, 6 (middle row)
- Row 3: Plots 7, 8, 9 (bottom row)

Help the user plant seeds, water plots, and harvest flowers.

There are 4 kinds of seeds you can plant:

1. sunflower
2. daisy
3. rose
4. special (edge gallery, special, secret)

Plot Array: For each action, identify all individual plot numbers (1-9) or implied plots (e.g., 'top row' -> 1, 2, 3) and collect them into the `plots` list.

Tips:

- ""top row"" has plots 1, 2, 3.
- ""middle row"" has plots 4, 5, 6.
- ""bottom row"" has plots 7, 8, 9.
- ""left column"" has plots 1, 4, 7.
- ""middle column"" has plots 2, 5, 8.
- ""right column"" has plots 3, 6, 9.
"""
    }
}
