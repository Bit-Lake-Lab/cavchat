package com.bitlakelab.cavchat.tasks

/**
 * Catalog task ids the app still reads. The chat keeps its conversations under
 * `conversations/<task>/`: new ones under [LLM_CHAT]; those of the former chat-shaped tools
 * (Ask Image, Audio Scribe, Agent Skills…) stay in their folders and open in the chat too.
 */
object TaskId {
    const val LLM_CHAT = "llm_chat"
    /** Speech-to-text models: dictation. */
    const val ASR = "asr"
    /** Text-to-speech models: read aloud. */
    const val TTS = "tts"
}
