package com.bitlakelab.iagallery.feature.agent

import com.bitlakelab.iagallery.feature.chat.ToolCard
import com.bitlakelab.iagallery.platform.Files
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.time.Clock

/** The mood-tracker skill's actions, for platforms without a web view; one entry a day in a JSON file. */
class MoodLog(private val file: String) {
    @Serializable
    data class Entry(val score: Int, val comment: String = "")

    private val serializer = MapSerializer(String.serializer(), Entry.serializer())
    private val json = Json { prettyPrint = true }

    private fun read(): Map<String, Entry> = runCatching { Files.readText(file)?.let { json.decodeFromString(serializer, it) } }.getOrNull() ?: emptyMap()
    private fun write(m: Map<String, Entry>) = Files.writeText(file, json.encodeToString(serializer, m))

    fun handle(d: JsonObject): ToolResult {
        fun s(k: String) = (d[k] as? JsonPrimitive)?.contentOrNull
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        val date = when (val v = s("date")?.lowercase()?.trim()) {
            null, "", "today" -> today.toString()
            "yesterday" -> today.minus(DatePeriod(days = 1)).toString()
            else -> runCatching { LocalDate.parse(v).toString() }.getOrDefault(v)
        }
        val all = read()
        val text = when (s("action")) {
            "log_mood" -> {
                val score = s("score")?.toDoubleOrNull()?.toInt()?.coerceIn(1, 10) ?: return result("Mood Tracker error: a score from 1 to 10 is needed")
                write(all + (date to Entry(score, s("comment").orEmpty())))
                "Logged mood $score/10 for $date."
            }
            "get_mood" -> all[date]?.let { "On $date your mood was ${it.score}/10${if (it.comment.isNotBlank()) " (${it.comment})" else ""}." }
                ?: "No mood entry for $date."
            "get_history" -> {
                val days = s("days")?.toDoubleOrNull()?.toInt() ?: 7
                val h = all.keys.sorted().takeLast(days)
                if (h.isEmpty()) "No mood entries yet." else "Here is your mood history (oldest first):\n" +
                    h.joinToString("\n") { k -> val e = all.getValue(k); "- $k: ${e.score}/10${if (e.comment.isNotBlank()) " (${e.comment})" else ""}" }
            }
            "delete_mood" -> if (date in all) { write(all - date); "Deleted mood entry for $date." } else "No mood entry found to delete for $date."
            "export_data" -> "Here is your raw mood data:\n\n" + json.encodeToString(serializer, all)
            "wipe_data" -> { write(emptyMap()); "All your mood history has been deleted." }
            else -> return result("Mood Tracker error: Unknown action: ${s("action")}")
        }
        return ToolResult(buildJsonObject { put("result", text) }.toString(), ToolCard(title = "Mood tracker", text = text))
    }

    private fun result(error: String) = ToolResult(buildJsonObject { put("error", error) }.toString())

}
