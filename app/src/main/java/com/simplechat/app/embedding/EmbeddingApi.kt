package com.simplechat.app.embedding

import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.serviceBase
import com.simplechat.app.net.NetworkRouting
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * 云端 Embedding 客户端：
 * - 文档批量入库走 OpenAI 兼容 `/embeddings`（每批最多 10 条，兼容阿里百炼与通用接口）；
 * - 阿里百炼查询走原生 `text_type = "query"` + `instruct` 非对称检索指令，非百炼地址自动走标准 `/embeddings`；
 * - 内置 32 条查询向量 LRU 缓存，同一轮工具复查或界面反复输入不重复消耗 Token。
 */
class EmbeddingApi(baseClient: OkHttpClient = OkHttpClient()) {

    private val client: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    private val queryCacheLock = Any()
    private val queryCache = object : LinkedHashMap<String, ByteArray>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > QUERY_CACHE_MAX
    }

    /** 仅从内存缓存读取已算过的查询向量（供 `read_conversation` 零成本定位段落）。 */
    fun cachedQueryVector(config: MediaConfig, query: String, instruct: String = DEFAULT_INSTRUCT): ByteArray? {
        if (!config.hasEmbedding) return null
        val clipped = normalizeQuery(query)
        if (clipped.isEmpty()) return null
        val cacheKey = "${config.embeddingSignature}|$instruct|$clipped"
        return synchronized(queryCacheLock) { queryCache[cacheKey] }
    }

    suspend fun embedQuery(
        config: MediaConfig,
        query: String,
        instruct: String = DEFAULT_INSTRUCT,
    ): ByteArray {
        check(config.hasEmbedding) { "Embedding service is not configured" }
        val clipped = normalizeQuery(query)
        require(clipped.isNotEmpty()) { "Blank embedding query" }
        val cacheKey = "${config.embeddingSignature}|$instruct|$clipped"
        synchronized(queryCacheLock) { queryCache[cacheKey] }?.let { return it }

        val dims = config.embeddingDimensions
        val vector = if (isBailianCompatibleEndpoint(config.embeddingBaseUrl)) {
            try {
                embedBailianQuery(config, clipped, dims, instruct)
            } catch (e: AppTextException) {
                if (e.text == AppText.of(R.string.media_err_http, 404)) {
                    embedOpenAiBatch(config, listOf(clipped), dims).single()
                } else {
                    throw e
                }
            }
        } else {
            embedOpenAiBatch(config, listOf(clipped), dims).single()
        }
        synchronized(queryCacheLock) { queryCache[cacheKey] = vector }
        return vector
    }

    suspend fun embedDocuments(config: MediaConfig, texts: List<String>): List<ByteArray> {
        if (texts.isEmpty()) return emptyList()
        check(config.hasEmbedding) { "Embedding service is not configured" }
        val dims = config.embeddingDimensions
        val results = ArrayList<ByteArray>(texts.size)
        for (batch in texts.chunked(BATCH_SIZE)) {
            results += embedOpenAiBatch(config, batch, dims)
        }
        return results
    }

    private suspend fun embedOpenAiBatch(
        config: MediaConfig,
        batch: List<String>,
        dims: Int,
    ): List<ByteArray> {
        val url = MediaApi.endpoint(serviceBase(config.embeddingBaseUrl, "embedding"), "embeddings")
        val payload = buildJsonObject {
            put("model", config.embeddingModel.trim())
            put("input", buildJsonArray { batch.forEach(::add) })
            if (dims != 0) put("dimensions", dims)
            put("encoding_format", "float")
        }
        val root = postJson(url, config.embeddingApiKey.trim(), payload)
        val items = root["data"] as? JsonArray ?: error("Invalid embeddings response: missing data")
        check(items.size == batch.size) { "Embeddings count mismatch: expected ${batch.size}, got ${items.size}" }
        val byIndex = HashMap<Int, ByteArray>(items.size)
        for (element in items) {
            val obj = element as? JsonObject ?: error("Invalid embedding item")
            val index = (obj["index"] as? JsonPrimitive)?.intOrNull ?: error("Missing embedding index")
            val arr = obj["embedding"] as? JsonArray ?: error("Missing embedding vector")
            byIndex[index] = parseAndQuantize(arr, dims)
        }
        return List(batch.size) { idx ->
            byIndex[idx] ?: error("Missing embedding for index $idx")
        }
    }

    private suspend fun embedBailianQuery(
        config: MediaConfig,
        query: String,
        dims: Int,
        instruct: String,
    ): ByteArray {
        val base = MediaApi.secureUrl(config.embeddingBaseUrl).trimEnd('/')
        val url = base.substringBefore("/compatible-mode") + "/api/v1/services/embeddings/text-embedding/text-embedding"
        val payload = buildJsonObject {
            put("model", config.embeddingModel.trim())
            putJsonObject("input") {
                put("texts", buildJsonArray { add(query) })
            }
            putJsonObject("parameters") {
                put("text_type", "query")
                if (dims != 0) put("dimension", dims)
                put("instruct", instruct)
            }
        }
        val root = postJson(url, config.embeddingApiKey.trim(), payload)
        val output = root["output"] as? JsonObject ?: error("Invalid Bailian query embedding output")
        val rows = output["embeddings"] as? JsonArray ?: error("Missing Bailian embeddings list")
        val first = rows.firstOrNull() as? JsonObject ?: error("Empty Bailian embeddings list")
        val arr = first["embedding"] as? JsonArray ?: error("Missing Bailian embedding vector")
        return parseAndQuantize(arr, dims)
    }

    private fun parseAndQuantize(arr: JsonArray, expectedDims: Int): ByteArray {
        check(arr.isNotEmpty() && (expectedDims == 0 || arr.size == expectedDims)) { "Unexpected embedding dimension: expected $expectedDims, got ${arr.size}" }
        val floats = FloatArray(arr.size)
        for (i in floats.indices) {
            val v = (arr[i] as? JsonPrimitive)?.doubleOrNull ?: error("Invalid float at $i")
            floats[i] = v.toFloat()
        }
        return VectorQuantizer.quantize(floats)
    }

    private suspend fun postJson(url: String, apiKey: String, body: JsonObject): JsonObject {
        check(apiKey.isNotBlank() && apiKey.all { it.code in 32..126 }) { "Invalid embedding API key" }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val bytes = exchange(request)
        return try {
            Json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject
        } catch (_: Exception) {
            throw AppTextException(R.string.media_err_bad_json)
        }
    }

    private suspend fun exchange(request: Request): ByteArray = suspendCancellableCoroutine { cont ->
        val call = NetworkRouting.client(client, "embedding").newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWith(Result.failure(AppTextIOException(AppText.of(R.string.media_err_network))))
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val outcome = runCatching {
                    response.use { res ->
                        val body = res.body ?: throw AppTextException(R.string.media_err_empty_response)
                        if (body.contentLength() > MAX_RESPONSE_BYTES) {
                            throw AppTextException(R.string.media_err_response_size)
                        }
                        body.byteStream().use { stream ->
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            while (true) {
                                val read = stream.read(buf)
                                if (read < 0) break
                                if (out.size() + read > MAX_RESPONSE_BYTES) {
                                    throw AppTextException(R.string.media_err_response_size)
                                }
                                out.write(buf, 0, read)
                            }
                            val bytes = out.toByteArray()
                            if (!res.isSuccessful) {
                                throw AppTextException(MediaApi.httpErrorMessage(res.code, String(bytes, Charsets.UTF_8)))
                            }
                            bytes
                        }
                    }
                }
                if (cont.isActive) cont.resumeWith(outcome)
            }
        })
    }

    companion object {
        const val BATCH_SIZE = 10
        const val QUERY_CACHE_MAX = 32
        private const val MAX_QUERY_CHARS = 600
        private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val Whitespace = Regex("\\s+")

        const val DEFAULT_INSTRUCT =
            "Retrieve personal memories or earlier conversation passages relevant to the current conversation."

        internal fun normalizeQuery(raw: String): String =
            raw.replace(Whitespace, " ").trim().take(MAX_QUERY_CHARS)

        internal fun isBailianCompatibleEndpoint(baseUrl: String): Boolean {
            val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
            return url.host.endsWith(".aliyuncs.com") && "compatible-mode" in url.encodedPathSegments
        }
    }
}
