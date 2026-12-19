package com.bitlakelab.cavchat.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bitlakelab.cavchat.feature.agent.Skill

/**
 * The composer's skills button, for a model that calls tools: the skills it can use (it picks one
 * by itself, or the user does here) and a way to manage them.
 */
@Composable
fun SkillsButton(skills: List<Skill>, enabled: Boolean, onPick: (Skill) -> Unit, onManage: () -> Unit) {
    ComposerMenuButton(Icons.Outlined.Extension, "Skills", "skills", enabled) { close ->
        Text(
            if (skills.isEmpty()) "No skills are on." else "The model uses these by itself. Pick one to use it now, or type /.",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthCap(),
        )
        skills.forEach { s ->
            DropdownMenuItem(
                text = { SkillText(s) }, leadingIcon = { Icon(Icons.Outlined.Extension, null) },
                onClick = { close(); onPick(s) }, modifier = Modifier.testTag("skill-menu-${s.name}"),
            )
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("Manage skills") }, leadingIcon = { Icon(Icons.Outlined.Tune, null) },
            onClick = { close(); onManage() }, modifier = Modifier.testTag("skills-manage"),
        )
    }
}

/** The skills matching what follows a typed /: pick one with a click, or Enter for the first. */
@Composable
fun SkillSuggestions(matches: List<Skill>, onPick: (Skill) -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp, shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().testTag("skill-suggestions"),
    ) {
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
            Text(
                "Skills", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            matches.forEachIndexed { i, s ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(s) }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("skill-suggestion-${s.name}"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Extension, null, Modifier.size(20.dp), tint = if (i == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    SkillText(s)
                }
            }
        }
    }
}

/** The skill picked for the message, in the composer; × drops it. */
@Composable
fun PickedSkillChip(skill: Skill, onRemove: () -> Unit) {
    InputChip(
        selected = true, onClick = onRemove,
        label = { Text(skill.name, maxLines = 1) },
        leadingIcon = { Icon(Icons.Outlined.Extension, null, Modifier.size(InputChipDefaults.IconSize)) },
        trailingIcon = { Icon(Icons.Outlined.Close, "Remove the skill", Modifier.size(InputChipDefaults.IconSize)) },
        modifier = Modifier.testTag("picked-skill"),
    )
}

@Composable
private fun SkillText(s: Skill) {
    Column(Modifier.widthCap()) {
        Text("/" + s.name, style = MaterialTheme.typography.bodyMedium)
        if (s.description.isNotBlank()) {
            Text(s.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun Modifier.widthCap() = this.widthIn(max = 360.dp)
