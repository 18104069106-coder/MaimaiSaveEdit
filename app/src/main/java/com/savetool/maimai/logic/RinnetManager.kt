package com.savetool.maimai.logic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

object RinnetManager {
    private val client = OkHttpClient()
    const val DEFAULT_UPLOAD_URL = "https://portal.naominet.live/api/game/maimai2/import"

    suspend fun uploadSaveData(
        token: String,
        json: String,
        uploadUrl: String = DEFAULT_UPLOAD_URL
    ): Boolean = withContext(Dispatchers.IO) {
        val targetUrl = uploadUrl.trim().ifEmpty { DEFAULT_UPLOAD_URL }
        val requestBody = json.toRequestBody("application/json".toMediaTypeOrNull())

        val reqBuilder = Request.Builder()
            .url(targetUrl)
            .addHeader("User-Agent", "MaiSaveTool-Android")
            .post(requestBody)

        val cleanToken = token.replace("\"", "").trim()
        if (cleanToken.isNotEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $cleanToken")
        }

        client.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("上传失败: HTTP ${response.code} ${response.message}")
            }
            return@withContext true
        }
    }
}
