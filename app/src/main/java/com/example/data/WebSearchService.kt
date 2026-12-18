package com.example.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WebSearchSnippet(
    val title: String,
    val snippet: String,
    val url: String
)

data class WebSearchBundle(
    val snippets: List<WebSearchSnippet>,
    val contextForAi: String,
    val sourcesSummary: String
)

class WebSearchService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    suspend fun searchLive(query: String, language: String = "fr"): WebSearchBundle =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) {
                return@withContext WebSearchBundle(emptyList(), "", "")
            }

            val (ddgResults, wikiResults) = coroutineScope {
                val ddgDeferred = async {
                    runCatching { fetchDuckDuckGoHtml(cleanQuery) }
                        .onFailure { Log.w("WebSearch", "DuckDuckGo search skipped: ${it.message}") }
                        .getOrDefault(emptyList())
                }
                val wikiDeferred = async {
                    runCatching { fetchWikipediaSummary(cleanQuery, language) }
                        .onFailure { Log.w("WebSearch", "Wikipedia search skipped: ${it.message}") }
                        .getOrDefault(emptyList())
                }
                ddgDeferred.await() to wikiDeferred.await()
            }

            val distinct = (ddgResults + wikiResults).distinctBy { it.url }.take(6)
            if (distinct.isEmpty()) {
                return@withContext WebSearchBundle(
                    snippets = emptyList(),
                    contextForAi = "Aucun extrait Web direct récupéré pour « $cleanQuery ». Réponds uniquement avec ce qui est certain et précise que la vérification Web en direct a échoué.",
                    sourcesSummary = ""
                )
            }

            val aiContext = buildString {
                appendLine("=== RÉSULTATS WEB EN TEMPS RÉEL POUR : $cleanQuery ===")
                distinct.forEachIndexed { idx, item ->
                    appendLine("[${idx + 1}] ${item.title}")
                    appendLine("URL: ${item.url}")
                    appendLine("Extrait: ${item.snippet}")
                    appendLine()
                }
            }

            val summary = distinct.mapIndexed { idx, item ->
                "[${idx + 1}] ${item.title} — ${item.url}"
            }.joinToString("\n")

            WebSearchBundle(
                snippets = distinct,
                contextForAi = aiContext,
                sourcesSummary = summary
            )
        }

    private fun fetchDuckDuckGoHtml(query: String): List<WebSearchSnippet> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=$encoded")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
            )
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val html = response.body?.string().orEmpty()
            val snippets = mutableListOf<WebSearchSnippet>()

            val linkRegex = Regex(
                """<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val snippetRegex = Regex(
                """<a[^>]*class="result__snippet"[^>]*>(.*?)</a>|<div[^>]*class="result__snippet"[^>]*>(.*?)</div>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )

            val links = linkRegex.findAll(html).toList()
            val texts = snippetRegex.findAll(html).toList()

            for (i in links.indices) {
                if (snippets.size >= 5) break
                val rawUrl = cleanRedirectUrl(stripHtml(links[i].groupValues[1]))
                val title = stripHtml(links[i].groupValues[2])
                val desc = if (i < texts.size) {
                    stripHtml(texts[i].groupValues[1].ifBlank { texts[i].groupValues[2] })
                } else {
                    ""
                }
                if (title.isNotBlank() && rawUrl.startsWith("http")) {
                    snippets += WebSearchSnippet(title = title, snippet = desc, url = rawUrl)
                }
            }
            return snippets
        }
    }

    private fun fetchWikipediaSummary(query: String, lang: String): List<WebSearchSnippet> {
        val safeLang = if (lang in listOf("fr", "en", "es", "de", "ar", "pt", "it")) lang else "fr"
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://$safeLang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&format=json&srlimit=3"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "YaFatouAI/1.0 (Android)")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val body = response.body?.string().orEmpty()
            val json = JSONObject(body)
            val arr = json.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
            val out = mutableListOf<WebSearchSnippet>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title")
                val snippet = stripHtml(obj.optString("snippet"))
                val articleUrl = "https://$safeLang.wikipedia.org/wiki/${URLEncoder.encode(title.replace(" ", "_"), "UTF-8")}"
                if (title.isNotBlank()) {
                    out += WebSearchSnippet(title = "$title (Wikipedia)", snippet = snippet, url = articleUrl)
                }
            }
            return out
        }
    }

    private fun cleanRedirectUrl(raw: String): String {
        val marker = "uddg="
        val idx = raw.indexOf(marker)
        return if (idx != -1) {
            val encoded = raw.substring(idx + marker.length).substringBefore("&")
            runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(raw)
        } else if (raw.startsWith("//")) {
            "https:$raw"
        } else {
            raw
        }
    }

    private fun stripHtml(input: String): String {
        return input
            .replace(Regex("<[^>]*>"), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
