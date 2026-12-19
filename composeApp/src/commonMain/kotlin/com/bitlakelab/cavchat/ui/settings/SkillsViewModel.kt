package com.bitlakelab.cavchat.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.cavchat.feature.agent.AgentToolbox
import com.bitlakelab.cavchat.feature.agent.Skill
import com.bitlakelab.cavchat.feature.agent.SkillArchive
import com.bitlakelab.cavchat.feature.agent.SkillRepository
import com.bitlakelab.cavchat.platform.PickedFile
import com.bitlakelab.cavchat.platform.PickedFolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Settings › Skills: turn skills on and off, add them (a SKILL.md, a folder, a zip, a link), remove added ones. */
class SkillsViewModel(
    private val repo: SkillRepository,
    private val toolbox: AgentToolbox,
) : ViewModel() {
    val skills: StateFlow<List<Skill>> = repo.skills
    val disabled: StateFlow<Set<String>> = repo.disabled

    /** What adding a skill gave: [Message.text] says it, [Message.error] when it failed. */
    data class Message(val text: String, val error: Boolean)

    private val _message = MutableStateFlow<Message?>(null)
    val message: StateFlow<Message?> = _message.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        viewModelScope.launch { runCatching { repo.load() } }
    }

    fun runsHere(skill: Skill) = toolbox.runsHere(skill)

    fun setEnabled(skill: Skill, on: Boolean) = repo.setEnabled(skill.name, on)

    fun remove(skill: Skill) {
        repo.remove(skill.name)
        _message.value = Message("Removed \u201C${skill.name}\u201D.", error = false)
    }

    fun dismissMessage() { _message.value = null }

    /** A SKILL.md picked alone: an instructions-only skill. */
    fun addFile(file: PickedFile) = finish(repo.addFromFiles(mapOf("SKILL.md" to file.bytes), file.name), file.name)

    fun addZip(file: PickedFile) {
        val files = try {
            SkillArchive.unzip(file.bytes)
        } catch (e: SkillArchive.Invalid) {
            _message.value = Message("\u201C${file.name}\u201D could not be added: ${e.message}.", error = true)
            return
        }
        finish(repo.addFromFiles(files, file.name), file.name)
    }

    fun addFolder(folder: PickedFolder) = finish(repo.addFromFiles(folder.files, folder.name), folder.name)

    fun addUrl(url: String) {
        if (url.isBlank()) return
        _busy.value = true
        viewModelScope.launch {
            try { finish(repo.addFromUrl(url), url.trim()) } finally { _busy.value = false }
        }
    }

    private fun finish(r: Result<Skill>, from: String) {
        _message.value = r.fold(
            onSuccess = { Message("Added \u201C${it.name}\u201D.", error = false) },
            onFailure = { Message("\u201C$from\u201D could not be added: ${it.message ?: "not a skill"}.", error = true) },
        )
    }
}
