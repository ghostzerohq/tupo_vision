package com.keonyrus.tupovision

import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Official public-video search. No UI clicks, account writes, or credentials in logs. */
internal object YouTubeLookup {
  const val KEY = "youtube_data_api_key"
  private val validId = Regex("""[A-Za-z0-9_-]{11}""")
  class LookupException(val status: Int) : Exception("YouTube lookup failed")

  fun videoId(raw: String): String? = runCatching {
    val uri = Uri.parse(raw.trim())
    if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443)) return@runCatching null
    val host = uri.host?.lowercase(Locale.ROOT)
    val path = uri.pathSegments
    val id = when (host) {
      "youtu.be" -> path.singleOrNull()
      "youtube.com", "www.youtube.com", "m.youtube.com" -> when {
        path == listOf("watch") -> uri.getQueryParameter("v")
        path.size == 2 && path[0] in setOf("shorts", "live") -> path[1]
        else -> null
      }
      else -> null
    }
    id?.takeIf { validId.matches(it) }
  }.getOrNull()

  suspend fun findVideo(key: String, query: String): String? = withContext(Dispatchers.IO) {
    val uri = Uri.parse("https://youtube.googleapis.com/youtube/v3/search").buildUpon()
        .appendQueryParameter("part", "snippet")
        .appendQueryParameter("type", "video")
        .appendQueryParameter("maxResults", "5")
        .appendQueryParameter("order", "relevance")
        .appendQueryParameter("q", query)
        .appendQueryParameter("key", key)
        .build()
    val connection = URL(uri.toString()).openConnection() as HttpURLConnection
    try {
      connection.instanceFollowRedirects = false
      connection.connectTimeout = 10000
      connection.readTimeout = 10000
      connection.setRequestProperty("Accept", "application/json")
      val status = connection.responseCode
      if (status != 200) throw LookupException(status)
      val items = JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
          .optJSONArray("items") ?: return@withContext null
      // Use the highest-ranked valid video returned for the user's search.
      for (i in 0 until items.length()) {
        val item = items.optJSONObject(i) ?: continue
        val identity = item.optJSONObject("id") ?: continue
        val id = identity.optString("videoId")
        if (identity.optString("kind") == "youtube#video" && validId.matches(id)) return@withContext id
      }
      null
    } finally {
      connection.disconnect()
    }
  }
}
