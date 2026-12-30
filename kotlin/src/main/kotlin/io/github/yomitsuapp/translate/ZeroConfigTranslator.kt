package io.github.yomitsuapp.translate

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Entities
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Target translation languages supported across YoMiTsu catalogs, details, and readers.
 */
data class TranslateLanguageOption(
	val code: String,
	val displayName: String,
) {
	companion object {
		val ENGLISH = TranslateLanguageOption("en", "English")
		val DEFAULT_OPTIONS: List<TranslateLanguageOption> = listOf(
			ENGLISH,
			TranslateLanguageOption("hi", "Hindi"),
			TranslateLanguageOption("es", "Spanish"),
			TranslateLanguageOption("id", "Indonesian"),
			TranslateLanguageOption("fr", "French"),
			TranslateLanguageOption("de", "German"),
			TranslateLanguageOption("ja", "Japanese"),
			TranslateLanguageOption("ko", "Korean"),
			TranslateLanguageOption("ar", "Arabic"),
			TranslateLanguageOption("ru", "Russian"),
			TranslateLanguageOption("pt", "Portuguese"),
			TranslateLanguageOption("zh-CN", "Chinese"),
		)

		fun fromCode(code: String?): TranslateLanguageOption {
			if (code.isNullOrBlank()) return ENGLISH
			val norm = code.trim().lowercase()
			return DEFAULT_OPTIONS.firstOrNull {
				it.code.lowercase() == norm || it.code.substringBefore('-').lowercase() == norm.substringBefore('-')
			} ?: TranslateLanguageOption(code.trim(), code.trim().uppercase())
		}

		fun displayNameFor(code: String?): String = when (code?.lowercase()?.substringBefore('-')) {
			"zh" -> "Chinese"
			"ja" -> "Japanese"
			"ko" -> "Korean"
			"ru" -> "Russian"
			"ar" -> "Arabic"
			"hi" -> "Hindi"
			"es" -> "Spanish"
			"id" -> "Indonesian"
			"fr" -> "French"
			"de" -> "German"
			"pt" -> "Portuguese"
			"vi" -> "Vietnamese"
			"th" -> "Thai"
			"it" -> "Italian"
			"tr" -> "Turkish"
			"pl" -> "Polish"
			"uk" -> "Ukrainian"
			"en" -> "English"
			else -> code?.uppercase()?.takeIf { it.isNotBlank() } ?: "Auto"
		}
	}
}

/**
 * Result of translating text through [ZeroConfigTranslator].
 */
data class TranslationResult(
	val text: String,
	val detectedSourceLang: String,
	val providerUsed: String,
	val fromCache: Boolean = false,
)

/**
 * Zero-config pure-Kotlin multi-provider translator with automatic failover:
 *  1. Google Translate `translate_a/single?client=gtx` (keyless HTTP GET)
 *  2. Google Translate `clients5.google.com/translate_a/t` (keyless HTTP GET)
 *  3. MyMemory `api.mymemory.translated.net/get` (keyless HTTP GET)
 *  4. Optional configurable Lingva mirrors (`/api/v1/{sl}/{tl}/{text}`)
 *  5. Optional configurable SimplyTranslate mirrors (`/api/translate/`)
 *  6. Optional offline fallback (e.g., Android ML Kit Translate)
 *
 * No API key is required for normal operation.
 */
