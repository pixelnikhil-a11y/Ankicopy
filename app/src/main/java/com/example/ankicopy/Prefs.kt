package com.example.ankicopy

import android.content.Context
import android.content.SharedPreferences

enum class AiTarget(
    val label: String,
    val packageName: String,
    // Substrings matched (case-insensitive) against a node's viewIdResourceName,
    // text, or contentDescription to find the message input box.
    val inputHints: List<String>,
    // Same, but to find the send button.
    val sendHints: List<String>
) {
    CHATGPT(
        "ChatGPT",
        "com.openai.chatgpt",
        listOf("prompt_textarea", "message", "compose", "input"),
        listOf("send", "send message")
    ),
    CLAUDE(
        "Claude",
        "com.anthropic.claude",
        listOf("compose", "message", "input", "prompt"),
        listOf("send", "send message")
    ),
    GEMINI(
        "Gemini",
        "com.google.android.apps.bard",
        listOf("input", "compose", "message", "prompt"),
        listOf("send", "send message")
    );

    companion object {
        fun next(current: AiTarget): AiTarget {
            val values = values()
            return values[(current.ordinal + 1) % values.size]
        }
    }
}

object Prefs {
    private const val FILE = "ankicopy_prefs"
    private const val KEY_TARGET = "ai_target"
    private const val KEY_PROMPT_SUFFIX = "prompt_suffix"

    private fun sp(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun getTarget(context: Context): AiTarget {
        val name = sp(context).getString(KEY_TARGET, AiTarget.CHATGPT.name)
        return try {
            AiTarget.valueOf(name ?: AiTarget.CHATGPT.name)
        } catch (e: Exception) {
            AiTarget.CHATGPT
        }
    }

    fun setTarget(context: Context, target: AiTarget) {
        sp(context).edit().putString(KEY_TARGET, target.name).apply()
    }

    fun getPromptSuffix(context: Context): String {
        return sp(context).getString(KEY_PROMPT_SUFFIX, "") ?: ""
    }

    fun setPromptSuffix(context: Context, suffix: String) {
        sp(context).edit().putString(KEY_PROMPT_SUFFIX, suffix).apply()
    }
}
