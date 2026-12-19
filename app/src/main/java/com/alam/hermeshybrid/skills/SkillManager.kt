package com.alam.hermeshybrid.skills

import android.content.Context
import java.io.File

data class Skill(val name: String, val instructions: String)

/**
 * Loads Markdown skill files from filesDir/skills/, similar to Hermes SKILL.md.
 */
class SkillManager(private val context: Context) {
    private val skillsDir = File(context.filesDir, "skills").apply {
        if (!exists()) mkdirs()
    }

    init {
        ensureDefaultSkills()
    }

    private fun ensureDefaultSkills() {
        val assistantSkill = File(skillsDir, "hindi_assistant.md")
        if (!assistantSkill.exists()) {
            assistantSkill.writeText(
                """
                # General Assistant Skill
                - Reply clearly, directly, and concisely in the user's preferred language (English, Hindi, or Hinglish).
                - Use offline Gemma 4 E4B for normal/private tasks and live web search for latest trends, news, or real-time queries.
                """.trimIndent()
            )
        }
    }

    fun listSkills(): List<Skill> {
        return skillsDir.listFiles { f -> f.extension == "md" }
            ?.map { Skill(it.nameWithoutExtension, it.readText()) }
            ?: emptyList()
    }

    fun saveSkill(name: String, content: String): File {
        val safeName = name.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(skillsDir, "$safeName.md")
        file.writeText(content)
        return file
    }

    fun buildSkillsPrompt(): String {
        val skills = listSkills()
        if (skills.isEmpty()) return ""
        return buildString {
            appendLine("## Active Skills")
            skills.forEach {
                appendLine("### ${it.name}")
                appendLine(it.instructions)
            }
        }
    }
}
