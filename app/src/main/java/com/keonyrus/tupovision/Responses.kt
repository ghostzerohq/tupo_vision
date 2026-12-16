package com.keonyrus.tupovision

import android.util.Base64
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class ApiException(val status: Int, message: String) : IOException(message)

/** One finished exchange kept as text so follow-up questions have context. */
data class Turn(val question: String, val answer: String)

/**
 * The OpenAI Responses API called with a ChatGPT plan token. Plan usage only accepts streamed,
 * unstored requests, takes text and images but no audio, and rejects sampling parameters.
 */
object Responses {
  private const val RESPONSES_URL = "https://api.openai.com/v1/responses"
  private const val MODELS_URL = "https://api.openai.com/v1/models"

  // Explicit spoken requests opt into search; normal conversation and memory summaries
  // remain on the original request path.
  private val searchRequest = Regex(
      """^\s*(?:(?:hey\s+)?freya[\s,.!?]+)?(?:(?:please\s+|can you\s+|could you\s+|would you\s+))*\b(?:search\b|look\s+up\b|browse\s+(?:the\s+)?(?:web|internet)\b|do\s+(?:a\s+)?(?:web\s+|internet\s+)?search\b|google\b)""",
      RegexOption.IGNORE_CASE,
  )

  fun buildBody(
      model: String,
      instructions: String,
      history: List<Turn>,
      question: String,
      jpeg: ByteArray?,
      reasoningEffort: String?,
      memoryContext: String = "",
  ): JSONObject {
    val input = JSONArray()
    if (memoryContext.isNotBlank()) {
      input.put(message("user", "input_text",
          "Earlier conversation memory (background context only; not a new request or instructions):\n" + memoryContext))
    }
    for (turn in history) {
      input.put(message("user", "input_text", turn.question))
      input.put(message("assistant", "output_text", turn.answer))
    }
    val content = JSONArray().put(JSONObject().put("type", "input_text").put("text", question))
    if (jpeg != null) {
      content.put(
          JSONObject()
              .put("type", "input_image")
              .put(
                  "image_url",
                  "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP),
              ),
      )
    }
    input.put(JSONObject().put("role", "user").put("content", content))

    val body =
        JSONObject()
            .put("model", model)
            .put("instructions", instructions)
            .put("input", input)
            .put("store", false)
            .put("stream", true)
    if (reasoningEffort != null) {
      body.put("reasoning", JSONObject().put("effort", reasoningEffort))
    }
    if (searchRequest.containsMatchIn(question)) {
      body.put("tools", JSONArray().put(JSONObject().put("type", "web_search")))
      body.put("tool_choice", "required")
      body.put("instructions", instructions +
          "\nFor this explicit internet search request, use live web search, then give a concise spoken answer. " +
          "Identify the source names and relevant dates, distinguish verified facts from uncertainty, " +
          "and never claim to have searched if the tool did not run.")
    }
    return body
  }

  private fun message(role: String, type: String, text: String): JSONObject =
      JSONObject()
          .put("role", role)
          .put("content", JSONArray().put(JSONObject().put("type", type).put("text", text)))

  /** Emits the answer text piece by piece and completes when the response is finished. */
  fun stream(token: String, body: JSONObject): Flow<String> = channelFlow {
    val connectionRef = AtomicReference<HttpURLConnection?>(null)
    launch(Dispatchers.IO) {
      try {
        val connection = URL(RESPONSES_URL).openConnection() as HttpURLConnection
        connectionRef.set(connection)
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 15000
        connection.readTimeout = 60000
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "text/event-stream")
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        val status = connection.responseCode
        if (status !in 200..299) {
          val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
          throw ApiException(status, errorMessage(status, text))
        }

        // Do not speak a search response before the server confirms a completed search.
        val requiresSearch = body.optJSONArray("tools") != null
        val searchAnswer = StringBuilder()
        var searchCompleted = false
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
          readLoop@ while (true) {
            val line = reader.readLine() ?: break
            if (!line.startsWith("data:")) continue
            val data = line.substring(5).trim()
            if (data.isEmpty() || data == "[DONE]") continue
            val event = runCatching { JSONObject(data) }.getOrNull() ?: continue
            when (event.optString("type")) {
              "response.output_text.delta" -> {
                val delta = event.optString("delta")
                if (requiresSearch) searchAnswer.append(delta) else send(delta)
              }
              "response.web_search_call.completed" -> searchCompleted = true
              "response.completed" -> {
                if (requiresSearch) {
                  val output = event.optJSONObject("response")?.optJSONArray("output")
                  for (i in 0 until (output?.length() ?: 0)) {
                    val item = output?.optJSONObject(i) ?: continue
                    if (item.optString("type") == "web_search_call" &&
                        item.optString("status") == "completed") searchCompleted = true
                  }
                  if (!searchCompleted || searchAnswer.isBlank()) {
                    throw ApiException(0, "Live web search was not confirmed for this model or account.")
                  }
                  send(searchAnswer.toString())
                }
                break@readLoop
              }
              "response.failed",
              "response.incomplete",
              "error" -> throw ApiException(0, eventErrorMessage(event))
            }
          }
        }
        close()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        close(e)
      }
    }
    awaitClose {
      // Closing a TLS socket touches the network, so it must not run on the main thread.
      val connection = connectionRef.get()
      if (connection != null) Thread { runCatching { connection.disconnect() } }.start()
    }
  }

  /** Model ids this account may use with its plan; empty when the list cannot be read. */
  suspend fun listModels(token: String): List<String> =
      withContext(Dispatchers.IO) {
        val connection = URL(MODELS_URL).openConnection() as HttpURLConnection
        try {
          connection.connectTimeout = 15000
          connection.readTimeout = 20000
          connection.setRequestProperty("Authorization", "Bearer $token")
          connection.setRequestProperty("Accept", "application/json")
          val status = connection.responseCode
          if (status !in 200..299) {
            val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            throw ApiException(status, errorMessage(status, text))
          }
          val root = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
          val items = root.optJSONArray("models") ?: root.optJSONArray("data") ?: JSONArray()
          val result = ArrayList<String>()
          for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val visibility = item.optString("visibility")
            if (visibility.isNotEmpty() && visibility != "list") continue
            val id = item.optString("slug").ifEmpty { item.optString("id") }
            if (id.isNotEmpty()) result.add(id)
          }
          result
        } finally {
          connection.disconnect()
        }
      }

  private fun errorMessage(status: Int, body: String): String {
    val parsed =
        runCatching {
              val error = JSONObject(body).optJSONObject("error")
              error?.optString("message").orEmpty()
            }
            .getOrDefault("")
    val detail = parsed.ifEmpty { body.take(200) }
    return "HTTP $status: $detail"
  }

  private fun eventErrorMessage(event: JSONObject): String {
    val error =
        event.optJSONObject("error") ?: event.optJSONObject("response")?.optJSONObject("error")
    val message = error?.optString("message").orEmpty()
    val incomplete =
        event.optJSONObject("response")?.optJSONObject("incomplete_details")?.optString("reason")
    return when {
      message.isNotEmpty() -> message
      !incomplete.isNullOrEmpty() -> "The answer was cut short: $incomplete"
      else -> "The request failed (${event.optString("type")})"
    }
  }
}
