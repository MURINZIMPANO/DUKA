package com.duka.phase3.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Phase 3 — Minimal Supabase REST + Storage client.
 * Uses HttpURLConnection + kotlinx.serialization; no extra REST dependencies.
 * Every request carries [SupabaseRequestContext] headers for RLS shop/participant scoping.
 */
class SupabaseRestClient(
    private val url: String = SupabaseConfig.restUrl,
    private val apiKey: String = SupabaseConfig.ANON_KEY
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class RestError(val message: String, val code: String = "")

    sealed class Result {
        data class Success(val body: String, val code: Int) : Result()
        data class Failure(val message: String, val code: Int = 0, val retriable: Boolean) : Result()
    }

    suspend fun get(
        table: String,
        columns: String = "*",
        filters: Map<String, String> = emptyMap(),
        order: String? = null,
        limit: Int? = null
    ): Result = withContext(Dispatchers.IO) {
        val params = mutableListOf("select=${enc(columns)}")
        filters.forEach { (k, v) -> params.add("${enc(k)}=${enc(v)}") }
        order?.let { params.add("order=${enc(it)}") }
        limit?.let { params.add("limit=$it") }
        request("GET", "$url/$table?${params.joinToString("&")}")
    }

    suspend fun post(
        table: String,
        bodyJson: String,
        preferReturn: String = "representation",
        onConflict: String? = null,
        mergeDuplicates: Boolean = false
    ): Result = withContext(Dispatchers.IO) {
        val target = if (onConflict != null) {
            "$url/$table?on_conflict=${enc(onConflict)}"
        } else {
            "$url/$table"
        }
        val prefer = buildString {
            if (mergeDuplicates) append("resolution=merge-duplicates,")
            append("return=$preferReturn")
        }
        request(
            "POST", target, bodyJson,
            extraHeaders = mapOf(
                "Prefer" to prefer,
                "Content-Type" to "application/json"
            )
        )
    }

    suspend fun patch(
        table: String,
        filters: Map<String, String>,
        bodyJson: String,
        preferReturn: String = "representation"
    ): Result = withContext(Dispatchers.IO) {
        val target = if (filters.isEmpty()) {
            "$url/$table"
        } else {
            "$url/$table?${filters.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }}"
        }
        request(
            "PATCH", target, bodyJson,
            extraHeaders = mapOf("Prefer" to "return=$preferReturn", "Content-Type" to "application/json")
        )
    }

    suspend fun delete(table: String, filters: Map<String, String>): Result =
        withContext(Dispatchers.IO) {
            val target = if (filters.isEmpty()) {
                "$url/$table"
            } else {
                "$url/$table?${filters.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }}"
            }
            request("DELETE", target)
        }

    /** Call a Postgres function exposed through PostgREST /rpc/<name>. */
    suspend fun rpc(
        function: String,
        bodyJson: String,
        preferReturn: String = "representation"
    ): Result = withContext(Dispatchers.IO) {
        request(
            "POST",
            "$url/rpc/${enc(function)}",
            bodyJson,
            extraHeaders = mapOf(
                "Prefer" to "return=$preferReturn",
                "Content-Type" to "application/json"
            )
        )
    }

    /**
     * Upload bytes to a Storage bucket. Returns public URL on success.
     */
    suspend fun uploadToStorage(
        bucket: String,
        objectPath: String,
        bytes: ByteArray,
        contentType: String = "application/octet-stream",
        upsert: Boolean = true
    ): Result = withContext(Dispatchers.IO) {
        val encodedPath = objectPath.split("/").joinToString("/") { enc(it) }
        val endpoint = "${SupabaseConfig.storageBaseUrl}/object/$bucket/$encodedPath"
        val res = request(
            "POST",
            endpoint,
            rawBody = bytes,
            contentType = contentType,
            extraHeaders = mapOf("x-upsert" to if (upsert) "true" else "false")
        )
        if (res is Result.Success) {
            Result.Success("${SupabaseConfig.storagePublicUrl}/$bucket/$encodedPath", res.code)
        } else {
            res
        }
    }

    private fun request(
        method: String,
        urlString: String,
        bodyJson: String? = null,
        rawBody: ByteArray? = null,
        contentType: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): Result {
        return try {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                setRequestProperty("apikey", apiKey)
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Accept", "application/json")
                SupabaseRequestContext.headers().forEach { (k, v) -> setRequestProperty(k, v) }
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                connectTimeout = 10_000
                readTimeout = 20_000
                val bytes = rawBody ?: bodyJson?.toByteArray(Charsets.UTF_8)
                if (bytes != null) {
                    doOutput = true
                    if (contentType != null) setRequestProperty("Content-Type", contentType)
                    setFixedLengthStreamingMode(bytes.size)
                    outputStream.use { it.write(bytes) }
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()
            if (code in 200..299) {
                Result.Success(body, code)
            } else {
                Result.Failure(
                    message = parseErrorMessage(body) ?: "HTTP $code",
                    code = code,
                    retriable = code >= 500 || code == 429 || code == 0
                )
            }
        } catch (e: IOException) {
            Result.Failure(message = e.message ?: "Network error", code = 0, retriable = true)
        } catch (e: Exception) {
            Result.Failure(message = e.message ?: "Unexpected error", code = 0, retriable = false)
        }
    }

    private fun parseErrorMessage(body: String): String? = try {
        val el: JsonElement = json.parseToJsonElement(body)
        when (el) {
            is JsonObject -> {
                val msg = el["message"]?.toString()?.trim('"')
                val code = el["code"]?.toString()?.trim('"')
                if (!code.isNullOrBlank() && code != "null") "$code: $msg" else msg
            }
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    fun parseArray(body: String): JsonArray = try {
        json.parseToJsonElement(body).jsonArray
    } catch (_: Exception) {
        JsonArray(emptyList())
    }

    companion object {
        fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20")

        fun isMissingColumnError(message: String): Boolean {
            val lower = message.lowercase()
            return "pgrst204" in lower ||
                ("could not find the" in lower && "column" in lower) ||
                ("schema cache" in lower && "column" in lower)
        }

        fun mimeForFileName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4" -> "video/mp4"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
