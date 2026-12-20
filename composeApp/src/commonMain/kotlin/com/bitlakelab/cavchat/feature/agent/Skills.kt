package com.bitlakelab.cavchat.feature.agent

import com.bitlakelab.cavchat.platform.Files
import com.bitlakelab.cavchat.platform.Platform
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A skill as Gallery's Agent Skills defines it: a SKILL.md (front matter + instructions) and optional scripts. */
data class Skill(
    val name: String,
    val description: String,
    val instructions: String,
    /** Files of the skill relative to its directory (`scripts/index.html`, `assets/...`). */
    val files: List<String>,
    val builtIn: Boolean,
    /** Where a custom skill came from. */
    val url: String? = null,
) {
    val hasScripts: Boolean get() = files.any { it.startsWith("scripts/") }

    /** Runs scripts or device actions: only a model that calls tools can use it. */
    val needsTools: Boolean get() = hasScripts || TOOL_WORDS.containsMatchIn(instructions)

    private companion object {
        val TOOL_WORDS = Regex("""\brun_(js|intent)\b""")
    }
}

data class SkillMd(val name: String, val description: String, val body: String)

/** Parses a SKILL.md: YAML-ish front matter with `name` and `description`, then the instructions. */
fun parseSkillMd(text: String): SkillMd? {
    val t = text.replace("\r\n", "\n").trimStart()
    if (!t.startsWith("---")) return null
    val end = t.indexOf("\n---", 3).takeIf { it > 0 } ?: return null
    val front = t.substring(3, end).lines()
    fun field(key: String) = front.firstOrNull { it.trim().startsWith("$key:") }?.substringAfter(':')?.trim()?.trim('"', '\'')
    val name = field("name")?.takeIf { it.isNotBlank() } ?: return null
    return SkillMd(name, field("description").orEmpty(), t.substring(end + 4).trim())
}

@Serializable
private data class SkillIndex(val skills: List<Entry>) {
    @Serializable
    data class Entry(val name: String, val files: List<String>)
}

@Serializable
private data class SkillState(val disabled: Set<String> = emptySet(), val custom: List<String> = emptyList())

/**
 * The built-in skills (Gallery's, bundled under `files/skills`) and the ones added from a URL.
 * Every skill's files are kept under `<data>/skills/<name>/`, where a web view can load them.
 */
