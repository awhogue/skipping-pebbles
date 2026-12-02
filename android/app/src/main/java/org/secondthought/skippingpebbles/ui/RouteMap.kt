package org.secondthought.skippingpebbles.ui

import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.secondthought.skippingpebbles.data.TrackPoint

/** OpenFreeMap: free OSM vector tiles, no API key. */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/fiord"

/** Shown until tiles draw; matches the app background instead of MapLibre's beige. */
private val MAP_LOADING_COLOR = Color.rgb(0x1E, 0x21, 0x24)

@Composable
fun RouteMap(points: List<TrackPoint>, modifier: Modifier = Modifier, interactive: Boolean = true) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            // TextureView renders inside the normal view hierarchy, so it survives
            // lock-screen / background transitions and scrolling parents better
            // than the default SurfaceView.
            .textureMode(true)
            .foregroundLoadColor(MAP_LOADING_COLOR)
        MapView(context, options).apply { onCreate(null) }
    }

    DisposableEffect(lifecycle, mapView) {
        // addObserver replays every event up to the current state, so this alone
        // brings the map to STARTED/RESUMED. Track what was delivered so dispose
        // unwinds exactly that, never double-starting or double-stopping.
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!started) { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> if (!resumed) { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> if (resumed) { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> if (started) { mapView.onStop(); started = false }
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    AndroidView(factory = { mapView.also { setupRoute(it, points, interactive) } }, modifier = modifier)
}

private fun setupRoute(view: MapView, points: List<TrackPoint>, interactive: Boolean) {
        view.getMapAsync { map ->
            // A static preview inside a scrolling screen; the full-screen view pans and zooms.
            map.uiSettings.setAllGesturesEnabled(interactive)
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isTiltGesturesEnabled = false
            map.setStyle(Style.Builder().fromUri(STYLE_URL)) { style ->
                if (points.isEmpty()) return@setStyle
                val coords = points.map { Point.fromLngLat(it.lon, it.lat) }
                style.addSource(GeoJsonSource("route", Feature.fromGeometry(LineString.fromLngLats(coords))))
                style.addLayer(
                    LineLayer("route-casing", "route").withProperties(
                        lineColor(Color.WHITE), lineWidth(7f),
                        lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
                    )
                )
                style.addLayer(
                    LineLayer("route-line", "route").withProperties(
                        lineColor(Color.rgb(0x2A, 0xA8, 0xF2)), lineWidth(5f),
                        lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
                    )
                )
                fun marker(id: String, p: Point, color: Int) {
                    style.addSource(GeoJsonSource(id, FeatureCollection.fromFeature(Feature.fromGeometry(p))))
                    style.addLayer(
                        CircleLayer("$id-layer", id).withProperties(
                            circleRadius(6f), circleColor(color),
                            circleStrokeColor(Color.BLACK), circleStrokeWidth(1.5f),
                        )
                    )
                }
                marker("start", coords.first(), Color.rgb(0x2E, 0xCC, 0x71))
                marker("end", coords.last(), Color.rgb(0xE5, 0x39, 0x35))

                if (points.size == 1) {
                    map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(points[0].lat, points[0].lon), 15.0))
                } else {
                    val b = LatLngBounds.Builder()
                    points.forEach { b.include(LatLng(it.lat, it.lon)) }
                    val d = view.resources.displayMetrics.density
                    // Extra top padding clears the status bar and app bar.
                    map.moveCamera(CameraUpdateFactory.newLatLngBounds(b.build(), (32 * d).toInt(), (110 * d).toInt(), (32 * d).toInt(), (40 * d).toInt()))
                }
            }
        }
    }
