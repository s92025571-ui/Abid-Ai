package com.example.ai

import com.example.model.AssistantLanguage

object LanguageDetector {

    private val URDU_SCRIPT_REGEX = Regex("[\\u0600-\\u06FF\\u0750-\\u077F\\uFB50-\\uFDFF\\uFE70-\\uFEFF]")
    private val GURMUKHI_SCRIPT_REGEX = Regex("[\\u0A00-\\u0A7F]")

    private val SHAHMUKHI_PUNJABI_MARKERS = setOf(
        "تسی", "تساں", "سانوں", "مینوں", "تینوں", "کیہ", "کدوں", "کتھے",
        "پنجابی", "وچ", "نال", "اوہ", "ایہہ", "کیوں", "ساڈا", "تہاڈا", "چنگا"
    )

    private val ROMAN_PUNJABI_MARKERS = setOf(
        "tussi", "tusi", "tuhanu", "menu", "mainu", "tenu", "tainu", "sanu",
        "sada", "tuhada", "changa", "changi", "kive", "kiven", "kinne",
        "kitthe", "kithe", "paaji", "paji", "sat sri akal", "pind", "gal",
        "gall", "karo ji", "haanji", "hanji", "punjabi", "wadhiya", "vadiya"
    )

    private val ROMAN_URDU_MARKERS = setOf(
        "kya", "kiya", "kaise", "kaisa", "kaisi", "hai", "hain", "hoon", "hun",
        "mein", "mujhe", "mera", "meri", "mere", "hum", "tum", "aap", "karo",
        "karna", "karein", "batao", "batayein", "shukriya", "meherbani", "salam",
        "assalam", "walaikum", "acha", "achha", "theek", "thik", "nahi", "nahin",
        "haan", "kyun", "kyu", "kahan", "kidhar", "kaun", "kitna", "kitni",
        "bohot", "bahut", "yaar", "bhai", "samajh", "chahiye", "sakta", "sakti",
        "sakte", "raha", "rahi", "rahe", "lekin", "magar", "agar", "jab", "tab",
        "abhi", "kal", "aaj", "bhaijaan", "zindagi", "dost", "khuda", "allah"
    )

    fun detectLanguage(
        text: String,
        preferredLanguage: AssistantLanguage = AssistantLanguage.AUTO_DETECT
    ): AssistantLanguage {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return if (preferredLanguage == AssistantLanguage.AUTO_DETECT) {
                AssistantLanguage.ENGLISH
            } else {
                preferredLanguage
            }
        }

        if (GURMUKHI_SCRIPT_REGEX.containsMatchIn(trimmed)) {
            return AssistantLanguage.PUNJABI
        }

        if (URDU_SCRIPT_REGEX.containsMatchIn(trimmed)) {
            val isShahmukhiPunjabi = SHAHMUKHI_PUNJABI_MARKERS.any { trimmed.contains(it) }
            return if (isShahmukhiPunjabi || preferredLanguage == AssistantLanguage.PUNJABI) {
                AssistantLanguage.PUNJABI
            } else {
                AssistantLanguage.URDU
            }
        }

        val tokens = trimmed.lowercase()
            .replace(Regex("[^a-z\\s']"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .toSet()

        val lowered = trimmed.lowercase()
        val punjabiHits = ROMAN_PUNJABI_MARKERS.count { marker ->
            if (' ' in marker) lowered.contains(marker) else marker in tokens
        }
        val romanUrduHits = ROMAN_URDU_MARKERS.count { marker ->
            if (' ' in marker) lowered.contains(marker) else marker in tokens
        }

        if (punjabiHits > 0 && punjabiHits >= romanUrduHits) {
            return AssistantLanguage.PUNJABI
        }
        if (romanUrduHits >= 1) {
            return AssistantLanguage.ROMAN_URDU
        }

        return if (preferredLanguage == AssistantLanguage.AUTO_DETECT) {
            AssistantLanguage.ENGLISH
        } else {
            preferredLanguage
        }
    }

    fun cleanTextForSpeech(text: String): String {
        return text
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("\\*\\*|__|`|#|>"), "")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
