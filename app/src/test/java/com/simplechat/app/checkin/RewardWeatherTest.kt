package com.simplechat.app.checkin

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardWeatherTest {

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `wmo codes fold into a few kinds`() {
        assertEquals(WeatherKind.CLEAR, WeatherKind.ofWmo(0))
        assertEquals(WeatherKind.PARTLY_CLOUDY, WeatherKind.ofWmo(2))
        assertEquals(WeatherKind.FOG, WeatherKind.ofWmo(45))
        assertEquals(WeatherKind.DRIZZLE, WeatherKind.ofWmo(53))
        assertEquals(WeatherKind.RAIN, WeatherKind.ofWmo(63))
        assertEquals(WeatherKind.RAIN, WeatherKind.ofWmo(81))
        assertEquals(WeatherKind.SNOW, WeatherKind.ofWmo(75))
        assertEquals(WeatherKind.SNOW, WeatherKind.ofWmo(86))
        assertEquals(WeatherKind.THUNDER, WeatherKind.ofWmo(95))
        assertEquals(WeatherKind.CLOUDY, WeatherKind.ofWmo(42))
        assertTrue(WeatherKind.THUNDER.rainy)
        assertFalse(WeatherKind.SNOW.rainy)
        assertTrue(WeatherKind.SNOW.wet)
        assertFalse(WeatherKind.FOG.wet)
    }

    @Test
    fun `places get a full label without repeating the city`() {
        val places = OpenMeteo.parsePlaces(json("""
            {"results":[
              {"name":"Sample City","latitude":10.0,"longitude":20.0,"admin1":"Sample Region","country":"Example Country"},
              {"name":"Capital","latitude":11.0,"longitude":21.0,"admin1":"Capital","country":"Example Country"},
              {"name":"","latitude":1,"longitude":2},
              {"name":"Nowhere"}
            ]}
        """))
        assertEquals(2, places.size)
        assertEquals(WeatherPlace("Sample City", 10.0, 20.0, "Sample City · Sample Region · Example Country"), places[0])
        assertEquals("Capital · Example Country", places[1].label)
        // 查不到时 Open-Meteo 不给 results 字段
        assertEquals(emptyList<WeatherPlace>(), OpenMeteo.parsePlaces(json("""{"generationtime_ms":0.5}""")))
    }

    @Test
    fun `forecast picks the reminder hour`() {
        val root = json("""
            {"hourly":{
              "time":["2026-11-18T21:00","2026-11-18T22:00","2026-11-18T23:00"],
              "weather_code":[3,61,95],
              "temperature_2m":[13.4,12.6,-0.4]
            }}
        """)
        assertEquals(WeatherNow(WeatherKind.RAIN, 13), OpenMeteo.parseForecast(root, LocalDateTime.of(2026, 11, 18, 22, 0)))
        assertEquals(WeatherNow(WeatherKind.THUNDER, 0), OpenMeteo.parseForecast(root, LocalDateTime.of(2026, 11, 18, 23, 59)))
        assertNull(OpenMeteo.parseForecast(root, LocalDateTime.of(2026, 11, 19, 1, 0)))
        assertNull(OpenMeteo.parseForecast(json("""{"error":true}"""), LocalDateTime.of(2026, 11, 18, 22, 0)))
    }

    @Test
    fun `weather round trips through its record form`() {
        for (kind in WeatherKind.entries) {
            val weather = WeatherNow(kind, -7)
            assertEquals(weather, WeatherNow.decode(weather.encode()))
        }
        assertNull(WeatherNow.decode("RAIN"))
        assertNull(WeatherNow.decode("HAIL:3"))
        assertNull(WeatherNow.decode("RAIN:warm"))
    }

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone)
    private val evening = LocalTime.of(22, 0)

    @Test
    fun `prefetch starts two hours before the reminder`() {
        val plan = RewardPrefetch.plan(at(18, 12), evening)
        assertEquals(at(18, 20, 0), plan.at)
        assertEquals(at(18, 22, 0), plan.reminder)
        assertEquals(at(18, 12).toLocalDate(), plan.day)
    }

    @Test
    fun `prefetch inside the lead time starts in a minute`() {
        val plan = RewardPrefetch.plan(at(18, 21), evening)
        assertEquals(at(18, 21, 1), plan.at)
        assertEquals(at(18, 22, 0), plan.reminder)
    }

    @Test
    fun `prefetch after the reminder goes to tomorrow`() {
        val plan = RewardPrefetch.plan(at(18, 23), evening)
        assertEquals(at(19, 20, 0), plan.at)
        assertEquals(at(19, 0).toLocalDate(), plan.day)
    }

    @Test
    fun `after a prefetch the next one is the following night`() {
        // 20:30 刚画完今晚那张，从今晚的提醒时刻往后排
        val plan = RewardPrefetch.plan(at(18, 20, 30), evening, after = at(18, 22, 0))
        assertEquals(at(19, 20, 0), plan.at)
        assertEquals(at(19, 0).toLocalDate(), plan.day)
    }

    @Test
    fun `a past midnight reminder belongs to the evening before`() {
        val plan = RewardPrefetch.plan(at(18, 12), LocalTime.of(1, 0))
        assertEquals(at(18, 23), plan.at)
        assertEquals(at(19, 1), plan.reminder)
        // 凌晨 1 点的打卡算 18 号那天的
        assertEquals(at(18, 0).toLocalDate(), plan.day)
    }
}