class SkillRepository(
    platform: Platform,
    private val http: HttpClient,
    private val readResource: suspend (String) -> ByteArray,
) {
    private val root = Files.join(platform.dataDir, "skills")
    private val stateFile = Files.join(root, "state.json")
    private val json = Json { ignoreUnknownKeys = true }

    private val _skills = MutableStateFlow<List<Skill>>(emptyList())
    val skills: StateFlow<List<Skill>> = _skills.asStateFlow()

    private var state = runCatching { Files.readText(stateFile)?.let { json.decodeFromString<SkillState>(it) } }.getOrNull() ?: SkillState()
    private val _disabled = MutableStateFlow(state.disabled)
    val disabled: StateFlow<Set<String>> = _disabled.asStateFlow()

    private var loaded = false

    fun dir(skill: Skill): String = Files.join(root, if (skill.builtIn) "builtin" else "custom", skill.name)

    val enabledSkills: List<Skill> get() = _skills.value.filter { it.name !in _disabled.value }

    /** By name; `query_wikipedia` and `Query Wikipedia` find `query-wikipedia`, as models write it either way. */
    fun find(name: String): Skill? {
        fun key(s: String) = s.trim().lowercase().replace(Regex("[\\s_]+"), "-")
        return _skills.value.firstOrNull { key(it.name) == key(name) }
    }

    suspend fun load() {
        if (loaded) return
        val index = json.decodeFromString<SkillIndex>(readResource("files/skills/index.json").decodeToString())
        val builtIn = index.skills.mapNotNull { e ->
            val md = parseSkillMd(readResource("files/skills/${e.name}/SKILL.md").decodeToString()) ?: return@mapNotNull null
            val skill = Skill(md.name, md.description, md.body, e.files, builtIn = true)
            // the files on disk, for the web view (refreshed on every start: the app may have new ones)
            e.files.forEach { f -> Files.writeBytes(Files.join(dir(skill), f), readResource("files/skills/${e.name}/$f")) }
            skill
        }
        val custom = state.custom.mapNotNull { name ->
            val d = Files.join(root, "custom", name)
            val md = Files.readText(Files.join(d, "SKILL.md"))?.let(::parseSkillMd) ?: return@mapNotNull null
            val url = Files.readText(Files.join(d, ".source"))
            Skill(md.name, md.description, md.body, listFiles(d), builtIn = false, url = url)
        }
        _skills.value = builtIn + custom
        loaded = true
    }

    fun setEnabled(name: String, enabled: Boolean) {
        state = state.copy(disabled = if (enabled) state.disabled - name else state.disabled + name)
        _disabled.value = state.disabled
        save()
    }

    /**
     * Adds a skill from [url]: a skill directory (its SKILL.md and `scripts/index.html` are fetched)
     * or a SKILL.md itself.
     */
    suspend fun addFromUrl(url: String): Result<Skill> = runCatching {
        val base = url.trim().removeSuffix("/").removeSuffix("/SKILL.md")
        val mdText = fetch("$base/SKILL.md") ?: error("no SKILL.md at $base")
        val md = parseSkillMd(mdText) ?: error("$base/SKILL.md has no front matter with a name")
        require(md.name.matches(NAME)) { "invalid skill name '${md.name}'" }
        require(_skills.value.none { it.builtIn && it.name == md.name }) { "a built-in skill is called '${md.name}'" }
        val d = Files.join(root, "custom", md.name)
        Files.delete(d)
        Files.writeText(Files.join(d, "SKILL.md"), mdText)
        Files.writeText(Files.join(d, ".source"), base)
        // scripts the instructions name, and the usual entry point
        val names = (Regex("""[\w.-]+\.(html|js)""").findAll(md.body).map { it.value } + "index.html").toSet()
        names.forEach { n -> fetch("$base/scripts/$n")?.let { Files.writeText(Files.join(d, "scripts", n), it) } }
        val skill = Skill(md.name, md.description, md.body, listFiles(d), builtIn = false, url = base)
        _skills.value = _skills.value.filterNot { it.name == skill.name } + skill
        state = state.copy(custom = (state.custom - skill.name) + skill.name)
        save()
        skill
    }

    /**
     * Adds a skill from its files (a SKILL.md picked alone, a folder or a zip's entries): the
     * folder holding SKILL.md is the skill, whatever folders are above it. [source] says where it
     * came from (a file name, a folder), shown in Settings › Skills.
     */
    fun addFromFiles(files: Map<String, ByteArray>, source: String): Result<Skill> = runCatching {
        val md = files.keys.filter { it == "SKILL.md" || it.endsWith("/SKILL.md") }.minByOrNull { it.count { c -> c == '/' } }
            ?: error("there is no SKILL.md in it")
        val prefix = md.removeSuffix("SKILL.md")
        val mdText = files.getValue(md).decodeToString().removePrefix("\uFEFF")
        val parsed = parseSkillMd(mdText) ?: error("its SKILL.md has no front matter with a name and a description")
        require(parsed.name.matches(NAME)) { "\u201C${parsed.name}\u201D is not a valid skill name (letters, digits, . _ and -)" }
        require(_skills.value.none { it.builtIn && it.name == parsed.name }) { "a built-in skill is called \u201C${parsed.name}\u201D" }
        val own = files.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }
            .filterKeys { safePath(it) }
        val d = Files.join(root, "custom", parsed.name)
        Files.delete(d)
        own.forEach { (path, bytes) -> Files.writeBytes(Files.join(d, path), bytes) }
        Files.writeText(Files.join(d, ".source"), source)
        val skill = Skill(parsed.name, parsed.description, parsed.body, listFiles(d), builtIn = false, url = source)
        _skills.value = _skills.value.filterNot { it.name == skill.name } + skill
        state = state.copy(custom = (state.custom - skill.name) + skill.name, disabled = state.disabled - skill.name)
        _disabled.value = state.disabled
        save()
        skill
    }

    /** A path inside the skill: relative, without `..`, not hidden. */
    private fun safePath(p: String): Boolean =
        p.isNotEmpty() && !p.startsWith("/") && !p.contains('\\') && p.split('/').none { it.isEmpty() || it == ".." || it.startsWith(".") }

    fun remove(name: String) {
        val s = find(name) ?: return
        if (s.builtIn) return
        Files.delete(dir(s))
        _skills.value = _skills.value.filterNot { it.name == s.name }
        state = state.copy(custom = state.custom - s.name, disabled = state.disabled - s.name)
        _disabled.value = state.disabled
        save()
    }

    fun readFile(skill: Skill, path: String): String? = Files.readText(Files.join(dir(skill), path))

    private suspend fun fetch(url: String): String? = runCatching {
        val r = http.get(url)
        if (r.status.isSuccess()) r.bodyAsText() else null
    }.getOrNull()

    private fun listFiles(d: String): List<String> = buildList {
        fun walk(rel: String) {
            val here = if (rel.isEmpty()) d else Files.join(d, rel)
            Files.list(here).sorted().forEach { full ->
                // Windows lists "C:\…\name"
                val name = full.substringAfterLast('/').substringAfterLast('\\')
                val r = if (rel.isEmpty()) name else "$rel/$name"
                if (Files.isDirectory(full)) walk(r) else if (!name.startsWith(".")) add(r)
            }
        }
        walk("")
    }

    private fun save() {
        runCatching { Files.writeText(stateFile, json.encodeToString(SkillState.serializer(), state)) }
    }

    private companion object {
        val NAME = Regex("[A-Za-z0-9._-]{1,64}")
    }
}
