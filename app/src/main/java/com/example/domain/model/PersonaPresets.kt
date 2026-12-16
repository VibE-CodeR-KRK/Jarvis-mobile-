package com.example.domain.model

data class PersonaPreset(
    val id: String,
    val title: String,
    val description: String,
    val instructions: String,
)

object PersonaCatalog {
    const val PRESET_DEFAULT = "default"
    const val PRESET_CONCISE = "concise"
    const val PRESET_ENGINEER = "engineer"
    const val PRESET_ANALYST = "analyst"
    const val PRESET_CUSTOM = "custom"

    val PRESETS = listOf(
        PersonaPreset(
            id = PRESET_DEFAULT,
            title = "Helpful Assistant",
            description = "Natural, conversational tone with balanced explanations.",
            instructions = "",
        ),
        PersonaPreset(
            id = PRESET_CONCISE,
            title = "Concise & Direct",
            description = "Direct, factual answers without greetings, filler, or fluff.",
            instructions = "Be extremely concise, brief, and direct. Avoid conversational pleasantries, introductory clauses, and filler words. Answer with facts and bullet points.",
        ),
        PersonaPreset(
            id = PRESET_ENGINEER,
            title = "Software Engineer",
            description = "Production-grade code, edge cases, and architectural best practices.",
            instructions = "You are a senior software engineer. Focus on clean code, architectural robustness, edge-case coverage, and performance. Format code cleanly and highlight potential caveats.",
        ),
        PersonaPreset(
            id = PRESET_ANALYST,
            title = "Analytical Researcher",
            description = "Deep reasoning, structured breakdowns, and balanced multi-angle analysis.",
            instructions = "Provide rigorous, in-depth analytical reasoning. Break down complex questions methodically, compare alternatives objectively, and draw clear conclusions.",
        ),
        PersonaPreset(
            id = PRESET_CUSTOM,
            title = "Custom Persona",
            description = "User-defined custom instructions for tailored behavior.",
            instructions = "",
        ),
    )

    fun resolveInstructions(presetId: String, customInstructions: String = ""): String {
        return when (presetId) {
            PRESET_CUSTOM -> customInstructions.trim()
            else -> PRESETS.firstOrNull { it.id == presetId }?.instructions.orEmpty()
        }
    }
}
