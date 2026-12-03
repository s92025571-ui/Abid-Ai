package com.example.model

enum class AssistantLanguage(
    val displayName: String,
    val nativeLabel: String,
    val code: String,
    val bcp47Locale: String
) {
    AUTO_DETECT(
        displayName = "Auto Detect",
        nativeLabel = "Auto",
        code = "auto",
        bcp47Locale = "en-US"
    ),
    ENGLISH(
        displayName = "English",
        nativeLabel = "English",
        code = "en",
        bcp47Locale = "en-US"
    ),
    URDU(
        displayName = "Urdu",
        nativeLabel = "اردو",
        code = "ur",
        bcp47Locale = "ur-PK"
    ),
    ROMAN_URDU(
        displayName = "Roman Urdu",
        nativeLabel = "Roman Urdu",
        code = "ur-Latn",
        bcp47Locale = "ur-PK"
    ),
    PUNJABI(
        displayName = "Punjabi",
        nativeLabel = "پنجابی",
        code = "pa",
        bcp47Locale = "pa-IN"
    );

    companion object {
        fun fromCode(code: String?): AssistantLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: AUTO_DETECT
    }
}

enum class GeminiModelOption(
    val modelId: String,
    val displayName: String,
    val description: String
) {
    HYDROGEN(
        modelId = "gemini-4-hydrogen",
        displayName = "Gemini 4 Hydrogen",
        description = "Flagship fast & intelligent default"
    ),
    FLASH_LITE(
        modelId = "gemini-3.5-flash-lite",
        displayName = "Gemini 3.5 Flash-Lite",
        description = "Ultra-low latency interactive speed"
    ),
    FLASH(
        modelId = "gemini-3.8-flash",
        displayName = "Gemini 3.8 Flash",
        description = "Balanced reasoning and speed"
    ),
    ARGON(
        modelId = "gemini-4-argon",
        displayName = "Gemini 4 Argon",
        description = "Deep reasoning (requires Blaze plan)"
    );

    companion object {
        fun fromId(modelId: String?): GeminiModelOption =
            entries.firstOrNull { it.modelId == modelId } ?: HYDROGEN
    }
}

enum class AppThemeMode(val label: String) {
    DARK("Dark Navy"),
    LIGHT("Daylight"),
    SYSTEM("System Default");

    companion object {
        fun fromName(name: String?): AppThemeMode =
            entries.firstOrNull { it.name == name } ?: DARK
    }
}

data class UserSettings(
    val selectedModelId: String = GeminiModelOption.HYDROGEN.modelId,
    val voiceResponsesEnabled: Boolean = true,
    val speechSpeed: Float = 1.0f,
    val languagePreference: AssistantLanguage = AssistantLanguage.AUTO_DETECT,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val isMuted: Boolean = false
)
