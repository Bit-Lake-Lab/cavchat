package com.bitlakelab.iagallery.feature.promptlab

/** One choice a template asks for (a tone, a style, a language). */
data class TemplateOption(val label: String, val values: List<String>, val default: String = values.first())

/**
 * A single-turn use case, as in Gallery's Prompt Lab: the user's text goes into a prompt
 * built from the template and its options.
 */
data class PromptTemplate(
    val id: String,
    val label: String,
    val inputHint: String,
    val option: TemplateOption? = null,
    val examples: List<String>,
    private val build: (input: String, choice: String) -> String,
) {
    fun prompt(input: String, choice: String? = null): String =
        build(input.trim(), choice ?: option?.default.orEmpty())
}

object PromptTemplates {
    val freeForm = PromptTemplate(
        id = "free_form", label = "Free form", inputHint = "Enter a prompt",
        examples = listOf(
            "Suggest three topics for a podcast about friendships in your twenties.",
            "List three pros and three cons to weigh before buying a smart watch.",
            "Write a short, optimistic quote about the future of technology.",
            "Give three names for a mobile app that identifies plants.",
            "Explain the difference between AI and machine learning in two sentences.",
            "Write a haiku about a cat sleeping in the sun.",
        ),
        build = { input, _ -> input },
    )

    val rewriteTone = PromptTemplate(
        id = "rewrite_tone", label = "Rewrite tone", inputHint = "Text to rewrite",
        option = TemplateOption("Tone", listOf("Formal", "Casual", "Friendly", "Polite", "Enthusiastic", "Concise")),
        examples = listOf(
            "Hey team, just a reminder about the meeting tomorrow at 10. Be there!",
            "Our new software update brings several bug fixes and performance improvements.",
            "Because the weather was bad, we decided to put off the event.",
        ),
        build = { input, tone -> "Rewrite the following text in a ${tone.lowercase()} tone:\n\n$input" },
    )

    val summarize = PromptTemplate(
        id = "summarize", label = "Summarize text", inputHint = "Text to summarize",
        option = TemplateOption(
            "Style",
            listOf("Key bullet points (3-5)", "Short paragraph (1-2 sentences)", "Concise summary (about 50 words)", "Headline", "One-sentence summary"),
        ),
        examples = listOf(
            "The Amazon rainforest covers much of the Amazon basin of South America. It spans nine nations, and " +
                "the majority of the forest lies within Brazil. It holds the largest and most biodiverse tract of " +
                "tropical rainforest in the world, with an estimated 390 billion individual trees in about 16,000 species.",
            "Photosynthesis is the process plants, algae and some bacteria use to turn light energy into chemical " +
                "energy. They take in carbon dioxide and water and, using sunlight, make glucose and release oxygen. " +
                "Nearly all life on Earth depends on it, directly or indirectly, for food and for the oxygen in the air.",
        ),
        build = { input, style -> "Summarize the following text as ${style.lowercase()}:\n\n$input" },
    )

    val codeSnippet = PromptTemplate(
        id = "code_snippet", label = "Code snippet", inputHint = "What the code should do",
        option = TemplateOption("Language", listOf("Kotlin", "Python", "JavaScript", "Swift", "Java", "C++", "Go", "Rust")),
        examples = listOf(
            "Print the numbers from 1 to 5 with a for loop.",
            "Write a function that returns the square of an integer.",
            "Reverse a string.",
            "Check whether a number is prime.",
        ),
        build = { input, language -> "Write a $language code snippet to ${input.replaceFirstChar { it.lowercase() }}" },
    )

    val all = listOf(freeForm, rewriteTone, summarize, codeSnippet)

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: freeForm
}
