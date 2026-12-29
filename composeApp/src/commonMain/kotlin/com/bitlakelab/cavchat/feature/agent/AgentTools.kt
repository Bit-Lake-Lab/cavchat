package com.bitlakelab.cavchat.feature.agent

import com.bitlakelab.cavs.mesh.ToolSpec
import com.bitlakelab.cavchat.feature.chat.ToolCard
import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.JsEngine
import com.bitlakelab.cavchat.platform.PlatformActions
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** What a tool gave back: [text] goes to the model, [card] is shown to the user. */
data class ToolResult(val text: String, val card: ToolCard? = null)

/**
 * Gallery's agent tools: `load_skill` (a skill's instructions), `run_js` (a skill's script) and
 * `run_intent` (an action of the platform). Some skills also run natively (Wikipedia, the map,
 * the hash, the mood log), so they work where there is no web view.
 */
class AgentToolbox(
    private val skills: SkillRepository,
    private val js: JsEngine,
    private val actions: PlatformActions,
    private val http: HttpClient,
    private val dataDir: String,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Whether [skill] can run on this device: its scripts need a web view, unless this app runs it itself. */
    fun runsHere(skill: Skill): Boolean = !skill.hasScripts || js.available || skill.name in NATIVE

    /** The skills with scripts this app runs without a web view (see [native]). */
    companion object {
        val NATIVE = setOf("query-wikipedia", "interactive-map", "calculate-hash", "mood-tracker")
    }

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "load_skill",
            "Loads the instructions of a skill. Call it before using a skill.",
            """{"type":"object","properties":{"skill_name":{"type":"string","description":"The name of the skill, from the list of skills."}},"required":["skill_name"]}""",
        ),
        ToolSpec(
            "run_js",
            "Runs a script of a skill, as the skill's instructions say.",
            """{"type":"object","properties":{"skill_name":{"type":"string","description":"The skill the script belongs to."},"script_name":{"type":"string","description":"The script file, usually index.html."},"data":{"type":"string","description":"A JSON string with the fields the skill's instructions list."}},"required":["skill_name","data"]}""",
        ),
        ToolSpec(
            "run_intent",
            "Asks the device to do something, as a skill's instructions say (for example send_email).",
            """{"type":"object","properties":{"intent":{"type":"string","description":"The intent name, for example send_email."},"parameters":{"type":"string","description":"A JSON string with the intent's fields."}},"required":["intent","parameters"]}""",
        ),
    )

    /**
     * The skills to offer for [message]. When it is about files ([forFiles]), a skill of the app is
     * offered only if the message names it: small models call one instead of writing the file.
     */
    fun offered(message: String, forFiles: Boolean): List<Skill> {
        val here = skills.enabledSkills.filter(::runsHere)
        if (!forFiles) return here
        val words = message.lowercase().split(Regex("[^\\p{L}\\d]+")).toSet()
        return here.filter { s -> !s.builtIn || s.name.split('-').any { it.length >= 3 && it in words } }
    }

    /** [offered]: the skills listed; [others]: tools the chat gives besides these. */
    fun systemPrompt(offered: List<Skill> = skills.enabledSkills.filter(::runsHere), others: List<String> = emptyList()): String {
        val list = offered.joinToString("\n") { "- ${it.name}: ${it.description}" }
        val tools = (specs.map { it.name } + others).let { it.dropLast(1).joinToString(", ") + " and " + it.last() }
        return """
            You are a helpful assistant on this device that can use skills.
            Skills:
            $list

            Skills are not tools: your only tools are $tools. When a request matches a skill, call load_skill with the skill's name first, then follow its instructions, which may ask you to call run_js (with the skill's name and its data) or run_intent. Answer directly when no skill fits. After a tool answers, reply to the user in plain language and keep it short.
        """.trimIndent()
    }

    suspend fun call(name: String, argumentsJson: String): ToolResult {
        val args = runCatching { json.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject }.getOrElse {
            return ToolResult("""{"error":"the arguments are not a JSON object"}""")
        }
        return runCatching {
            when (name) {
                "load_skill" -> loadSkill(args.str("skill_name") ?: args.str("name"))
                "run_js" -> runJs(args.str("skill_name") ?: args.str("skill"), args.str("script_name") ?: "index.html", args.raw("data"))
                "run_intent" -> runIntent(args.str("intent").orEmpty(), args.raw("parameters"))
                // small models often call a skill as if it were a tool: run it with those arguments, or load it
                else -> skills.find(name)?.takeIf { it.name !in skills.disabled.value }?.let { skill -> asTool(skill, args) }
                    ?: ToolResult(errorJson("no tool named $name; the tools are load_skill, run_js and run_intent"))
            }
        }.getOrElse { ToolResult(errorJson(it.message ?: it::class.simpleName ?: "failed")) }
    }

    /**
     * A skill called by its own name. With arguments it runs with them; when that fails (the model
     * guessed the fields), the answer carries the skill's instructions so the next call is right.
     */
    private suspend fun asTool(skill: Skill, args: JsonObject): ToolResult {
        if (!skill.hasScripts || args.isEmpty()) return loadSkill(skill.name)
        val r = runJs(skill.name, "index.html", args.raw("data").takeIf { "data" in args } ?: args.toString())
        val failed = runCatching { json.parseToJsonElement(r.text).jsonObject.containsKey("error") }.getOrDefault(false)
        if (!failed) return r
        return r.copy(
            text = r.text + "\nNothing was done: that call did not follow the skill's instructions, which are:\n" +
                skill.instructions + "\nDo not tell the user it worked. Call run_js now with skill_name \"${skill.name}\" and data as the instructions say.",
        )
    }

    private fun loadSkill(name: String?): ToolResult {
        val skill = name?.let(skills::find)?.takeIf { it.name !in skills.disabled.value }
            ?: return ToolResult(errorJson("no enabled skill named '$name'. Skills: ${skills.enabledSkills.joinToString { it.name }}"))
        return ToolResult(
            "Instructions of the skill ${skill.name}:\n${skill.instructions}",
            ToolCard(title = "Loaded skill: ${skill.name}", text = skill.description),
        )
    }

    private suspend fun runJs(skillName: String?, script: String, data: String): ToolResult {
        val skill = skillName?.let(skills::find) ?: guessSkill(data) ?: return ToolResult(errorJson("no skill named '$skillName'"))
        native(skill.name, data)?.let { return it }
        val page = Files.join(skills.dir(skill), "scripts", script.substringAfterLast('/'))
        if (!js.available) {
            return ToolResult(errorJson("the skill ${skill.name} needs a web view to run its script, and this platform has none"))
        }
        if (!Files.exists(page)) return ToolResult(errorJson("the skill ${skill.name} has no script $script"))
        return fromScript(skill, js.run(page, data))
    }

    /** Turns a script's JSON answer ({result, error, image: {base64}, webview: {url, iframe}}) into a result. */
    private fun fromScript(skill: Skill, answer: String): ToolResult {
        val o = runCatching { json.parseToJsonElement(answer).jsonObject }.getOrNull() ?: return ToolResult(answer)
        o.str("error")?.let { return ToolResult(errorJson(it), ToolCard(title = skill.name, text = "Error: $it")) }
        val result = o["result"]?.let { if (it is JsonPrimitive) it.contentOrNull else it.toString() }
        val image = (o["image"] as? JsonObject)?.str("base64")?.let { saveImage(it) }
        val webview = o["webview"] as? JsonObject
        val iframe = (webview?.get("iframe") as? JsonPrimitive)?.contentOrNull == "true"
        val web = webview?.let { w ->
            val url = w.str("url")?.replace(" ", "%20") ?: return@let null
            if (url.startsWith("http")) url else "file://" + Files.join(skills.dir(skill), "assets", url.removePrefix("/"))
        }
        val text = result ?: when {
            image != null -> "An image was shown to the user."
            web != null -> "A view was shown to the user."
            else -> "Done."
        }
        return ToolResult(text, ToolCard(title = skill.name, text = result, imagePath = image, url = web, iframe = iframe, openUrl = web?.takeIf { iframe }))
    }

    private fun saveImage(dataUrl: String): String? {
        val b64 = dataUrl.substringAfter("base64,", dataUrl)
        val bytes = runCatching { kotlin.io.encoding.Base64.decode(b64) }.getOrNull() ?: return null
        val path = Files.join(dataDir, "agent", "images", "${bytes.contentHashCode().toUInt().toString(16)}.png")
        Files.writeBytes(path, bytes)
        return path
    }

    private fun runIntent(intent: String, parameters: String): ToolResult {
        val p = runCatching { json.parseToJsonElement(parameters).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        return when (intent.lowercase()) {
            "send_email" -> {
                val to = p.str("extra_email") ?: p.str("email") ?: p.str("to") ?: ""
                val subject = p.str("extra_subject") ?: p.str("subject") ?: ""
                val body = p.str("extra_text") ?: p.str("body") ?: p.str("text") ?: ""
                val ok = actions.sendEmail(to, subject, body)
                ToolResult(
                    if (ok) """{"result":"The mail app opened with the email to $to; the user sends it."}""" else errorJson("no mail app"),
                    ToolCard(title = "Email to $to", text = "Subject: $subject\n\n$body"),
                )
            }
            else -> ToolResult(errorJson("unknown intent $intent"))
        }
    }

    /** Skills this app runs without a web view. */
    private suspend fun native(skill: String, data: String): ToolResult? {
        val d = runCatching { json.parseToJsonElement(data).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        return when (skill) {
            "query-wikipedia" -> wikipedia(d.str("topic").orEmpty(), d.str("lang") ?: "en")
            "interactive-map" -> {
                val location = d.str("location").orEmpty()
                val q = PlatformActions.encode(location)
                ToolResult(
                    """{"result":"A map of $location is shown to the user."}""",
                    ToolCard(title = location, text = "Map", url = "https://maps.google.com/maps?q=$q&output=embed", iframe = true, openUrl = "https://maps.google.com/maps?q=$q"),
                )
            }
            "calculate-hash" -> {
                val hex = Sha1.hex(d.str("text").orEmpty().encodeToByteArray())
                ToolResult("""{"result":"$hex"}""", ToolCard(title = "SHA-1", text = hex))
            }
            "mood-tracker" -> if (js.available) null else MoodLog(Files.join(dataDir, "agent", "mood.json")).handle(d)
            else -> null
        }
    }

    private suspend fun wikipedia(topic: String, lang: String): ToolResult {
        if (topic.isBlank()) return ToolResult(errorJson("No topic provided to search."))
        val l = lang.lowercase().filter { it.isLetter() }.take(3).ifEmpty { "en" }
        val r = http.get("https://$l.wikipedia.org/w/api.php") {
            parameter("action", "query"); parameter("format", "json"); parameter("generator", "search")
            parameter("gsrsearch", topic); parameter("gsrlimit", "1"); parameter("prop", "extracts")
            parameter("explaintext", "1"); parameter("exintro", "1")
        }
        check(r.status.isSuccess()) { "Wikipedia answered HTTP ${r.status.value}" }
        val pages = (json.parseToJsonElement(r.bodyAsText()).jsonObject["query"] as? JsonObject)?.get("pages") as? JsonObject
        val page = pages?.values?.firstOrNull()?.jsonObject
            ?: return ToolResult(errorJson("No Wikipedia articles found matching '$topic' in language '$l'."))
        val title = page.str("title").orEmpty()
        val max = when (l) { "zh" -> 1500; "fr" -> 4300; "es" -> 4500; else -> 5000 }
        var extract = page.str("extract").orEmpty()
        if (extract.length > max) extract = extract.take(max) + "\n\n... [TRUNCATED TO SAVE CONTEXT]"
        val out = buildJsonObject { put("title", title); put("result", "--- SUMMARY ---\n$extract") }
        return ToolResult(
            out.toString(),
            ToolCard(title = title, text = extract.take(600), openUrl = "https://$l.wikipedia.org/wiki/${PlatformActions.encode(title.replace(' ', '_'))}"),
        )
    }

    private fun guessSkill(data: String): Skill? =
        if (skills.enabledSkills.count { it.hasScripts } == 1) skills.enabledSkills.first { it.hasScripts } else null

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    /** A field that should be a JSON string but that models also give as an object. */
    private fun JsonObject.raw(key: String): String = when (val v: JsonElement? = this[key]) {
        null -> "{}"
        is JsonPrimitive -> v.contentOrNull ?: "{}"
        else -> v.toString()
    }

    private fun errorJson(message: String) = buildJsonObject { put("error", message) }.toString()
}
