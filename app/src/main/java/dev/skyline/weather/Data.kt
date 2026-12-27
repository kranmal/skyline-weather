package dev.skyline.weather

import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import androidx.core.util.Consumer
import kotlin.coroutines.resume

const val HERE = "here"

@Serializable
data class Place(
    val id: String, val name: String, val region: String, val lat: Double, val lon: Double,
    /** For "My location": the town it's in, once known. */
    val near: String? = null,
) {
    val label: String get() = near ?: name

    /** The town only still applies if the position is the same to within about 1 km. */
    fun movedTo(lat: Double, lon: Double): Place = copy(lat = lat, lon = lon).let { if (it.airKey == airKey) it else it.copy(near = null, region = "") }
}

@Serializable
data class Saved(val places: List<Place> = emptyList(), val selectedId: String? = null, val warningAlerts: Boolean = false,
    val quakeAlerts: Boolean = false, val quakeMag: Double = 3.0, val quakeKm: Int = 200, val mood: Mood = Mood.RUDE,
)

@Serializable
private data class SearchDto(val results: List<SearchHit> = emptyList())

@Serializable
private data class SearchHit(val id: Long, val name: String, val latitude: Double, val longitude: Double, val country: String? = null, val admin1: String? = null, val admin2: String? = null)

val json = Json { ignoreUnknownKeys = true }

fun forecastUrl(p: Place): String =
    // Two decimals is about 1 km: enough for weather without sending an exact position.
    "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f".format(Locale.ROOT, p.lat, p.lon) +
        "&timezone=auto&wind_speed_unit=mph&forecast_days=7&forecast_hours=49&forecast_minutely_15=24" +
        "&current=temperature_2m,apparent_temperature,weather_code,wind_gusts_10m,wind_direction_10m,relative_humidity_2m,pressure_msl" +
        "&minutely_15=precipitation" +
        "&hourly=temperature_2m,precipitation,weather_code,wind_gusts_10m,cloud_cover,is_day" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,sunrise,sunset"

suspend fun httpGet(url: String): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 10_000
    c.readTimeout = 15_000
    try {
        if (c.responseCode == 204) return@withContext "" // success with nothing to report
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        c.inputStream.bufferedReader().readText()
    } finally {
        c.disconnect()
    }
}

fun interface WarningSource { suspend fun warnings(nowMs: Long): WarningFeed }
class UkWarnings : WarningSource { override suspend fun warnings(nowMs: Long) = parseWarnings(httpGet(WARNINGS_URL), nowMs) }

fun interface RadarSource { suspend fun radar(nowMs: Long): Radar }
class RainViewer : RadarSource { override suspend fun radar(nowMs: Long) = parseRadar(httpGet(RADAR_URL), nowMs) }

interface WeatherSource {
    suspend fun forecast(place: Place): ForecastDto
    suspend fun search(query: String): List<Place>
}

class OpenMeteo : WeatherSource {
    override suspend fun forecast(place: Place): ForecastDto = json.decodeFromString(httpGet(forecastUrl(place)))

    override suspend fun search(query: String): List<Place> {
        val q = URLEncoder.encode(query, "UTF-8")
        val body = httpGet("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=10&language=en")
        return json.decodeFromString<SearchDto>(body).results.map {
            Place(it.id.toString(), it.name, listOfNotNull(it.admin2, it.admin1, it.country).distinct().joinToString(", "), it.latitude, it.longitude)
        }
    }

}

internal val fileLock = Mutex()

/** Small JSON files, written atomically. A damaged file counts as missing. */
class Store(private val dir: File) {
    /** The app and the background check share these files, so they take turns. */
    private suspend fun <T> locked(work: () -> T): T = withContext(Dispatchers.IO) { fileLock.withLock { work() } }

    suspend fun saved(): Saved = read("places.json") ?: Saved()
    suspend fun save(s: Saved) = write("places.json", json.encodeToString(s))
    suspend fun forecast(placeId: String): CachedForecast? = read("forecast-$placeId.json")
    suspend fun saveForecast(placeId: String, f: CachedForecast) = write("forecast-$placeId.json", json.encodeToString(f))
    suspend fun deleteForecast(placeId: String) = locked { File(dir, "forecast-$placeId.json").delete() }

