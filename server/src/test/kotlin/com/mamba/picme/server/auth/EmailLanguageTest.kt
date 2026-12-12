package com.mamba.picme.server.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailLanguageTest {

    @Test
    fun `resolve maps locale variants and falls back to bilingual ZH_EN`() {
        val cases = listOf(
            null to EmailLanguage.ZH_EN,
            "" to EmailLanguage.ZH_EN,
            "   " to EmailLanguage.ZH_EN,
            "ja" to EmailLanguage.ZH_EN,
            "de-DE" to EmailLanguage.ZH_EN,
            "not-a-locale" to EmailLanguage.ZH_EN,
            "zh" to EmailLanguage.ZH_CN,
            "zh-CN" to EmailLanguage.ZH_CN,
            "zh-Hans" to EmailLanguage.ZH_CN,
            "zh-Hans-CN" to EmailLanguage.ZH_CN,
            "ZH_cn" to EmailLanguage.ZH_CN,
            "zh_CN" to EmailLanguage.ZH_CN,
            "zh-TW" to EmailLanguage.ZH_TW,
            "zh-HK" to EmailLanguage.ZH_TW,
            "zh-MO" to EmailLanguage.ZH_TW,
            "zh-Hant" to EmailLanguage.ZH_TW,
            "zh-Hant-TW" to EmailLanguage.ZH_TW,
            "en" to EmailLanguage.EN,
            "en-US" to EmailLanguage.EN,
            "en_GB" to EmailLanguage.EN,
            "es" to EmailLanguage.ES,
            "es-MX" to EmailLanguage.ES,
            "es-419" to EmailLanguage.ES,
            "fr" to EmailLanguage.FR,
            "fr-CA" to EmailLanguage.FR,
        )
        cases.forEach { (input, expected) ->
            assertEquals("input=$input", expected, EmailLanguage.resolve(input))
        }
    }

    @Test
    fun `subject and html are localized and embed verification code for every language`() {
        assertEquals("PoLang verification code", EmailLanguage.EN.subject)
        assertEquals("PoLang 验证码", EmailLanguage.ZH_CN.subject)
        assertEquals("PoLang 驗證碼", EmailLanguage.ZH_TW.subject)
        assertEquals("Código de verificación de PoLang", EmailLanguage.ES.subject)
        assertEquals("Code de vérification PoLang", EmailLanguage.FR.subject)
        assertTrue(EmailLanguage.ZH_EN.subject.contains("验证码") && EmailLanguage.ZH_EN.subject.contains("Verification Code"))

        EmailLanguage.entries.forEach { lang ->
            assertTrue("html of $lang should contain code", lang.html("123456").contains("123456"))
        }
        assertTrue(EmailLanguage.EN.html("000000").contains("verification code"))
        assertTrue(EmailLanguage.ZH_CN.html("000000").contains("验证码"))
        assertTrue(EmailLanguage.ZH_TW.html("000000").contains("驗證碼"))
        assertTrue(EmailLanguage.ES.html("000000").contains("código de verificación"))
        assertTrue(EmailLanguage.FR.html("000000").contains("code de vérification"))
        val bilingual = EmailLanguage.ZH_EN.html("000000")
        assertTrue(bilingual.contains("你的 PoLang 验证码是：") && bilingual.contains("Your PoLang verification code is:"))
    }
}
