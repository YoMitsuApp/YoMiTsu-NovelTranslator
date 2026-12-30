package io.github.yomitsuapp.translate

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeroConfigTranslatorTest {

	@Test
	fun detectsCommonScriptsAndBannerRequirement() {
		assertEquals("zh-CN", ZeroConfigTranslator.detectLanguageCode("玄鉴仙族"))
		assertEquals("ja", ZeroConfigTranslator.detectLanguageCode("ワンピース"))
		assertEquals("ko", ZeroConfigTranslator.detectLanguageCode("나 혼자만 레벨업"))
		assertEquals("ru", ZeroConfigTranslator.detectLanguageCode("Привет мир"))
		assertNull(ZeroConfigTranslator.detectLanguageCode("Hello World"))

		assertEquals("zh-CN", ZeroConfigTranslator.needsTranslationBanner("zh", "en"))
		assertEquals("ja", ZeroConfigTranslator.needsTranslationBanner("en", "en", "こんにちは"))
		assertNull(ZeroConfigTranslator.needsTranslationBanner("en", "en", "Ordinary English Title"))
	}

	@Test
	fun parsesAllFreeProviderPayloads() {
		val gtxSample = """[[["Hello ","你好",null,null,1],["World","世界",null,null,1]],null,"zh-CN"]"""
		val gtx = ZeroConfigTranslator.parseGoogleGtxJson(gtxSample)
		assertNotNull(gtx)
		assertEquals("Hello World", gtx!!.first)
		assertEquals("zh-CN", gtx.second)

		val c5Sample = """["Hello World"]"""
		assertEquals("Hello World", ZeroConfigTranslator.parseGoogleClients5Json(c5Sample))

		val mmSample = """{"responseStatus":200,"responseData":{"translatedText":"Hello world"}}"""
		assertEquals("Hello world", ZeroConfigTranslator.parseMyMemoryJson(mmSample))
	}

	@Test
	fun chunksLongParagraphsCleanly() {
		val p1 = "A".repeat(800)
		val p2 = "B".repeat(800)
		val p3 = "C".repeat(400)
		val chunks = ZeroConfigTranslator.splitIntoChunks("$p1\n\n$p2\n\n$p3", 1000)
		assertEquals(3, chunks.size)
		assertEquals(p1, chunks[0])
		assertEquals(p2, chunks[1])
		assertEquals(p3, chunks[2])
	}

	@Test
	fun optionalLiveFailoverTranslatesChineseToEnglish() = runTest {
		if (System.getProperty("translate.live") != "true") return@runTest
		val translator = ZeroConfigTranslator()
		val res = translator.translate("玄鉴仙族", sourceLang = "zh-CN", targetLang = "en")
		println("LIVE TRANSLATE [${res.providerUsed}]: ${res.text}")
		assertTrue(res.text.isNotBlank() && res.text != "玄鉴仙族")

		val htmlRes = translator.translateHtml("<h2>第一章</h2><p>你好世界</p>", "zh-CN", "en")
		println("LIVE HTML: $htmlRes")
		assertTrue(htmlRes.contains("<h2>") && htmlRes.contains("<p>"))
	}
}
