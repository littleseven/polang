package com.mamba.picme.server.cos

import com.mamba.picme.server.config.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CosServicePublicUrlTest {

    private fun config(apkDebugPublicBase: String = "") = AppConfig(
        host = "127.0.0.1", port = 8080, dbPath = "test.db",
        freeLlmQuota = 0, guestLlmQuota = 0,
        cloudflareAigUrl = "", cloudflareAigToken = "",
        tokenhubUrl = "", tokenhubApiToken = "",
        forceProvider = "", maxTokensCap = 0, rateLimitPerMin = 0,
        resendApiKey = "", emailFrom = "",
        cosSecretId = "", cosSecretKey = "", cosRegion = "", cosBucket = "",
        cosPresignTtlMin = 60, adminToken = "", llmPrices = emptyMap(),
        githubToken = "", githubIssueRepo = "",
        apkDebugPublicBase = apkDebugPublicBase,
        deepseekSearchApiKey = "", deepseekSearchBaseUrl = "",
    )

    @Test
    fun `apkPublicUrl and getApkInfo route debug to mirror base while keeping release on cos`() {
        val mirror = CosService(config(apkDebugPublicBase = "http://82.157.166.5:8100/dl-token"))
        assertEquals("http://82.157.166.5:8100/dl-token/apk/polang-debug.apk", mirror.apkPublicUrl(CosService.CHANNEL_DEBUG))
        assertEquals("https://cos.polang.net/apk/polang-release.apk", mirror.apkPublicUrl(CosService.CHANNEL_RELEASE))

        val info = mirror.getApkInfo(CosService.CHANNEL_DEBUG)
        assertFalse(info.exists)
        assertEquals("http://82.157.166.5:8100/dl-token/apk/polang-debug.apk", info.publicUrl)

        val trailingSlash = CosService(config(apkDebugPublicBase = "http://82.157.166.5:8100/dl-token/"))
        assertEquals("http://82.157.166.5:8100/dl-token/apk/polang-debug.apk", trailingSlash.apkPublicUrl(CosService.CHANNEL_DEBUG))

        val blank = CosService(config(apkDebugPublicBase = ""))
        assertEquals("https://cos.polang.net/apk/polang-debug.apk", blank.apkPublicUrl(CosService.CHANNEL_DEBUG))
    }
}
