package dev.skyline.weather

import android.graphics.Color as AndroidColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.serialization.Serializable
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.expressions.Expression
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

const val RADAR_URL = "https://api.rainviewer.com/public/weather-maps.json"
private const val MAP_STYLE = "https://tiles.openfreemap.org/styles/positron"

@Serializable private data class RadarDto(val host: String, val radar: PastDto)
@Serializable private data class PastDto(val past: List<FrameDto>)
@Serializable private data class FrameDto(val time: Long, val path: String)

data class RadarFrame(val timeMs: Long, val tiles: String)
data class Radar(val fetchedAt: Long, val frames: List<RadarFrame>)

fun parseRadar(text: String, fetchedAt: Long): Radar {
    val dto = json.decodeFromString<RadarDto>(text)
    require(dto.host.startsWith("https://"))
    // 512 px tiles, colour scheme 2 (the only one still offered), smoothed, snow shown separately.
    return Radar(fetchedAt, dto.radar.past.sortedBy { it.time }.map { RadarFrame(it.time * 1000, "${dto.host}${it.path}/512/{z}/{x}/{y}/2/1_1.png") })
}

@Composable
fun RadarMap(place: Place, frame: RadarFrame?, quakes: List<Quake>, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var style by remember { mutableStateOf<Style?>(null) }
    val view = remember {
        MapLibre.getInstance(context)
        // Texture mode lets Compose clip and layer the map like any other element.
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply {
            onCreate(null)
            getMapAsync { map ->
                map.cameraPosition = CameraPosition.Builder().target(LatLng(place.lat, place.lon)).zoom(6.0).build()
                map.uiSettings.isRotateGesturesEnabled = false
                map.uiSettings.isTiltGesturesEnabled = false
                map.setMaxZoomPreference(10.0)
                map.setStyle(Style.Builder().fromUri(MAP_STYLE)) {
                    it.addSource(GeoJsonSource("quakes", FeatureCollection.fromFeatures(emptyList<Feature>())))
                    it.addLayer(CircleLayer("quakes", "quakes").withProperties(
                        PropertyFactory.circleRadius(Expression.interpolate(Expression.linear(), Expression.get("mag"), Expression.stop(1f, 5f), Expression.stop(5f, 14f), Expression.stop(8f, 30f))),
                        PropertyFactory.circleColor(AndroidColor.rgb(217, 58, 38)), PropertyFactory.circleOpacity(0.35f),
                        PropertyFactory.circleStrokeWidth(2f), PropertyFactory.circleStrokeColor(AndroidColor.rgb(217, 58, 38)),
                    ))
                    it.addSource(GeoJsonSource("place", Point.fromLngLat(place.lon, place.lat)))
                    it.addLayer(CircleLayer("place", "place").withProperties(
                        PropertyFactory.circleRadius(7f), PropertyFactory.circleColor(AndroidColor.rgb(19, 35, 46)),
                        PropertyFactory.circleStrokeWidth(3f), PropertyFactory.circleStrokeColor(AndroidColor.WHITE),
                    ))
                    style = it
                }
            }
        }
    }
    DisposableEffect(lifecycle, view) {
        // Adding an observer replays the events up to the current state, so start and resume arrive here.
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { view.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { view.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            style = null
            if (resumed) view.onPause()
            if (started) view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(style, frame) {
        val s = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        // Frames load only when shown, which keeps well under RainViewer's 100 requests a minute.
        if (frame != null && s.getLayer("radar${frame.timeMs}") == null) {
            val id = "radar${frame.timeMs}"
            s.addSource(RasterSource(id, TileSet("2.2.0", frame.tiles).apply { setMinZoom(0f); setMaxZoom(7f) }, 512))
            val layer = RasterLayer(id, id).withProperties(PropertyFactory.rasterOpacity(0.75f))
            val labels = s.layers.firstOrNull { it is SymbolLayer }?.id
            if (labels != null) s.addLayerBelow(layer, labels) else s.addLayerBelow(layer, "quakes")
        }
        s.layers.filterIsInstance<RasterLayer>().filter { it.id.startsWith("radar") }.forEach {
            it.setProperties(PropertyFactory.visibility(if (it.id == "radar${frame?.timeMs}") Property.VISIBLE else Property.NONE))
        }
    }
    LaunchedEffect(style, quakes) {
        val source = style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("quakes") ?: return@LaunchedEffect
        source.setGeoJson(FeatureCollection.fromFeatures(quakes.map {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply { addNumberProperty("mag", it.mag) }
        }))
    }
    AndroidView({ view }, modifier)
}
