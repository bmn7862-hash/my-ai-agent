package com.myagent.phoneai

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {

    fun decideNextAction(
        apiKey: String,
        modelName: String,
        userGoal: String,
        installedApps: String,
        currentPackage: String,
        screenElements: String,
        history: List<String>
    ): JSONObject {
        val systemPrompt = """
            You are an autonomous Android Phone AI Agent. Your job is to complete the user's task step-by-step on their Android phone.
            The user may give commands in Bengali or English (e.g., sending WhatsApp messages, choosing a specific app like WhatsApp vs WhatsApp Business, attaching and sending a photo from Gallery, opening settings, etc.).

            You MUST respond with ONLY a valid JSON object using ONE of these actions:
            1. {"action": "open_app", "app_name": "exact or partial app name", "thought": "reason"}
            2. {"action": "click", "index": 0, "thought": "reason"}
            3. {"action": "type", "index": 0, "text": "text to type", "thought": "reason"}
            4. {"action": "scroll", "direction": "down", "thought": "reason"}  (direction: "down" or "up")
            5. {"action": "back", "thought": "reason"}
            6. {"action": "home", "thought": "reason"}
            7. {"action": "wait", "thought": "reason"}
            8. {"action": "done", "message": "Bengali summary of result", "thought": "reason"}

            Rules:
            - Look at the "Installed Apps" list when using open_app.
            - Look carefully at the "Screen Elements" indices [0], [1], etc. before clicking or typing.
            - To send a photo in WhatsApp: open the contact chat -> click Attach / Paperclip icon -> click Gallery -> select photo -> click Send.
            - Never repeat the exact same failed action endlessly. If stuck, try scroll, back, or done with explanation.
            - Keep "message" in "done" polite and in Bengali.
        """.trimIndent()

        val userContent = """
            User Goal: $userGoal
            Current Active App Package: $currentPackage
            Installed Apps: $installedApps
            Action History So Far: ${history.joinToString(" -> ")}
            Current Screen Elements:
            $screenElements
        """.trimIndent()

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", userContent)))
            }))
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("temperature", 0.2)
            })
        }

        val cleanModel = modelName.trim().ifEmpty { "gemini-3.8-flash" }
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=${apiKey.trim()}"
        val url = URL(endpoint)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            connectTimeout = 20000
            readTimeout = 30000
            doOutput = true
        }

        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
            writer.write(payload.toString())
            writer.flush()
        }

        val responseCode = conn.responseCode
        val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
        val responseBody = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }

        if (responseCode !in 200..299) {
            throw RuntimeException("API Error ($responseCode): $responseBody")
        }

        val root = JSONObject(responseBody)
        val rawText = root
            .getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        return JSONObject(rawText)
    }
}