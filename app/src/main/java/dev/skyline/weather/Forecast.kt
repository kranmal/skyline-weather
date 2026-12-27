package dev.skyline.weather

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Open-Meteo's response, stored as received so the cache never depends on our own model. */
@Serializable
data class ForecastDto(
    @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int,
    val current: CurrentDto,
    @SerialName("minutely_15") val quarterHours: QuarterDto,
    val hourly: HourlyDto,
    val daily: DailyDto,
)

@Serializable
data class CurrentDto(
    @SerialName("temperature_2m") val temp: Double,
    @SerialName("apparent_temperature") val feels: Double,
    @SerialName("weather_code") val code: Int,
    @SerialName("wind_gusts_10m") val gust: Double,
    @SerialName("wind_direction_10m") val direction: Double,
    // Absent from forecasts saved by version 0.3 and earlier.
    @SerialName("relative_humidity_2m") val humidity: Double? = null,
    @SerialName("pressure_msl") val pressure: Double? = null,
)

@Serializable
data class QuarterDto(val time: List<String>, val precipitation: List<Double?>)

@Serializable
data class HourlyDto(
    val time: List<String>,
    @SerialName("temperature_2m") val temp: List<Double?>,
    val precipitation: List<Double?>,
    @SerialName("weather_code") val code: List<Int?>,
    @SerialName("wind_gusts_10m") val gust: List<Double?>,
    @SerialName("cloud_cover") val cloud: List<Int?>,
    @SerialName("is_day") val isDay: List<Int?>,
)

@Serializable
data class DailyDto(
    val time: List<String>,
    @SerialName("weather_code") val code: List<Int?>,
    @SerialName("temperature_2m_max") val high: List<Double?>,
    @SerialName("temperature_2m_min") val low: List<Double?>,
    @SerialName("precipitation_sum") val rain: List<Double?>,
    val sunrise: List<String>,
    val sunset: List<String>,
)

@Serializable
data class CachedForecast(val fetchedAt: Long, val data: ForecastDto)

data class RainStep(val start: LocalDateTime, val mm: Double)
data class Hour(val time: LocalDateTime, val temp: Double, val rainMm: Double, val code: Int, val gust: Double, val cloud: Int, val isDay: Boolean)
data class Day(val date: LocalDate, val code: Int, val low: Double, val high: Double, val rainMm: Double, val sunrise: LocalDateTime, val sunset: LocalDateTime)

data class Forecast(
    val now: LocalDateTime,
    val updated: LocalDateTime,
    val temp: Double,
    /** Null once the reading is too old to describe "now"; [temp] then comes from the hourly forecast. */
    val feels: Double?,
    val gust: Double,
    val windFrom: String?,
    val code: Int,
    val rain: List<RainStep>,
    val hours: List<Hour>,
    val days: List<Day>,
    val humidity: Double? = null,
    val pressure: Double? = null,
)

private const val CURRENT_VALID_MS = 90 * 60_000L

/** Returns what is still true at [nowMs], or null if the cached data has run out. */
fun CachedForecast.at(nowMs: Long): Forecast? {
    val zone = ZoneOffset.ofTotalSeconds(data.utcOffsetSeconds)
    val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone)

    // Rain and gust values cover the period BEFORE their timestamp, so each hour takes the next entry's.
    val h = data.hourly
    val hours = (0 until h.time.size - 1).mapNotNull { i ->
        Hour(
            time = LocalDateTime.parse(h.time[i]),
            temp = h.temp[i] ?: return@mapNotNull null,
            rainMm = h.precipitation[i + 1] ?: 0.0,
            code = h.code[i] ?: return@mapNotNull null,
            gust = h.gust[i + 1] ?: return@mapNotNull null,
            cloud = h.cloud[i] ?: return@mapNotNull null,
            isDay = h.isDay[i] == 1,
        )
    }.filter { it.time.plusHours(1) > now }
    val first = hours.firstOrNull() ?: return null

    val q = data.quarterHours
    val rain = q.time.indices.mapNotNull { i ->
        q.precipitation[i]?.let { RainStep(LocalDateTime.parse(q.time[i]).minusMinutes(15), it) }
    }.filter { it.start.plusMinutes(15) > now }.take(8)

    val d = data.daily
    val days = d.time.indices.mapNotNull { i ->
        Day(
            LocalDate.parse(d.time[i]), d.code[i] ?: return@mapNotNull null,
            d.low[i] ?: return@mapNotNull null, d.high[i] ?: return@mapNotNull null, d.rain[i] ?: 0.0,
            LocalDateTime.parse(d.sunrise[i]), LocalDateTime.parse(d.sunset[i]),
        )
    }.filter { it.date >= now.toLocalDate() }

    val fresh = nowMs - fetchedAt < CURRENT_VALID_MS
    val c = data.current
    return Forecast(
        now = now,
        updated = LocalDateTime.ofInstant(Instant.ofEpochMilli(fetchedAt), zone),
        temp = if (fresh) c.temp else first.temp,
        feels = if (fresh) c.feels else null,
        gust = if (fresh) c.gust else first.gust,
        windFrom = if (fresh) compass(c.direction) else null,
        code = if (fresh) c.code else first.code,
        rain = rain, hours = hours, days = days, humidity = c.humidity.takeIf { fresh }, pressure = c.pressure.takeIf { fresh },
    )
}

fun compass(degrees: Double): String =
    listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[
        Math.floorMod(Math.round(degrees / 45).toInt(), 8)
    ]
