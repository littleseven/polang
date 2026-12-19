package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotImportanceTest {

    private fun shot(
        fileName: String? = null,
        ocrText: String? = null,
        relativePath: String? = "Pictures/Screenshots/",
    ) = OrganizeItem(
        uri = "a", isVideo = false, captureDate = 1_000L, sizeBytes = 1,
        relativePath = relativePath, ocrText = ocrText, pixelArea = null,
        labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null,
        displayName = fileName,
    )

    @Test
    fun `screenshotImportanceOf resolves package tiers, prefixes, OCR fallback, conflicts, and non-screenshot guard`() {
        val cases = listOf(
            "finance pkg" to (
                shot(
                    fileName = "Screenshot_2025-06-12-08-29-24-341_com.icbc.mobile.jpg",
                ) to ScreenshotImportance.ProtectedFinance("com.icbc.mobile")
            ),
            "health pkg" to (
                shot(
                    fileName = "Screenshot_2025-06-12-08-29-24-341_com.haodf.android.jpg",
                ) to ScreenshotImportance.ProtectedHealth("com.haodf.android")
            ),
            "gov pkg" to (
                shot(
                    fileName = "Screenshot_2025-06-12-08-29-24-341_com.tmri.app.main.jpg",
                ) to ScreenshotImportance.ProtectedGov("com.tmri.app.main")
            ),
            "low-value pkg" to (
                shot(
                    fileName = "Screenshot_2025-06-12-08-29-24-341_com.sankuai.meituan.jpg",
                ) to ScreenshotImportance.LowValue("com.sankuai.meituan")
            ),
            "miui edit variant" to (
                shot(
                    fileName = "Screenshot_2025-06-12-08-46-04-915-edit_com.eg.android.AlipayGphone.jpg",
                ) to ScreenshotImportance.ProtectedFinance("com.eg.android.alipaygphone")
            ),
            "mixed case" to (
                shot(
                    fileName = "Screenshot_2025-06-12-08-29-24-341_Com.ICBC.Mobile.JPG",
                ) to ScreenshotImportance.ProtectedFinance("com.icbc.mobile")
            ),
            "prefix unionpay" to (shot(fileName = "Screenshot_1_com.unionpay.activity.jpg") to ScreenshotImportance.ProtectedFinance("com.unionpay.activity")),
            "prefix icbc" to (shot(fileName = "Screenshot_1_com.icbc.ccd.jpg") to ScreenshotImportance.ProtectedFinance("com.icbc.ccd")),
            "ocr finance" to (
                shot(
                    fileName = "Screenshot_2025-06-12-08-29-24-341.jpg",
                    ocrText = "向张三转账 ¥500.00",
                ) to ScreenshotImportance.ProtectedFinance("转账")
            ),
            "ocr health" to (shot(fileName = "Screenshot_20240101_082924.png", ocrText = "门诊挂号单") to ScreenshotImportance.ProtectedHealth("挂号")),
            "ocr gov" to (shot(fileName = null, ocrText = "姓名 身份证号码") to ScreenshotImportance.ProtectedGov("身份证")),
            "ocr low-value" to (shot(fileName = null, ocrText = "外卖订单 满减优惠") to ScreenshotImportance.LowValue("外卖")),
            "unknown pkg + ocr" to (shot(fileName = "Screenshot_1_com.tencent.mm.jpg", ocrText = "银行卡余额") to ScreenshotImportance.ProtectedFinance("银行")),
            "conflict low pkg + protected ocr" to (
                shot(
                    fileName = "Screenshot_1_com.sankuai.meituan.jpg",
                    ocrText = "银行卡扣款通知",
                ) to ScreenshotImportance.ProtectedFinance("银行")
            ),
            "conflict protected pkg + low ocr" to (
                shot(
                    fileName = "Screenshot_1_cn.futu.trader.jpg",
                    ocrText = "外卖满减广告",
                ) to ScreenshotImportance.ProtectedFinance("cn.futu.trader")
            ),
            "neutral empty" to (shot(fileName = null, ocrText = null) to ScreenshotImportance.Neutral),
            "neutral unknown" to (shot(fileName = "Screenshot_1_com.tencent.mm.jpg", ocrText = "hello world") to ScreenshotImportance.Neutral),
            "camera path ignored" to (
                shot(
                    fileName = "Screenshot_2025-06-12-08-29-24-341_cn.futu.trader.jpg",
                    ocrText = "转账 银行",
                    relativePath = "DCIM/Camera/",
                ) to ScreenshotImportance.Neutral
            ),
            "null path ignored" to (shot(ocrText = "转账", relativePath = null) to ScreenshotImportance.Neutral),
        )
        for ((name, pair) in cases) {
            assertEquals(name, pair.second, screenshotImportanceOf(pair.first))
        }
    }

    @Test
    fun `isProtectedTier derives from tier kind`() {
        assertTrue(ScreenshotImportance.ProtectedFinance("x").isProtectedTier)
        assertTrue(ScreenshotImportance.ProtectedHealth("x").isProtectedTier)
        assertTrue(ScreenshotImportance.ProtectedGov("x").isProtectedTier)
        assertFalse(ScreenshotImportance.LowValue("x").isProtectedTier)
        assertFalse(ScreenshotImportance.Neutral.isProtectedTier)
    }
}
