package com.bitlakelab.cavchat.feature.agent

/** What the model is told about a skill the user picked for a message. */
object SkillPrompts {
    /** The skill's instructions; with [tools], how to use them through the tools. */
    fun picked(skill: Skill, tools: Boolean): String = buildString {
        append("The user asked to use the skill \u201C").append(skill.name).append("\u201D for this message")
        if (skill.description.isNotBlank()) append(" (").append(skill.description.trim().removeSuffix(".")).append(")")
        append(". Follow its instructions:\n\n").append(skill.instructions.trim())
        if (tools) append("\n\nIts instructions are loaded already: do not call load_skill for it.")
    }
}
