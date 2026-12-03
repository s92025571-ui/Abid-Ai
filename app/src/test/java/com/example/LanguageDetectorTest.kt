package com.example

import com.example.ai.LanguageDetector
import com.example.model.AssistantLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageDetectorTest {

    @Test
    fun detectsEnglish() {
        val result = LanguageDetector.detectLanguage("What is the weather like today?")
        assertEquals(AssistantLanguage.ENGLISH, result)
    }

    @Test
    fun detectsUrduScript() {
        val result = LanguageDetector.detectLanguage("آپ کا کیا حال ہے؟")
        assertEquals(AssistantLanguage.URDU, result)
    }

    @Test
    fun detectsRomanUrdu() {
        val result = LanguageDetector.detectLanguage("Aap kaise hain aur aaj kya plan hai?")
        assertEquals(AssistantLanguage.ROMAN_URDU, result)
    }

    @Test
    fun detectsPunjabiGurmukhi() {
        val result = LanguageDetector.detectLanguage("ਤੁਸੀਂ ਕਿਵੇਂ ਹੋ ਜੀ?")
        assertEquals(AssistantLanguage.PUNJABI, result)
    }

    @Test
    fun detectsPunjabiRoman() {
        val result = LanguageDetector.detectLanguage("Tussi kive ho paaji?")
        assertEquals(AssistantLanguage.PUNJABI, result)
    }

    @Test
    fun cleansMarkdownForSpeech() {
        val cleaned = LanguageDetector.cleanTextForSpeech("**Hello** `world` [link](https://example.com)")
        assertEquals("Hello world link", cleaned)
    }
}
