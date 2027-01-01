package com.jarvis.tr

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object GeminiClient {

    private const val PREFS_NAME = "jarvis_prefs"
    private const val KEY_API = "gemini_api_key"
    private const val KEY_TTS = "jarvis_tts_enabled"
    private const val MODEL_NAME = "gemini-2.5-flash"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun saveApiKey(context: Context, apiKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_API, apiKey.trim()).apply()
    }

    fun getApiKey(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_API, "") ?: ""
    }

    fun hasApiKey(context: Context): Boolean = getApiKey(context).isNotBlank()

    fun setTtsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_TTS, enabled).apply()
    }

    // Varsayılan: KAPALI (sessiz ve ultra hızlı!)
    fun isTtsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TTS, false)
    }

    fun ask(
        context: Context,
        userPrompt: String,
        screenContext: String? = null,
        callback: (String) -> Unit
    ) {
        val apiKey = getApiKey(context)
        if (apiKey.isBlank()) {
            mainHandler.post { callback("Gemini API anahtarı girilmedi.") }
            return
        }

        executor.execute {
            val reply = try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL_NAME:generateContent?key=$apiKey")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }

                val systemPrompt = buildString {
                    append("Sen Jarvis TR adlı hızlı Türkçe telefon asistanısın. ")
                    append("Yanıtların en fazla 2 kısa cümle olsun, markdown işareti kullanma.")
                    if (!screenContext.isNullOrBlank()) {
                        append("\nEkranda görünenler: ")
                        append(screenContext)
                    }
                }

                val body = JSONObject().apply {
                    put(
                        "system_instruction",
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                    )
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                        )
                    )
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                    it.write(body.toString())
                    it.flush()
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                conn.disconnect()

                if (code !in 200..299) {
                    "API hatası ($code)."
                } else {
                    JSONObject(raw)
                        .getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                        .trim()
                }
            } catch (_: Exception) {
                "Bağlantı hatası."
            }

            mainHandler.post { callback(reply) }
        }
    }
}