class ZeroConfigTranslator(
	private val httpClient: OkHttpClient = defaultHttpClient(),
	private val lingvaMirrors: List<String> = emptyList(),
	private val simplyTranslateMirrors: List<String> = emptyList(),
	private val offlineFallback: (suspend (text: String, sourceLang: String, targetLang: String) -> String?)? = null,
) {
	private val memoryCache = ConcurrentHashMap<String, String>()

	suspend fun translate(
		text: String,
		sourceLang: String = "auto",
		targetLang: String = "en",
	): TranslationResult = withContext(Dispatchers.IO) {
		val trimmed = text.trim()
		if (trimmed.isEmpty()) {
			return@withContext TranslationResult(text, normalizeLang(sourceLang), "noop", fromCache = true)
		}
		val resolvedSource = if (sourceLang.equals("auto", ignoreCase = true)) {
			detectLanguageCode(trimmed) ?: "auto"
		} else {
			normalizeLang(sourceLang)
		}
		val resolvedTarget = normalizeLang(targetLang)
		if (resolvedSource != "auto" && sameBaseLang(resolvedSource, resolvedTarget)) {
			return@withContext TranslationResult(text, resolvedSource, "same-lang", fromCache = true)
		}

		val key = "$resolvedSource|$resolvedTarget|$trimmed"
		memoryCache[key]?.let {
			return@withContext TranslationResult(it, resolvedSource, "memory-cache", fromCache = true)
		}

		// Chunk long text (> 1800 chars) on paragraph boundaries so keyless GET endpoints stay reliable.
		if (trimmed.length > MAX_CHUNK_CHARS) {
			val chunks = splitIntoChunks(trimmed, MAX_CHUNK_CHARS)
			val translatedChunks = ArrayList<String>(chunks.size)
			var lastProvider = "google-gtx"
			var lastDetected = resolvedSource
			for (chunk in chunks) {
				val res = translateSingleChunk(chunk, resolvedSource, resolvedTarget)
				translatedChunks += res.text
				lastProvider = res.providerUsed
				if (res.detectedSourceLang != "auto") lastDetected = res.detectedSourceLang
			}
			val joined = translatedChunks.joinToString("\n\n")
			if (joined.isNotBlank() && joined != trimmed) {
				memoryCache[key] = joined
			}
			return@withContext TranslationResult(joined, lastDetected, lastProvider)
		}

		val res = translateSingleChunk(trimmed, resolvedSource, resolvedTarget)
		if (res.text.isNotBlank() && res.text != trimmed) {
			memoryCache[key] = res.text
		}
		res
	}

	/**
	 * Translates a batch of short strings (titles, chapter names, descriptions) in parallel-safe
	 * chunked groups using a unique separator token so catalog grids translate rapidly.
	 */
	suspend fun translateBatch(
		items: List<String>,
		sourceLang: String = "auto",
		targetLang: String = "en",
	): Map<String, String> = withContext(Dispatchers.IO) {
		val unique = items.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
		if (unique.isEmpty()) return@withContext emptyMap()
		val resolvedTarget = normalizeLang(targetLang)
		val out = LinkedHashMap<String, String>(unique.size)
		val pending = ArrayList<String>()

		for (item in unique) {
			val src = if (sourceLang.equals("auto", ignoreCase = true)) detectLanguageCode(item) ?: "auto" else normalizeLang(sourceLang)
			if (src != "auto" && sameBaseLang(src, resolvedTarget)) {
				out[item] = item
				continue
			}
			val key = "$src|$resolvedTarget|$item"
			val cached = memoryCache[key]
			if (cached != null) {
				out[item] = cached
			} else {
				pending += item
			}
		}
		if (pending.isEmpty()) return@withContext out

		val groups = ArrayList<List<String>>()
		var current = ArrayList<String>()
		var currentLen = 0
		for (item in pending) {
			if (current.isNotEmpty() && (currentLen + item.length + BATCH_SEPARATOR.length > MAX_CHUNK_CHARS || current.size >= 18)) {
				groups += current
				current = ArrayList()
				currentLen = 0
			}
			current += item
			currentLen += item.length + BATCH_SEPARATOR.length
		}
		if (current.isNotEmpty()) groups += current

		for (group in groups) {
			if (group.size == 1) {
				val single = group[0]
				val res = translate(single, sourceLang, resolvedTarget)
				out[single] = res.text
				continue
			}
			val joined = group.joinToString("\n$BATCH_SEPARATOR\n")
			val res = translate(joined, sourceLang, resolvedTarget)
			val parts = res.text.split(BATCH_SPLIT_REGEX).map { it.trim() }
			if (parts.size == group.size) {
				for (i in group.indices) {
					val orig = group[i]
					val trans = parts[i].ifEmpty { orig }
					out[orig] = trans
					val src = if (sourceLang.equals("auto", ignoreCase = true)) detectLanguageCode(orig) ?: "auto" else normalizeLang(sourceLang)
					if (trans != orig) {
						memoryCache["$src|$resolvedTarget|$orig"] = trans
					}
				}
			} else {
				for (orig in group) {
					out[orig] = translate(orig, sourceLang, resolvedTarget).text
				}
			}
		}
		out
	}

	/**
	 * Translates HTML chapter bodies while preserving `<p>`, `<h2>`, `<em>`, `<hr/>`, and paragraphs.
	 */
	suspend fun translateHtml(
		html: String,
		sourceLang: String = "auto",
		targetLang: String = "en",
	): String = withContext(Dispatchers.IO) {
		if (html.isBlank()) return@withContext html
		val doc = Jsoup.parseBodyFragment(html)
		val blocks = doc.body().select("h1, h2, h3, h4, p, li, blockquote")
		if (blocks.isEmpty()) {
			val plain = doc.body().text().trim()
			if (plain.isEmpty()) return@withContext html
			val res = translate(plain, sourceLang, targetLang)
			return@withContext res.text
		}
		val texts = blocks.map { it.text().trim() }.filter { it.isNotEmpty() }
		val translatedMap = translateBatch(texts, sourceLang, targetLang)
		for (el in blocks) {
			val orig = el.text().trim()
			val trans = translatedMap[orig]
			if (!trans.isNullOrBlank() && trans != orig) {
				val isBold = el.selectFirst("strong, b") != null && el.childrenSize() == 1
				val isItalic = el.selectFirst("em, i") != null && el.childrenSize() == 1
				val escaped = Entities.escape(trans)
				when {
					isBold -> el.html("<strong>$escaped</strong>")
					isItalic -> el.html("<em>$escaped</em>")
					else -> el.text(trans)
				}
			}
		}
		doc.body().html()
	}

	private suspend fun translateSingleChunk(
		text: String,
		sourceLang: String,
		targetLang: String,
	): TranslationResult {
		// 1. Google Translate gtx
		runCatching { fetchGoogleGtx(text, sourceLang, targetLang) }.getOrNull()?.let { (t, d) ->
			if (t.isNotBlank()) return TranslationResult(t, d, "google-gtx")
		}
		// 2. Google Translate clients5
		runCatching { fetchGoogleClients5(text, sourceLang, targetLang) }.getOrNull()?.let { t ->
			if (t.isNotBlank()) return TranslationResult(t, sourceLang, "google-clients5")
		}
		// 3. MyMemory (requires explicit source language, falls back to zh if CJK detected)
		val mmSource = if (sourceLang == "auto") detectLanguageCode(text) ?: "zh-CN" else sourceLang
		runCatching { fetchMyMemory(text, mmSource, targetLang) }.getOrNull()?.let { t ->
			if (t.isNotBlank()) return TranslationResult(t, mmSource, "mymemory")
		}
		// 4. Optional configurable Lingva mirrors
		for (base in lingvaMirrors) {
			runCatching { fetchLingva(base.trimEnd('/'), text, sourceLang, targetLang) }.getOrNull()?.let { t ->
				if (t.isNotBlank()) return TranslationResult(t, sourceLang, "lingva")
			}
		}
		// 5. Optional configurable SimplyTranslate mirrors
		for (base in simplyTranslateMirrors) {
			runCatching { fetchSimplyTranslate(base.trimEnd('/'), text, sourceLang, targetLang) }.getOrNull()?.let { t ->
				if (t.isNotBlank()) return TranslationResult(t, sourceLang, "simplytranslate")
			}
		}
		// 6. Optional offline fallback (e.g., ML Kit on Android)
		val fb = offlineFallback
		if (fb != null) {
			runCatching { fb.invoke(text, sourceLang, targetLang) }.getOrNull()?.let { t ->
				if (t.isNotBlank()) return TranslationResult(t, sourceLang, "offline-fallback")
			}
		}
		return TranslationResult(text, sourceLang, "fallback-original")
	}

	private fun fetchGoogleGtx(text: String, sourceLang: String, targetLang: String): Pair<String, String>? {
		val sl = if (sourceLang == "auto") "auto" else sourceLang
		val enc = URLEncoder.encode(text, "UTF-8")
		val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$targetLang&dt=t&q=$enc"
		val req = Request.Builder()
			.url(url)
			.header("User-Agent", USER_AGENT)
			.get()
			.build()
		httpClient.newCall(req).execute().use { resp ->
			if (!resp.isSuccessful) return null
			val body = resp.body.string()
			return parseGoogleGtxJson(body, sourceLang)
		}
	}

	private fun fetchGoogleClients5(text: String, sourceLang: String, targetLang: String): String? {
		val sl = if (sourceLang == "auto") "auto" else sourceLang
		val enc = URLEncoder.encode(text, "UTF-8")
		val url = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=$sl&tl=$targetLang&q=$enc"
		val req = Request.Builder()
			.url(url)
			.header("User-Agent", USER_AGENT)
			.get()
			.build()
		httpClient.newCall(req).execute().use { resp ->
			if (!resp.isSuccessful) return null
			return parseGoogleClients5Json(resp.body.string())
		}
	}

	private fun fetchMyMemory(text: String, sourceLang: String, targetLang: String): String? {
		val sl = sourceLang.substringBefore('-')
		val tl = targetLang.substringBefore('-')
		if (sameBaseLang(sl, tl)) return text
		val enc = URLEncoder.encode(text.take(480), "UTF-8")
		val url = "https://api.mymemory.translated.net/get?q=$enc&langpair=$sl|$tl"
		val req = Request.Builder()
			.url(url)
			.header("User-Agent", USER_AGENT)
			.get()
			.build()
		httpClient.newCall(req).execute().use { resp ->
			if (!resp.isSuccessful) return null
			return parseMyMemoryJson(resp.body.string())
		}
	}

	private fun fetchLingva(baseUrl: String, text: String, sourceLang: String, targetLang: String): String? {
		val sl = if (sourceLang == "auto") "auto" else sourceLang.substringBefore('-')
		val tl = targetLang.substringBefore('-')
		val enc = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
		val url = "$baseUrl/api/v1/$sl/$tl/$enc"
		val req = Request.Builder()
			.url(url)
			.header("User-Agent", USER_AGENT)
			.get()
			.build()
		httpClient.newCall(req).execute().use { resp ->
			if (!resp.isSuccessful) return null
			val obj = JSONObject(resp.body.string())
			return obj.optString("translation").trim().takeIf { it.isNotEmpty() }
		}
	}

	private fun fetchSimplyTranslate(baseUrl: String, text: String, sourceLang: String, targetLang: String): String? {
		val sl = if (sourceLang == "auto") "auto" else sourceLang.substringBefore('-')
		val tl = targetLang.substringBefore('-')
		val enc = URLEncoder.encode(text, "UTF-8")
		val url = "$baseUrl/api/translate/?engine=google&from=$sl&to=$tl&text=$enc"
		val req = Request.Builder()
			.url(url)
			.header("User-Agent", USER_AGENT)
			.get()
			.build()
		httpClient.newCall(req).execute().use { resp ->
			if (!resp.isSuccessful) return null
			val obj = JSONObject(resp.body.string())
			return obj.optString("translated-text").ifBlank { obj.optString("translated_text") }
				.trim().takeIf { it.isNotEmpty() }
		}
	}

	fun clearCache() {
		memoryCache.clear()
	}

	companion object {
		private const val USER_AGENT =
			"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
		private const val MAX_CHUNK_CHARS = 1500
		private const val BATCH_SEPARATOR = "[[[YM_SEP]]]"
		private val BATCH_SPLIT_REGEX = Regex("""\s*\[\[\[\s*YM[_\s-]?SEP\s*]]]\s*""", RegexOption.IGNORE_CASE)

		private val HIRAGANA_KATAKANA = Regex("""[\u3040-\u30ff]""")
		private val HANGUL = Regex("""[\uac00-\ud7af\u1100-\u11ff]""")
		private val CJK = Regex("""[\u4e00-\u9fff]""")
		private val CYRILLIC = Regex("""[\u0400-\u04ff]""")
		private val ARABIC = Regex("""[\u0600-\u06ff]""")
		private val DEVANAGARI = Regex("""[\u0900-\u097f]""")
		private val THAI = Regex("""[\u0e00-\u0e7f]""")

		fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
			.connectTimeout(10, TimeUnit.SECONDS)
			.readTimeout(15, TimeUnit.SECONDS)
			.writeTimeout(10, TimeUnit.SECONDS)
			.build()

		fun normalizeLang(raw: String?): String {
			if (raw.isNullOrBlank()) return "en"
			val cleaned = raw.trim().replace('_', '-')
			return when (cleaned.lowercase()) {
				"zh", "zh-hans", "zh-cn" -> "zh-CN"
				"zh-hant", "zh-tw" -> "zh-TW"
				"auto" -> "auto"
				else -> cleaned.substringBefore('-').lowercase()
			}
		}

		fun sameBaseLang(a: String?, b: String?): Boolean {
			if (a.isNullOrBlank() || b.isNullOrBlank()) return false
			return a.trim().lowercase().substringBefore('-') == b.trim().lowercase().substringBefore('-')
		}

		/**
		 * Lightweight script-based language detector for instant, zero-latency banner triggering.
		 */
		fun detectLanguageCode(text: String?): String? {
			if (text.isNullOrBlank()) return null
			return when {
				HIRAGANA_KATAKANA.containsMatchIn(text) -> "ja"
				HANGUL.containsMatchIn(text) -> "ko"
				CJK.containsMatchIn(text) -> "zh-CN"
				CYRILLIC.containsMatchIn(text) -> "ru"
				ARABIC.containsMatchIn(text) -> "ar"
				DEVANAGARI.containsMatchIn(text) -> "hi"
				THAI.containsMatchIn(text) -> "th"
				else -> null
			}
		}

		fun needsTranslationBanner(
			sourceLocale: String?,
			targetLanguageCode: String,
			sampleText: String? = null,
		): String? {
			val target = normalizeLang(targetLanguageCode)
			val detected = detectLanguageCode(sampleText)
				?: sourceLocale?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", true) }?.let(::normalizeLang)
				?: return null
			if (detected == "auto" || sameBaseLang(detected, target)) return null
			return detected
		}

		internal fun parseGoogleGtxJson(raw: String, fallbackSource: String = "auto"): Pair<String, String>? {
			val root = runCatching { JSONArray(raw) }.getOrNull() ?: return null
			val segments = root.optJSONArray(0) ?: return null
			val sb = StringBuilder()
			for (i in 0 until segments.length()) {
				val seg = segments.optJSONArray(i) ?: continue
				val piece = seg.optString(0)
				if (piece.isNotEmpty()) sb.append(piece)
			}
			val detected = root.optString(2).ifBlank { fallbackSource }
			val text = sb.toString().trim()
			return if (text.isNotEmpty()) text to detected else null
		}

		internal fun parseGoogleClients5Json(raw: String): String? {
			val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return null
			val out = StringBuilder()
			for (i in 0 until arr.length()) {
				val item = arr.opt(i)
				when (item) {
					is String -> out.append(item)
					is JSONArray -> out.append(item.optString(0))
				}
			}
			return out.toString().trim().takeIf { it.isNotEmpty() }
		}

		internal fun parseMyMemoryJson(raw: String): String? {
			val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
			if (obj.optInt("responseStatus", 200) != 200) return null
			return obj.optJSONObject("responseData")?.optString("translatedText")
				?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("MYMEMORY WARNING", ignoreCase = true) }
		}

		internal fun splitIntoChunks(text: String, maxChars: Int): List<String> {
			val paragraphs = text.split(Regex("""\n{2,}"""))
			val chunks = ArrayList<String>()
			var current = StringBuilder()
			for (p in paragraphs) {
				val part = p.trim()
				if (part.isEmpty()) continue
				if (current.isNotEmpty() && current.length + part.length + 2 > maxChars) {
					chunks += current.toString()
					current = StringBuilder()
				}
				if (part.length > maxChars) {
					var idx = 0
					while (idx < part.length) {
						val end = (idx + maxChars).coerceAtMost(part.length)
						chunks += part.substring(idx, end)
						idx = end
					}
				} else {
					if (current.isNotEmpty()) current.append("\n\n")
					current.append(part)
				}
			}
			if (current.isNotEmpty()) chunks += current.toString()
			return chunks
		}
	}
}
