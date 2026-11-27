package com.example.network

import com.example.model.ImageMediaFilter
import com.example.model.ImageSearchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ImageSearchEngine(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun searchImages(
        rawQuery: String,
        filter: ImageMediaFilter
    ): Result<List<ImageSearchItem>> = withContext(Dispatchers.IO) {
        val trimmed = rawQuery.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("EMPTY_QUERY"))
        }

        try {
            val combined = coroutineScope {
                val bingDeferred = async { runCatching { searchBingImages(trimmed, filter) }.getOrDefault(emptyList()) }
                val wikiDeferred = async { runCatching { searchWikimediaImages(trimmed, filter) }.getOrDefault(emptyList()) }
                val bingResults = bingDeferred.await()
                val wikiResults = wikiDeferred.await()
                mergeAndDeduplicate(bingResults, wikiResults, filter)
            }

            if (combined.isEmpty()) {
                Result.failure(IllegalStateException("NO_IMAGES_FOUND"))
            } else {
                Result.success(combined)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun searchBingImages(query: String, filter: ImageMediaFilter): List<ImageSearchItem> {
        val effectiveQuery = if (filter == ImageMediaFilter.GIF && !query.contains("gif", ignoreCase = true)) {
            "$query gif"
        } else {
            query
        }
        val encodedQuery = URLEncoder.encode(effectiveQuery, "UTF-8")
        val qftParam = if (filter.bingFilterParam.isNotBlank()) {
            "&qft=${URLEncoder.encode(filter.bingFilterParam, "UTF-8")}"
        } else {
            ""
        }
        val url = "https://www.bing.com/images/async?q=$encodedQuery&first=0&count=40&adlt=moderate$qftParam"

        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
            )
            .header("Accept-Language", "bn-BD,bn;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val html = response.body?.string().orEmpty()
            return parseBingAsyncHtml(html, filter)
        }
    }

    internal fun parseBingAsyncHtml(html: String, filter: ImageMediaFilter): List<ImageSearchItem> {
        val doc = Jsoup.parse(html, "https://www.bing.com")
        val items = mutableListOf<ImageSearchItem>()
        val seenUrls = HashSet<String>()

        val anchors = doc.select("a.iusc[m]")
        for (a in anchors) {
            val mJson = a.attr("m")
            if (mJson.isBlank()) continue
            runCatching {
                val obj = json.parseToJsonElement(mJson).jsonObject
                val murl = obj["murl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val turl = obj["turl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val purl = obj["purl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val rawTitle = obj["t"]?.jsonPrimitive?.contentOrNull
                    ?: obj["desc"]?.jsonPrimitive?.contentOrNull
                    ?: ""

                if (murl.startsWith("http") && seenUrls.add(murl)) {
                    val isGif = murl.contains(".gif", ignoreCase = true) ||
                        filter == ImageMediaFilter.GIF
                    val format = detectFormatLabel(murl, isGif)
                    val cleanTitle = Parser.unescapeEntities(rawTitle, false)
                        .replace("", "")
                        .replace("", "")
                        .trim()
                        .ifBlank { UrlCleaner.extractDomain(purl.ifBlank { murl }) }

                    // Try reading dimensions from parent or sibling metadata if present
                    val metaText = a.parent()?.selectFirst(".imgpt .img_info, .infopt")?.text().orEmpty()
                    val (w, h) = parseDimensions(metaText)

                    items.add(
                        ImageSearchItem(
                            id = murl.hashCode().toString(),
                            title = cleanTitle,
                            imageUrl = murl,
                            thumbnailUrl = turl.ifBlank { murl },
                            sourcePageUrl = purl.ifBlank { murl },
                            sourceDomain = UrlCleaner.extractDomain(purl.ifBlank { murl }),
                            width = w,
                            height = h,
                            isGif = isGif,
                            formatLabel = format
                        )
                    )
                }
            }
        }
        return items
    }

    private fun searchWikimediaImages(query: String, filter: ImageMediaFilter): List<ImageSearchItem> {
        val searchTerms = buildString {
            append(query)
            when (filter) {
                ImageMediaFilter.GIF -> append(" filetype:gif")
                ImageMediaFilter.TRANSPARENT, ImageMediaFilter.CLIPART -> append(" filetype:png")
                else -> {}
            }
        }
        val encoded = URLEncoder.encode(searchTerms, "UTF-8")
        val apiUrl =
            "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded&gsrnamespace=6&gsrlimit=25&prop=imageinfo&iiprop=url|dimensions|mime&iiurlwidth=640&format=json"

        val request = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", "CleanReadAndroidApp/1.0 (https://cleanread.app)")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val body = response.body?.string().orEmpty()
            return parseWikimediaJson(body, filter)
        }
    }

    internal fun parseWikimediaJson(rawJson: String, filter: ImageMediaFilter): List<ImageSearchItem> {
        val result = mutableListOf<ImageSearchItem>()
        runCatching {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val pages = root["query"]?.jsonObject?.get("pages")?.jsonObject ?: return emptyList()

            for ((_, pageEl) in pages) {
                val pageObj = pageEl.jsonObject
                val rawTitle = pageObj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    .removePrefix("File:")
                    .substringBeforeLast(".")
                    .replace("_", " ")
                val infoArray = pageObj["imageinfo"]?.jsonArray ?: continue
                val info = infoArray.firstOrNull()?.jsonObject ?: continue

                val fullUrl = info["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val thumbUrl = info["thumburl"]?.jsonPrimitive?.contentOrNull ?: fullUrl
                val descUrl = info["descriptionurl"]?.jsonPrimitive?.contentOrNull ?: fullUrl
                val mime = info["mime"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
                val width = info["width"]?.jsonPrimitive?.intOrNull ?: 0
                val height = info["height"]?.jsonPrimitive?.intOrNull ?: 0

                if (!fullUrl.startsWith("http")) continue
                if (mime.contains("svg") || mime.contains("ogg") || mime.contains("webm") || mime.contains("pdf")) {
                    continue
                }
                val isGif = mime.contains("gif") || fullUrl.endsWith(".gif", ignoreCase = true)
                if (filter == ImageMediaFilter.GIF && !isGif) continue

                val formatLabel = when {
                    isGif -> "GIF"
                    mime.contains("png") -> "PNG"
                    mime.contains("webp") -> "WEBP"
                    else -> "JPG"
                }

                result.add(
                    ImageSearchItem(
                        id = fullUrl.hashCode().toString(),
                        title = rawTitle.ifBlank { "Wikimedia Commons" },
                        imageUrl = fullUrl,
                        thumbnailUrl = if (isGif) fullUrl else thumbUrl,
                        sourcePageUrl = descUrl,
                        sourceDomain = "commons.wikimedia.org",
                        width = width,
                        height = height,
                        isGif = isGif,
                        formatLabel = formatLabel
                    )
                )
            }
        }
        return result
    }

    suspend fun extractImagesFromWebPage(pageUrl: String): Result<List<ImageSearchItem>> =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(pageUrl)
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
                    )
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("HTTP_${response.code}"))
                    }
                    val html = response.body?.string().orEmpty()
                    val finalUrl = response.request.url.toString()
                    val extracted = parseImagesFromPageHtml(html, finalUrl)
                    Result.success(extracted)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun parseImagesFromPageHtml(html: String, baseUrl: String): List<ImageSearchItem> {
        val doc = Jsoup.parse(html, baseUrl)
        val domain = UrlCleaner.extractDomain(baseUrl)
        val pageTitle = doc.title().ifBlank { domain }
        val results = mutableListOf<ImageSearchItem>()
        val seen = HashSet<String>()

        // 1. Check og:image / twitter:image first
        doc.select("meta[property=og:image], meta[name=twitter:image]").forEach { meta ->
            val raw = meta.attr("content").trim()
            val resolved = resolveUrl(baseUrl, raw)
            if (resolved != null && seen.add(resolved)) {
                val isGif = resolved.contains(".gif", ignoreCase = true)
                results.add(
                    ImageSearchItem(
                        id = resolved.hashCode().toString(),
                        title = pageTitle,
                        imageUrl = resolved,
                        thumbnailUrl = resolved,
                        sourcePageUrl = baseUrl,
                        sourceDomain = domain,
                        isGif = isGif,
                        formatLabel = detectFormatLabel(resolved, isGif)
                    )
                )
            }
        }

        // 2. Check all <img> tags
        for (img in doc.select("img")) {
            val candidate = listOf(
                img.attr("data-src"),
                img.attr("data-original"),
                img.attr("data-lazy-src"),
                img.attr("src")
            ).firstOrNull { it.isNotBlank() && !it.startsWith("data:") } ?: continue

            val resolved = resolveUrl(baseUrl, candidate) ?: continue
            val lower = resolved.lowercase()
            if (lower.endsWith(".svg") || lower.contains("pixel") || lower.contains("doubleclick")) continue

            val w = img.attr("width").toIntOrNull() ?: 0
            val h = img.attr("height").toIntOrNull() ?: 0
            if ((w in 1..64) || (h in 1..64)) continue

            if (seen.add(resolved)) {
                val isGif = lower.contains(".gif")
                val alt = img.attr("alt").trim().ifBlank { pageTitle }
                results.add(
                    ImageSearchItem(
                        id = resolved.hashCode().toString(),
                        title = alt,
                        imageUrl = resolved,
                        thumbnailUrl = resolved,
                        sourcePageUrl = baseUrl,
                        sourceDomain = domain,
                        width = w,
                        height = h,
                        isGif = isGif,
                        formatLabel = detectFormatLabel(resolved, isGif)
                    )
                )
            }
        }
        return results
    }

    private fun mergeAndDeduplicate(
        primary: List<ImageSearchItem>,
        secondary: List<ImageSearchItem>,
        filter: ImageMediaFilter
    ): List<ImageSearchItem> {
        val seen = HashSet<String>()
        val merged = mutableListOf<ImageSearchItem>()

        for (item in primary + secondary) {
            if (filter == ImageMediaFilter.GIF && !item.isGif) continue
            if (seen.add(item.imageUrl)) {
                merged.add(item)
            }
        }
        return merged
    }

    private fun detectFormatLabel(url: String, isGif: Boolean): String {
        val lower = url.substringBefore("?").lowercase()
        return when {
            isGif || lower.endsWith(".gif") -> "GIF"
            lower.endsWith(".png") -> "PNG"
            lower.endsWith(".webp") -> "WEBP"
            else -> "JPG"
        }
    }

    private fun parseDimensions(text: String): Pair<Int, Int> {
        val match = Regex("""(\d{2,5})\s*[×xX]\s*(\d{2,5})""").find(text) ?: return 0 to 0
        val w = match.groupValues[1].toIntOrNull() ?: 0
        val h = match.groupValues[2].toIntOrNull() ?: 0
        return w to h
    }

    private fun resolveUrl(baseUrl: String, candidate: String): String? {
        if (candidate.isBlank()) return null
        return try {
            URI(baseUrl).resolve(candidate).toString().takeIf { it.startsWith("http") }
        } catch (_: Exception) {
            candidate.takeIf { it.startsWith("http") }
        }
    }
}
