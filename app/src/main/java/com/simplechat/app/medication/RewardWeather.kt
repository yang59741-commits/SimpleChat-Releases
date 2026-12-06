package com.simplechat.app.medication

import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * 天气城市：显示用的名字 + 坐标。坐标在设置时查一次存下来，之后每天只按坐标查预报。
 *
 * @property label 「城市 · 地区 · 国家」这样的完整写法，选城市时区分同名地点用。
 */
data class WeatherPlace(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val label: String = name,
)

/** 把 WMO 天气代码归成几类 —— 画图只需要知道「有没有雨、有没有雪」这个粒度。 */
enum class WeatherKind {
    CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, THUNDER;

    /** 下雨类：配「雨夜窗边」这类场景，不配「屋顶数星星」。 */
    val rainy: Boolean get() = this == DRIZZLE || this == RAIN || this == THUNDER

    /** 有降水（含雪）：看不到星星月亮。 */
    val wet: Boolean get() = rainy || this == SNOW

    companion object {
        /** WMO 4677 代码，见 Open-Meteo 文档的 `weather_code`。 */
        fun ofWmo(code: Int): WeatherKind = when (code) {
            0, 1 -> CLEAR
            2 -> PARTLY_CLOUDY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..57 -> DRIZZLE
            in 61..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> THUNDER
            else -> CLOUDY
        }
    }
}

/** 提醒那个钟点的天气（°C，四舍五入）。 */
data class WeatherNow(val kind: WeatherKind, val temperature: Int) {

    /** 存进奖励图记录里：`RAIN:12`。 */
    fun encode(): String = "${kind.name}:$temperature"

    companion object {
        fun decode(raw: String): WeatherNow? {
            val (kind, temp) = raw.split(':', limit = 2).takeIf { it.size == 2 } ?: return null
            return WeatherNow(
                kind = WeatherKind.entries.firstOrNull { it.name == kind } ?: return null,
                temperature = temp.toIntOrNull() ?: return null,
            )
        }
    }
}

/**
 * Open-Meteo：免费、不要密钥。只发出城市名（查坐标时）和坐标（查预报时）。
 *
 * 解析是纯函数（[parsePlaces] / [parseForecast]），单测直接喂 JSON。
 */
class OpenMeteo(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build(),
) {

    /** 按名字查地点，最多 [MAX_RESULTS] 个；查不到返回空表。 */
    suspend fun search(name: String, language: String): List<WeatherPlace> {
        val url = HttpUrl.Builder().scheme("https").host("geocoding-api.open-meteo.com")
            .addPathSegments("v1/search")
            .addQueryParameter("name", name.trim())
            .addQueryParameter("count", MAX_RESULTS.toString())
            .addQueryParameter("language", language)
            .addQueryParameter("format", "json")
            .build()
        return parsePlaces(get(url))
    }

    /**
     * [at] 那个钟点的天气；预报里没有这个钟点就是 null。
     *
     * 预报表和查询都用 UTC：手机时区和城市时区不一样（出差、手机设成别的时区）时，
     * 按「当地钟点」去对会对到另一个时刻。
     */
    suspend fun forecast(place: WeatherPlace, at: ZonedDateTime): WeatherNow? {
        val url = HttpUrl.Builder().scheme("https").host("api.open-meteo.com")
            .addPathSegments("v1/forecast")
            .addQueryParameter("latitude", place.latitude.toString())
            .addQueryParameter("longitude", place.longitude.toString())
            .addQueryParameter("hourly", "weather_code,temperature_2m")
            .addQueryParameter("timezone", "GMT")
            // 凌晨补生成「昨晚」那张时，昨晚的钟点也要在表里
            .addQueryParameter("past_days", "1")
            .addQueryParameter("forecast_days", "3")
            .build()
        return parseForecast(get(url), at.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime())
    }

    private suspend fun get(url: HttpUrl): JsonObject = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).get().build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                        val text = it.body?.string() ?: throw IOException("empty body")
                        if (text.length > MAX_BODY) throw IOException("body too large")
                        Json.parseToJsonElement(text).jsonObject
                    }
                }
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }

    companion object {
        const val MAX_RESULTS = 5
        private const val MAX_BODY = 512 * 1024
        private val HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

        internal fun parsePlaces(root: JsonObject): List<WeatherPlace> {
            val results = root["results"] as? JsonArray ?: return emptyList()
            return results.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val name = obj.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val lat = (obj["latitude"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                val lon = (obj["longitude"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                // 「城市 · 地区 · 国家」：行政区和城市名相同时不重复
                val label = listOfNotNull(name, obj.string("admin1"), obj.string("country"))
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(" · ")
                WeatherPlace(name, lat, lon, label)
            }
        }

        internal fun parseForecast(root: JsonObject, at: LocalDateTime): WeatherNow? {
            val hourly = root["hourly"] as? JsonObject ?: return null
            val times = hourly["time"] as? JsonArray ?: return null
            val codes = hourly["weather_code"] as? JsonArray ?: return null
            val temps = hourly["temperature_2m"] as? JsonArray ?: return null
            val key = at.truncatedTo(ChronoUnit.HOURS).format(HOUR)
            val index = times.indexOfFirst { (it as? JsonPrimitive)?.contentOrNull == key }
            if (index < 0) return null
            val code = (codes.getOrNull(index) as? JsonPrimitive)?.intOrNull ?: return null
            val temp = (temps.getOrNull(index) as? JsonPrimitive)?.doubleOrNull ?: return null
            return WeatherNow(WeatherKind.ofWmo(code), temp.roundToInt())
        }

        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
