package com.simplechat.app.medication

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
              {"name":"杭州","latitude":30.29,"longitude":120.16,"admin1":"浙江","country":"中国"},
              {"name":"北京","latitude":39.9,"longitude":116.4,"admin1":"北京","country":"中国"},
              {"name":"","latitude":1,"longitude":2},
              {"name":"Nowhere"}
            ]}
        """))
        assertEquals(2, places.size)
        assertEquals(WeatherPlace("杭州", 30.29, 120.16, "杭州 · 浙江 · 中国"), places[0])
        assertEquals("北京 · 中国", places[1].label)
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
        assertEquals(WeatherNow(WeatherKind.RAIN, 13), OpenMeteo.parseForecast(root, LocalDateTime.of(2026, 11, 18, 22, 12)))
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
    private val evening = MedicationState(enabled = true, reminderTime = LocalTime.of(22, 12))

    @Test
    fun `completed day prepares the next reward at three regardless of reminder time`() {
        val day = at(18, 12).toLocalDate()
        val records = mapOf(day to MedicationRecord(1L, "check.jpg"))
        for (state in listOf(evening, evening.copy(anytime = true), evening.copy(reminderTime = LocalTime.of(1, 0)))) {
            val plan = RewardPrefetch.plan(at(18, 23), state.copy(records = records))
            assertEquals(at(19, 3), plan.at)
            assertEquals(day.plusDays(1), plan.day)
        }
    }

    @Test
    fun `restart after preparation time catches up for the current day before check-in`() {
        val plan = RewardPrefetch.plan(at(18, 12), evening)
        assertEquals(at(18, 12, 1), plan.at)
        assertEquals(at(18, 12).toLocalDate(), plan.day)
        assertEquals(at(18, 3), RewardPrefetch.plan(at(18, 3), evening).at)
    }

    @Test
    fun `after dispatch or with an existing image the next preparation is tomorrow`() {
        val plan = RewardPrefetch.plan(at(18, 3, 8), evening, prepared = true)
        assertEquals(at(19, 3), plan.at)
        assertEquals(at(19, 0).toLocalDate(), plan.day)
    }

    @Test
    fun `expired morning check-in waits until the next day without preparing tomorrow on page open`() {
        val morning = evening.copy(reminderTime = LocalTime.of(8, 0), graceHours = 2)
        val now = at(18, 14)
        val visible = morning.todayDose(now)
        assertEquals(now.toLocalDate(), visible.day)
        assertTrue(visible.expired)
        assertFalse(visible.open)
        assertEquals(at(19, 3), RewardPrefetch.plan(now, morning).at)
    }

    @Test
    fun `after midnight the reward still belongs to the previous day until three`() {
        val early = evening.copy(reminderTime = LocalTime.of(1, 0))
        val plan = RewardPrefetch.plan(at(19, 0, 30), early)
        assertEquals(at(19, 0, 31), plan.at)
        assertEquals(at(18, 12).toLocalDate(), plan.day)
        assertEquals(at(19, 3), RewardPrefetch.plan(at(19, 1, 20), early, prepared = true).at)
        val tooLate = RewardPrefetch.plan(at(19, 2, 59), early)
        assertEquals(at(19, 3), tooLate.at)
        assertEquals(at(19, 0).toLocalDate(), tooLate.day)
        assertEquals(at(19, 12).toLocalDate(), RewardPrefetch.plan(at(19, 3), early).day)
    }
}