    suspend fun air(): CachedAir? = read("air.json")
    suspend fun saveAir(a: CachedAir) = write("air.json", json.encodeToString(a))
    suspend fun deleteAir() = locked { File(dir, "air.json").delete() }
    suspend fun logbook(): List<LogEntry> = read("logbook.json") ?: emptyList()
    suspend fun saveLogbook(l: List<LogEntry>) = write("logbook.json", json.encodeToString(l))

    suspend fun warnings(): WarningFeed? = read("warnings.json")
    suspend fun saveWarnings(f: WarningFeed) = write("warnings.json", json.encodeToString(f))
    suspend fun quakes(): QuakeFeed? = read("quakes.json")
    suspend fun saveQuakes(f: QuakeFeed) = write("quakes.json", json.encodeToString(f))
    suspend fun seenQuakes(): List<SeenQuake> = read("quakes-seen.json") ?: emptyList()
    suspend fun saveSeenQuakes(s: List<SeenQuake>) = write("quakes-seen.json", json.encodeToString(s))
    suspend fun seen(): List<Seen> = read("warnings-seen.json") ?: emptyList()
    suspend fun saveSeen(s: List<Seen>) = write("warnings-seen.json", json.encodeToString(s))

    private suspend inline fun <reified T> read(name: String): T? = locked {
        try {
            json.decodeFromString<T>(File(dir, name).readText())
        } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
    }

    private suspend fun write(name: String, text: String) = locked {
        // Finish a temporary copy first, so a crash part-way leaves the old file intact.
        val temp = File(dir, "$name.new")
        FileOutputStream(temp).use {
            it.write(text.encodeToByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        Unit
    }
}
/** [country] is null in the UK. */
data class Named(val town: String, val country: String?)

fun interface PlaceNamer { suspend fun name(lat: Double, lon: Double): Named? }

/** Android's own place lookup, which most phones get from Google. It's given a position rounded to about 1 km. */
class PhoneNamer(private val context: Context) : PlaceNamer {
    override suspend fun name(lat: Double, lon: Double): Named? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.UK)
        val (a, b) = listOf(lat, lon).map { Math.round(it * 100) / 100.0 }
        val found = withTimeoutOrNull(10_000) {
            if (Build.VERSION.SDK_INT >= 33) suspendCancellableCoroutine<Address?> { cont ->
                geocoder.getFromLocation(a, b, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) { if (cont.isActive) cont.resume(addresses.firstOrNull()) }
                    override fun onError(message: String?) { if (cont.isActive) cont.resume(null) }
                })
            } else withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                try { geocoder.getFromLocation(a, b, 1)?.firstOrNull() } catch (_: IOException) { null }
            }
        } ?: return null
        val town = found.locality ?: found.subLocality ?: found.subAdminArea ?: found.adminArea ?: return null
        return Named(town, if (found.countryCode == "GB") null else found.countryName ?: found.countryCode)
    }
}

fun interface Locator {
    /** Null when location is off or no fix arrives in time. Call only once permission is granted. */
    suspend fun locate(): Pair<Double, Double>?
}

class PhoneLocator(private val context: Context) : Locator {
    @SuppressLint("MissingPermission")
    override suspend fun locate(): Pair<Double, Double>? {
        val lm = context.getSystemService(LocationManager::class.java)
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        return try {
            val provider = wanted.firstOrNull { it in lm.allProviders && lm.isProviderEnabled(it) }
            val fix = provider?.let {
                withTimeoutOrNull(15_000) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        LocationManagerCompat.getCurrentLocation(
                            lm, it, null as android.os.CancellationSignal?, ContextCompat.getMainExecutor(context),
                            Consumer { loc: Location? -> if (cont.isActive) cont.resume(loc) },
                        )
                    }
                } ?: lm.getLastKnownLocation(it)
            }
            fix?.let { it.latitude to it.longitude }
        } catch (_: SecurityException) { null }
    }
}
