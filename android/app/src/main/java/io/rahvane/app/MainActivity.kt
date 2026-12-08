package io.rahvane.app

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class MainActivity : ComponentActivity() {
    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var mapReady by mutableStateOf(false)
    private var pickPoint: ((Coordinate) -> Unit)? = null
    private var gpsResult by mutableStateOf<Coordinate?>(null)
    private var gpsStatus by mutableStateOf("")
    private var locationRequest: CancellationSignal? = null
    private val gpsPreview = ForegroundSession<Location?>()
    private val navigationSession = NavigationSession()
    private val routeOperations = RouteOperationGate()
    private var navigation by mutableStateOf(navigationSession.snapshot)
    private val previewActive get() = navigation.phase == NavigationPhase.RUNNING
    private val progressEstimate get() = navigation.progress
    private val pendingReroute get() = navigation.pending
    private var previewStatus by mutableStateOf("")

    private fun publishNavigation() {
        navigation = navigationSession.snapshot
        updateLiveVoice()
    }
    private var previewFreshUntilNs by mutableLongStateOf(0L)
    private var activityResumed = false
    private var transferPause: AtomicBoolean? = null
    private var speechPreview: SpeechPreview? = null
    private var speechStatus by mutableStateOf("")
    private var nightMode by mutableStateOf(false)
    private val liveVoice = LiveVoiceGuide()
    private var liveSpeaker: SpeechPreview? = null
    private var activeCue: LiveCue? = null
    private var liveVoiceEnabled by mutableStateOf(false)
    private var liveVoiceVolume by mutableFloatStateOf(0.8f)
    private var liveVoiceStatus by mutableStateOf("")

    private fun stopLiveVoice() {
        liveSpeaker?.stop()
        liveSpeaker = null
        activeCue = null
        liveVoice.clearEvidence()
        liveVoiceStatus = ""
    }

    private fun updateLiveVoice() {
        if (!BuildConfig.VOICE_PREVIEW || !activityResumed || !liveVoiceEnabled || liveVoiceVolume <= 0f) {
            stopLiveVoice()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val previous = activeCue
        if (previous != null && !liveVoice.current(previous, navigation, now)) {
            liveSpeaker?.stop()
            liveSpeaker = null
            activeCue = null
            liveVoiceStatus = ""
        }
        val cue = liveVoice.next(navigation, now) ?: return
        liveSpeaker?.stop()
        activeCue = cue
        liveVoiceStatus = cue.text
        liveSpeaker = SpeechPreview(this).also { speaker ->
            speaker.play(cue.text, liveVoiceVolume, eligible = {
                activityResumed && liveVoiceEnabled && activeCue === cue &&
                    liveVoice.current(cue, navigation, SystemClock.elapsedRealtime())
            }) { status ->
                if (activeCue === cue) liveVoiceStatus = cue.text + "\n" + status
            }
        }
    }


    private fun stopSpeechPreview() {
        speechPreview?.stop()
        speechPreview = null
        speechStatus = ""
    }

    private fun playSpeechPreview(text: String) {
        if (!BuildConfig.VOICE_PREVIEW || !activityResumed) return
        stopSpeechPreview()
        speechPreview = SpeechPreview(this).also { preview ->
            preview.play(text) { speechStatus = it }
        }
    }
    private val previewPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        previewStatus = if (hasPreciseLocation()) "مجوز داده شد؛ برای شروع دوباره دکمه را بزنید."
            else "این پیش‌نمایش به مجوز موقعیت دقیق نیاز دارد."
    }
    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { if (hasLocationPermission()) locate() else gpsStatus = "مجوز موقعیت داده نشد." }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nightMode = getPreferences(MODE_PRIVATE).getBoolean("night-mode", false)
        MapLibre.getInstance(this)
        mapView = MapView(this)
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { ready ->
            map = ready
            ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(36.845, 54.435), 13.0))
            ready.addOnMapClickListener {
                val callback = pickPoint
                if (callback == null) false else {
                    callback(Coordinate(it.latitude, ((it.longitude + 180) % 360 + 360) % 360 - 180))
                    true
                }
            }
            ready.setStyle(Style.Builder().fromJson(
                """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#e9eee7"}}]}"""
            )) { loaded ->
                style = loaded
                loaded.addSource(GeoJsonSource("roads", emptyFeatures()))
                loaded.addLayer(LineLayer("roads", "roads").withProperties(lineColor("#B6C7BB"), lineWidth(2.8f)))
                for ((id, color) in listOf("alternates" to "#718aaa", "selected" to "#196b50")) {
                    loaded.addSource(GeoJsonSource(id, emptyFeatures()))
                    loaded.addLayer(LineLayer(id, id).withProperties(
                        lineColor(color), lineWidth(if (id == "selected") 6f else 4f),
                        lineCap("round"), lineJoin("round")
                    ))
                }
                for ((id, color) in listOf("origin" to "#196b50", "destination" to "#a94939")) {
                    loaded.addSource(GeoJsonSource(id, emptyFeatures()))
                    loaded.addLayer(CircleLayer(id, id).withProperties(
                        circleColor(color), circleRadius(7f), circleStrokeWidth(2f), circleStrokeColor("#ffffff")
                    ))
                }
                mapReady = true
            }
        }
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = if (nightMode) PlannerNightColors else PlannerColors) {
                    Planner()
                }
            }
        }
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasPreciseLocation() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun isMock(location: Location): Boolean =
        if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider

    private fun startGpsPreview(route: Route, batterySaver: Boolean, autoReroute: Boolean, roads: RoadAmbiguityIndex?) {
        val shape = route.geometry
        if (!BuildConfig.GPS_PREVIEW || !activityResumed || gpsPreview.isActive) return
        stopSpeechPreview()
        if (!hasPreciseLocation()) {
            previewPermission.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            ))
            return
        }
        val manager = getSystemService(LocationManager::class.java)
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            previewStatus = "GPS خاموش است."
            return
        }
        locationRequest?.cancel()
        locationRequest = null
        if (shape.size !in 2..20_000) {
            previewStatus = "خط این مسیر برای پایش آزمایشی مناسب نیست."
            return
        }
        try {
            val now = SystemClock.elapsedRealtime()
            if (!navigationSession.resume(route, now)) {
                navigationSession.start(route, now, autoReroute, roads)
            }
            publishNavigation()
        } catch (_: IllegalArgumentException) {
            stopGpsPreview()
            previewStatus = "مسیر برای پایش آزمایشی معتبر نیست."
            return
        }
        previewStatus = "در انتظار نمونهٔ تازه GPS"
        try {
            gpsPreview.start(register = { accept ->
                val callback = object : LocationListener {
                    override fun onLocationChanged(location: Location) = accept(location)
                    override fun onProviderDisabled(provider: String) {
                        if (provider == LocationManager.GPS_PROVIDER) accept(null)
                    }
                }
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, gpsIntervalMs(batterySaver),
                    gpsDistanceM(batterySaver), mainExecutor, callback)
                val unregister: () -> Unit = { manager.removeUpdates(callback) }
                unregister
            }) { location ->
                if (location == null || !hasPreciseLocation()) {
                    stopGpsPreview()
                    previewStatus = "GPS یا مجوز موقعیت در دسترس نیست."
                } else {
                    val nowNs = SystemClock.elapsedRealtimeNanos()
                    val deadline = if (activityResumed && !isMock(location) && location.hasAccuracy() &&
                        location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0
                    ) previewFixDeadlineNs(location.elapsedRealtimeNanos, nowNs, location.accuracy) else null
                    previewFreshUntilNs = deadline ?: 0L
                    if (deadline == null) {
                        navigationSession.invalidate()
                        publishNavigation()
                        previewStatus = "نمونه برای پایش قابل استفاده نیست."
                    } else {
                        val sample = GpsFix(Coordinate(location.latitude, location.longitude),
                            location.accuracy.toDouble(), location.elapsedRealtimeNanos / 1_000_000L)
                        val nowMs = nowNs / 1_000_000L
                        navigationSession.update(sample, nowMs)
                        publishNavigation()
                        if (navigation.phase == NavigationPhase.ARRIVED) {
                            gpsPreview.stop()
                            previewFreshUntilNs = 0L
                            previewStatus = "نزدیک پایان خط مسیر هستید؛ رسیدن به مقصد را خودتان بررسی کنید."
                        } else {
                            previewStatus = when (navigation.status) {
                                RouteStatus.NEAR_ROUTE -> "نزدیک خط مسیر؛ خیابان تأیید نشده."
                                RouteStatus.UNCERTAIN -> "موقعیت نسبت به مسیر نامطمئن است."
                                RouteStatus.OFF_ROUTE -> "احتمال فاصله گرفتن از خط مسیر."
                            }
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
            stopGpsPreview()
            previewStatus = "مجوز GPS در دسترس نیست."
        } catch (_: IllegalArgumentException) {
            stopGpsPreview()
            previewStatus = "GPS در دسترس نیست."
        }
    }

    private fun stopGpsPreview() {
        stopLiveVoice()
        liveVoice.reset()
        liveVoiceEnabled = false
        liveVoiceStatus = ""
        stopSpeechPreview()
        gpsPreview.stop()
        navigationSession.stop()
        publishNavigation()
        previewStatus = ""
        previewFreshUntilNs = 0L
    }

    private fun pauseGpsPreview() {
        stopSpeechPreview()
        gpsPreview.stop()
        navigationSession.pause()
        publishNavigation()
        previewFreshUntilNs = 0L
        previewStatus = "پایش متوقف موقت است؛ موقعیت ثبت نمی‌شود."
    }

    private fun requestLocation() {
        stopSpeechPreview()
        stopGpsPreview()
        if (hasLocationPermission()) locate() else permissions.launch(arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        ))
    }

    private fun locate() {
        locationRequest?.cancel()
        gpsStatus = "در حال دریافت موقعیت…"
        val manager = getSystemService(LocationManager::class.java)
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val provider = when {
            fine && manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        }
        if (provider == null) { gpsStatus = "موقعیت‌یابی در دسترس نیست."; return }
        val signal = CancellationSignal()
        locationRequest = signal
        try {
            manager.getCurrentLocation(provider, signal, mainExecutor) { location: Location? ->
                if (locationRequest !== signal) return@getCurrentLocation
                locationRequest = null
                val point = location?.takeIf { it.hasAccuracy() }?.let {
                    originFromFix(it.latitude, it.longitude, it.accuracy,
                        it.elapsedRealtimeNanos, SystemClock.elapsedRealtimeNanos())
                }
                if (point == null || location == null) {
                    gpsStatus = "موقعیت تازه با دقت کافی دریافت نشد."
                } else {
                    gpsResult = point
                    gpsStatus = "دقت تقریبی: " + location.accuracy.toInt() + " متر"
                }
            }
        } catch (_: SecurityException) {
            locationRequest = null
            gpsStatus = "دسترسی به موقعیت ممکن نیست."
        } catch (_: IllegalArgumentException) {
            locationRequest = null
            gpsStatus = "موقعیت‌یابی در دسترس نیست."
        }
    }

    private fun emptyFeatures() = JSONObject().put("type", "FeatureCollection")
        .put("features", JSONArray()).toString()

    private fun updateMap(plan: Plan?, selected: Int, origin: Coordinate?, destination: Coordinate?) {
        val current = style ?: return
        val lines = plan?.routes.orEmpty().map { route ->
            Feature.fromGeometry(LineString.fromLngLats(route.geometry.map { Point.fromLngLat(it.lon, it.lat) }))
        }
        for ((id, features) in listOf(
            "alternates" to lines.filterIndexed { index, _ -> index != selected },
            "selected" to lines.filterIndexed { index, _ -> index == selected },
        )) {
            current.getSourceAs<GeoJsonSource>(id)?.setGeoJson(FeatureCollection.fromFeatures(features))
        }
        for ((id, point) in listOf("origin" to origin, "destination" to destination)) {
            val features = if (point == null) emptyList() else
                listOf(Feature.fromGeometry(Point.fromLngLat(point.lon, point.lat)))
            current.getSourceAs<GeoJsonSource>(id)?.setGeoJson(FeatureCollection.fromFeatures(features))
        }
    }

    private fun fit(plan: Plan) {
        val points = plan.routes.flatMap { it.geometry }.distinct()
        if (points.size < 2) return
        fitPoints(points)
    }

    private fun fitPoints(points: List<Coordinate>) {
        val density = resources.displayMetrics.density
        val camera = routeCamera(points, mapView.width / density, mapView.height / density) ?: return
        map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(camera.center.lat, camera.center.lon), camera.zoom))
    }

    private fun format(point: Coordinate) = String.format(Locale.US, "%.5f, %.5f", point.lat, point.lon)

    @Composable
    private fun Planner() {
        var useOffline by remember { mutableStateOf(BuildConfig.OFFLINE_ROUTING) }
        var regions by remember {
            mutableStateOf(runCatching { OfflinePlanner.regions(this) }.getOrDefault(emptyList()))
        }
        var catalogUrl by remember { mutableStateOf(BuildConfig.MAP_CATALOG_URL) }
        var activeRegion by remember { mutableStateOf(regions.firstOrNull()) }
        var packRevision by remember { mutableIntStateOf(0) }
        var packUrl by remember { mutableStateOf("") }
        var downloadingPack by remember { mutableStateOf(false) }
        var downloadBytes by remember { mutableLongStateOf(0L) }
        val downloadCounter = remember { AtomicLong(0L) }
        LaunchedEffect(downloadingPack) {
            while (downloadingPack) {
                downloadBytes = downloadCounter.get()
                delay(250)
            }
        }
        DisposableEffect(Unit) {
            onDispose { transferPause?.set(true) }
        }
        val offlinePlanner = remember(activeRegion, packRevision) { OfflinePlanner(this, activeRegion) }
        var base by remember { mutableStateOf(if (BuildConfig.DEBUG) "http://10.0.2.2:8000" else "") }
        var token by remember { mutableStateOf("") }
        var origin by remember { mutableStateOf(if (BuildConfig.DEBUG || BuildConfig.OFFLINE_ROUTING) "36.84000, 54.43000" else "") }
        var destination by remember { mutableStateOf(if (BuildConfig.DEBUG || BuildConfig.OFFLINE_ROUTING) "36.85000, 54.44000" else "") }
        var originName by remember { mutableStateOf("") }
        var destinationName by remember { mutableStateOf("") }
        var settingsOpen by remember { mutableStateOf(false) }
        var searchOpen by remember { mutableStateOf(false) }
        var mapPicking by remember { mutableStateOf(false) }
        var targetOrigin by remember { mutableStateOf(true) }
        var query by remember { mutableStateOf("") }
        var preferNearby by remember { mutableStateOf(false) }
        var offlineSearch by remember { mutableStateOf(false) }
        val placeCache = remember { PlaceCache(filesDir) }
        val favoriteStore = remember { FavoriteStore(filesDir) }
        var favorites by remember { mutableStateOf(emptyList<Favorite>()) }
        var favoritesOpen by remember { mutableStateOf(false) }
        var favoriteName by remember { mutableStateOf("") }
        var favoriteError by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                favorites = withContext(Dispatchers.IO) { favoriteStore.read() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { favoriteError = true }
        }
        var places by remember { mutableStateOf(emptyList<Place>()) }
        var plan by remember { mutableStateOf<Plan?>(null) }
        var viewport by remember { mutableStateOf(IntSize.Zero) }
        var roadData by remember { mutableStateOf<RoadMap?>(null) }
        val roadCache = remember { RoadCache(filesDir) }
        var ambiguityIndex by remember(roadData, useOffline) { mutableStateOf<RoadAmbiguityIndex?>(null) }
        LaunchedEffect(roadData, useOffline) {
            val roads = roadData
            if (useOffline && roads != null) {
                ambiguityIndex = withContext(Dispatchers.IO) {
                    runCatching { RoadAmbiguityIndex.fromMap(roads) }.getOrNull()
                }
            }
        }
        var showingOfflineMap by remember { mutableStateOf(false) }
        var selected by remember { mutableIntStateOf(0) }
        var busy by remember { mutableStateOf(BuildConfig.OFFLINE_ROUTING) }
        var message by remember { mutableStateOf("") }
        var messageIsError by remember { mutableStateOf(false) }
        var penalty by remember { mutableIntStateOf(0) }
        var batterySaver by remember { mutableStateOf(false) }
        var autoReroute by remember { mutableStateOf(false) }
        var hybridFallback by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val scroll = rememberScrollState()
        val coordinateStyle = LocalTextStyle.current.copy(
            textDirection = TextDirection.Ltr, textAlign = TextAlign.Left,
        )
        val resultsFocus = remember { BringIntoViewRequester() }
        LaunchedEffect(settingsOpen) { scroll.scrollTo(0) }
        LaunchedEffect(plan) {
            if (plan != null && !settingsOpen) resultsFocus.bringIntoView()
        }
        fun choose(point: Coordinate, name: String = "") {
            locationRequest?.cancel()
            locationRequest = null
            gpsStatus = ""
            if (targetOrigin) {
                origin = format(point)
                originName = name
            } else {
                destination = format(point)
                destinationName = name
            }
            targetOrigin = !targetOrigin
            mapPicking = false
            plan = null
            places = emptyList()
            message = ""
        }
        SideEffect { pickPoint = if (mapPicking && !busy) ({ point -> choose(point) }) else null }
        LaunchedEffect(gpsResult) {
            gpsResult?.let {
                origin = format(it)
                originName = "موقعیت فعلی"
                mapPicking = false
                plan = null
                targetOrigin = false
                map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lon), 15.0))
                gpsResult = null
            }
        }
        LaunchedEffect(plan, selected, origin, destination, mapReady) {
            if (mapReady) updateMap(plan, selected, parseCoordinate(origin), parseCoordinate(destination))
        }
        LaunchedEffect(nightMode, mapReady) {
            if (mapReady) {
                style?.getLayerAs<BackgroundLayer>("background")?.setProperties(
                    backgroundColor(if (nightMode) "#18251f" else "#e9eee7"))
                style?.getLayerAs<LineLayer>("roads")?.setProperties(
                    lineColor(if (nightMode) "#42594b" else "#B6C7BB"))
                style?.getLayerAs<LineLayer>("alternates")?.setProperties(
                    lineColor(if (nightMode) "#829bb8" else "#718aaa"))
                style?.getLayerAs<LineLayer>("selected")?.setProperties(
                    lineColor(if (nightMode) "#8EDABB" else "#196b50"))
            }
        }
        LaunchedEffect(roadData, mapReady) {
            if (mapReady) {
                val roads = roadData
                style?.getSourceAs<GeoJsonSource>("roads")?.setGeoJson(roads?.geojson ?: emptyFeatures())
            }
        }
        LaunchedEffect(plan, selected) {
            if (navigation.phase != NavigationPhase.IDLE &&
                navigation.route !== plan?.routes?.getOrNull(selected)) stopGpsPreview()
            stopSpeechPreview()
        }
        LaunchedEffect(previewFreshUntilNs) {
            val deadline = previewFreshUntilNs
            if (deadline > 0) {
                val remainingNs = (deadline - SystemClock.elapsedRealtimeNanos()).coerceAtLeast(0L)
                delay(remainingNs / 1_000_000L + 1L)
                if (gpsPreview.isActive && previewFreshUntilNs == deadline) {
                    navigationSession.invalidate()
                    publishNavigation()
                    previewStatus = "آخرین نمونه دیگر تازه نیست."
                    previewFreshUntilNs = 0L
                }
            }
        }
        LaunchedEffect(plan, roadData, mapReady, viewport) {
            if (!mapReady || minOf(viewport.width, viewport.height) < 96) return@LaunchedEffect
            // The native map can still have the keyboard-reduced size in the result frame.
            withFrameNanos { }
            val result = plan
            val roads = roadData
            if (result != null) {
                fit(result)
            } else if (roads != null && roads.east - roads.west < 180 &&
                roads.east > roads.west && roads.north > roads.south) {
                fitPoints(listOf(Coordinate(roads.south, roads.west), Coordinate(roads.north, roads.east)))
            }
        }

        fun launchRequest(
            action: () -> Any?, local: Boolean = false, onFinished: () -> Unit = {},
            operation: RouteOperation? = null, onSuccess: (Any?) -> Unit,
        ) {
            if (busy || (operation != null && !activityResumed)) return
            val ticket = operation?.let { routeOperations.begin(it) ?: return }
            stopGpsPreview()
            locationRequest?.cancel()
            locationRequest = null
            gpsStatus = ""
            focus.clearFocus()
            keyboard?.hide()
            busy = true
            mapPicking = false
            message = ""
            messageIsError = false
            scope.launch {
                var accepted = false
                try {
                    val result = withContext(Dispatchers.IO) { action() }
                    accepted = ticket == null || routeOperations.finish(ticket, activityResumed)
                    if (accepted) onSuccess(result)
                    else message = "محاسبه مسیر پس از خروج از صفحه نادیده گرفته شد."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!accepted && ticket != null && !routeOperations.finish(ticket, activityResumed)) return@launch
                    messageIsError = true
                    message = if (local && useOffline) "مسیر یا داده آفلاین در دسترس نیست؛ محدوده نقشه را بررسی کنید."
                    else if (local) "عملیات فایل نقشه ناموفق بود." else when ((error as? ApiFailure)?.status) {
                        401 -> "توکن دسترسی معتبر نیست."
                        429 -> "تعداد درخواست‌ها بیش از حد مجاز است."
                        503 -> "سرویس یا مسیر در دسترس نیست."
                        else -> "دریافت اطلاعات ناموفق بود. تنظیمات اتصال را بررسی کنید."
                    }
                } finally {
                    if (ticket != null) routeOperations.finish(ticket, false)
                    busy = false
                    onFinished()
                }
            }
        }
        fun applyCatalog(value: Any?) {
            @Suppress("UNCHECKED_CAST")
            val updated = value as List<OfflineRegion>
            regions = updated
            if (updated.none { it == activeRegion }) {
                activeRegion = updated.firstOrNull()
                plan = null
                roadData = null
            }
            packRevision++
            message = "کاتالوگ امضاشده تأیید شد."
        }
        val importCatalog = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && !busy && BuildConfig.OFFLINE_ROUTING) launchRequest({
                val input = requireNotNull(contentResolver.openInputStream(uri))
                OfflinePlanner.importCatalog(this@MainActivity, boundedRead(input, MAX_CATALOG_BYTES))
            }, local = true, onSuccess = ::applyCatalog)
        }
        val importPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && !busy && activeRegion != null && BuildConfig.OFFLINE_ROUTING) {
                val planner = offlinePlanner
                launchRequest({
                    val input = requireNotNull(contentResolver.openInputStream(uri))
                    planner.install(input)
                }, local = true) {
                    plan = null
                    places = emptyList()
                    packRevision++
                    message = "نسخه محلی بسته تأیید و نصب شد."
                }
            }
        }
        LaunchedEffect(pendingReroute) {
            val pending = pendingReroute ?: return@LaunchedEffect
            val (oldRoute, sample) = pending
            val endpoint = parseCoordinate(destination)
            val now = SystemClock.elapsedRealtime()
            if (!previewActive || !activityResumed || busy || !useOffline ||
                plan?.routes?.getOrNull(selected) !== oldRoute || endpoint == null ||
                !freshFix(sample, now) || activeRegion?.contains(sample.point) != true ||
                activeRegion?.contains(endpoint) != true || sample.point == endpoint) {
                navigationSession.discardReroute()
                publishNavigation()
                return@LaunchedEffect
            }
            val operation = routeOperations.begin(RouteOperation.REROUTING) ?: return@LaunchedEffect
            val ticket = navigationSession.beginReroute(pending, now)
            if (ticket == null) {
                routeOperations.finish(operation, false)
                return@LaunchedEffect
            }
            val planner = offlinePlanner
            busy = true
            messageIsError = false
            message = "در حال محاسبه مجدد مسیر آفلاین"
            publishNavigation()
            // The pending effect may be retired by the next fix; work belongs to the activity scope.
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) { planner.plan(sample.point, endpoint) }
                    val current = routeOperations.finish(operation, activityResumed)
                    val route = result.routes.singleOrNull()
                    if (current && navigationSession.finishReroute(ticket, route, endpoint, SystemClock.elapsedRealtime())) {
                        origin = format(sample.point)
                        originName = "موقعیت هنگام محاسبه مجدد"
                        plan = result
                        selected = 0
                        message = "مسیر آفلاین به‌روزرسانی شد؛ پایش ادامه دارد."
                    } else if (current) {
                        messageIsError = true
                        message = "مسیر جدید با موقعیت فعلی سازگار نیست؛ مسیر قبلی حفظ شد."
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (routeOperations.finish(operation, activityResumed)) {
                        navigationSession.finishReroute(ticket, null, endpoint, SystemClock.elapsedRealtime())
                        messageIsError = true
                        message = "محاسبه مجدد ناموفق بود؛ مسیر قبلی حفظ شد."
                    }
                } finally {
                    routeOperations.finish(operation, false)
                    publishNavigation()
                    busy = false
                }
            }
        }
        LaunchedEffect(useOffline, activeRegion, packRevision) {
            if (useOffline) {
                busy = true
                try {
                    val (url, roads) = withContext(Dispatchers.IO) {
                        offlinePlanner.downloadUrl() to
                            if (offlinePlanner.available()) offlinePlanner.roads() else null
                    }
                    packUrl = url.orEmpty()
                    roadData = roads
                    showingOfflineMap = roads != null
                    if (roads == null) message = "بسته انتخاب‌شده هنوز نصب نشده است."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    messageIsError = true
                    message = "بسته نقشه آفلاین قابل استفاده نیست."
                    roadData = null
                } finally { busy = false }
            }
        }

        fun requestPlan() {
            if (busy) return
            val a = parseCoordinate(origin)
            val b = parseCoordinate(destination)
            val address = base
            val secret = token
            val cost = penalty
            plan = null
            if (a == null || b == null || a == b) {
                messageIsError = true
                message = "مبدا و مقصد معتبر و متفاوت انتخاب کنید."
            } else if (useOffline) {
                val region = coveringRegion(regions.filter { OfflinePlanner.available(this, it) }, activeRegion, a, b)
                if (region == null) {
                    messageIsError = true
                    message = "نقطه خارج از محدوده آزمایشی ${activeRegion?.name ?: "نقشه"} است."
                } else {
                    val planner = if (region == activeRegion) offlinePlanner else OfflinePlanner(this, region)
                    launchRequest({ planner.plan(a, b) }, local = true, operation = RouteOperation.PLANNING) {
                        activeRegion = region
                        plan = it as Plan
                        selected = 0
                        searchOpen = false
                    }
                }
            } else if (secret.isBlank() || address.isBlank()) {
                settingsOpen = true
                messageIsError = true
                message = "برای محاسبه مسیر، اتصال سرور را در تنظیمات وارد کنید."
            } else {
                val fallback = hybridFallback && BuildConfig.OFFLINE_ROUTING
                val preferred = activeRegion
                val knownRegions = regions
                launchRequest({
                    var offlineRoads: RoadMap? = null
                    val result = planWithFallback(fallback, preferred, a, b, cost,
                        availableRegions = { knownRegions.filter { OfflinePlanner.available(this, it) } },
                        online = { RouteApi(address, secret, BuildConfig.DEBUG).plan(a, b, cost) },
                        offline = { region ->
                            val planner = OfflinePlanner(this, region)
                            planner.plan(a, b).also { offlineRoads = planner.roads() }
                        })
                    result to offlineRoads
                }, operation = RouteOperation.PLANNING) {
                    @Suppress("UNCHECKED_CAST")
                    val resolved = it as Pair<HybridResult, RoadMap?>
                    val (result, offlineRoads) = resolved
                    result.fallbackRegion?.let { region ->
                        activeRegion = region
                        useOffline = true
                        roadData = offlineRoads
                        showingOfflineMap = offlineRoads != null
                        message = "ارتباط سرور برقرار نشد؛ مسیر در نقشه آفلاین ${region.name} محاسبه شد."
                    }
                    plan = result.plan
                    selected = result.plan.ranking.first().index
                    searchOpen = false
                }
            }
        }
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("راه‌وانه", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary)
                        Text(if (useOffline) "${activeRegion?.name ?: "نقشه"} آفلاین • ${activeRegion?.date?.let(::localDigits).orEmpty()}" else "برنامه‌ریز مسیر • نسخه آزمایشی", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(enabled = !busy, onClick = {
                        focus.clearFocus()
                        keyboard?.hide()
                        mapPicking = false
                        stopGpsPreview()
                        settingsOpen = !settingsOpen
                    },
                        modifier = Modifier.testTag("settings").heightIn(min = 48.dp)) {
                        Text(if (settingsOpen) "بستن تنظیمات" else "تنظیمات")
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotEmpty()) {
                val colors = MaterialTheme.colorScheme
                Surface(color = if (messageIsError) colors.errorContainer else colors.surfaceVariant) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(message, modifier = Modifier.weight(1f).testTag("request-message"),
                            color = if (messageIsError) colors.onErrorContainer else colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { message = "" }) { Text("بستن") }
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val wide = maxWidth > 640.dp
                val mapContent: @Composable (Modifier) -> Unit = { modifier ->
                    Box(modifier) {
                        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize().onSizeChanged { viewport = it }.testTag(if (mapReady) "map-ready" else "map-loading"))
                        Surface(
                            modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                            shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 2.dp,
                        ) {
                            Text(if (mapPicking) (if (targetOrigin) "مبدا را روی نقشه لمس کنید" else "مقصد را روی نقشه لمس کنید")
                                else if (roadData == null) "نقشه پایه هنوز دریافت نشده است."
                                else if (useOffline) "نقشه آفلاین ${activeRegion?.name.orEmpty()}"
                                else if (showingOfflineMap) "نقشه ذخیره‌شده؛ احتمال قدیمی بودن" else "معابر نقشه محلی",
                                modifier = Modifier.padding(8.dp).testTag("roads-status"),
                                style = MaterialTheme.typography.labelMedium)
                        }
                        Surface(modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                            shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surface) {
                            Text("© OpenStreetMap contributors", modifier = Modifier.padding(4.dp),
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                val panel: @Composable (Modifier) -> Unit = { modifier ->
                    Surface(modifier, color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxSize()) {
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (settingsOpen) {
                                    SectionHeading("ظاهر برنامه")
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Switch(checked = nightMode, enabled = !busy, modifier = Modifier.testTag("night-mode"),
                                            onCheckedChange = {
                                                nightMode = it
                                                getPreferences(MODE_PRIVATE).edit().putBoolean("night-mode", it).apply()
                                            })
                                        Spacer(Modifier.width(8.dp))
                                        Text("حالت شب")
                                    }
                                    HorizontalDivider()
                                    if (BuildConfig.OFFLINE_ROUTING) {
                                        SectionHeading("موتور مسیریابی", "بسته‌های محلی؛ ترافیک زنده ندارند.")
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = useOffline, enabled = !busy, modifier = Modifier.testTag("offline-routing"),
                                                onCheckedChange = {
                                                    useOffline = it
                                                    plan = null
                                                    roadData = null
                                                    places = emptyList()
                                                    showingOfflineMap = false
                                                    message = ""
                                                    penalty = 0
                                                })
                                            Spacer(Modifier.width(8.dp))
                                            Text("مسیریابی روی گوشی")
                                        }
                                        SectionHeading("کاتالوگ نقشه", "فقط کاتالوگ امضاشده با کلید مورد اعتماد برنامه پذیرفته می‌شود.")
                                        OutlinedTextField(catalogUrl, { catalogUrl = it.take(2048) },
                                            enabled = !busy, singleLine = true, textStyle = coordinateStyle,
                                            label = { Text("لینک کاتالوگ") }, modifier = Modifier.fillMaxWidth().testTag("catalog-url"))
                                        OutlinedButton(enabled = !busy && runCatching { validatePackUrl(catalogUrl) }.isSuccess,
                                            onClick = {
                                                val url = catalogUrl
                                                launchRequest({ OfflinePlanner.fetchCatalog(this@MainActivity, url) }, local = true,
                                                    onSuccess = ::applyCatalog)
                                            }, modifier = Modifier.fillMaxWidth().testTag("catalog-refresh")) {
                                            Text("بررسی نسخه‌های جدید نقشه")
                                        }
                                        OutlinedButton(enabled = !busy, onClick = {
                                            importCatalog.launch(arrayOf("application/json", "application/octet-stream"))
                                        }, modifier = Modifier.fillMaxWidth().testTag("catalog-import")) { Text("وارد کردن کاتالوگ امضاشده") }
                                        SectionHeading("بسته‌های نقشه", "بسته داخلی یا نسخه امضاشده قابل دانلود را انتخاب کنید.")
                                        for (region in regions) {
                                            FilterChip(selected = region == activeRegion, enabled = !busy, onClick = {
                                                if (region != activeRegion || !useOffline) {
                                                    activeRegion = region
                                                    packUrl = ""
                                                    plan = null
                                                    places = emptyList()
                                                    roadData = null
                                                    message = ""
                                                    useOffline = true
                                                }
                                            }, label = {
                                                Text(region.name + " · " + localDigits(region.date) + " · " +
                                                    localDigits(String.format(Locale.US, "%.1f", region.assetBytes / 1e6)) + " MB")
                                            }, modifier = Modifier.testTag("region-" + region.id))
                                        }
                                        activeRegion?.let {
                                            Text("شناسه نسخه: " + it.id, style = MaterialTheme.typography.bodySmall)
                                            val installed = offlinePlanner.installed()
                                            Text(if (installed) "نسخه محلی نصب شده است." else if (offlinePlanner.available())
                                                "نسخه داخلی APK آماده است." else "بسته هنوز نصب نشده است.",
                                                modifier = Modifier.testTag("pack-status"), style = MaterialTheme.typography.bodyMedium)
                                            Text("فقط ZIP مطابق نسخه مورد اعتماد برنامه قابل نصب است. برای نصب، فضای موقت نیز لازم است.",
                                                style = MaterialTheme.typography.bodySmall)
                                            OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("pack-import"),
                                                onClick = { importPack.launch(arrayOf("application/zip", "application/octet-stream")) }) {
                                                Text("وارد کردن بسته از فایل")
                                            }
                                            OutlinedTextField(packUrl, { packUrl = it.take(2048) },
                                                label = { Text("لینک مستقیم HTTPS بسته") }, singleLine = true,
                                                enabled = !busy, textStyle = coordinateStyle,
                                                modifier = Modifier.fillMaxWidth().testTag("pack-url"))
                                            Text("لینک باید HTTPS و بدون توکن باشد؛ فقط تغییر مسیر فایل انتشار همین مخزن پذیرفته می‌شود.",
                                                style = MaterialTheme.typography.bodySmall)
                                            if (downloadingPack) {
                                                Text("دریافت شده: " + localDigits(String.format(Locale.US, "%.2f", downloadBytes / 1e6)) + " MB",
                                                    modifier = Modifier.testTag("pack-download-progress"))
                                                OutlinedButton(onClick = { transferPause?.set(true) },
                                                    modifier = Modifier.fillMaxWidth().testTag("pack-download-pause")) { Text("توقف دانلود") }
                                            } else {
                                                OutlinedButton(enabled = !busy && runCatching { validatePackUrl(packUrl) }.isSuccess,
                                                    modifier = Modifier.fillMaxWidth().testTag("pack-download"),
                                                    onClick = {
                                                        val planner = offlinePlanner
                                                        val url = packUrl
                                                        val pause = AtomicBoolean(false)
                                                        transferPause = pause
                                                        downloadCounter.set(0)
                                                        downloadBytes = 0
                                                        downloadingPack = true
                                                        launchRequest({
                                                            planner.download(url, pause::get, downloadCounter::set)
                                                        }, local = true, onFinished = {
                                                            downloadingPack = false
                                                            transferPause = null
                                                        }) {
                                                            val result = it as DownloadResult
                                                            if (result.complete) {
                                                                plan = null
                                                                places = emptyList()
                                                                packRevision++
                                                                message = "بسته دانلود، تأیید و نصب شد."
                                                            } else {
                                                                message = "دانلود متوقف شد. با همین لینک ادامه دهید؛ اگر سرور پشتیبانی نکند از ابتدا شروع می‌شود."
                                                            }
                                                        }
                                                    }) { Text("دانلود یا ادامه دانلود") }
                                                TextButton(enabled = !busy, onClick = {
                                                    launchRequest({ offlinePlanner.clearDownload() }, local = true) {
                                                        message = "فایل موقت دانلود پاک شد."
                                                    }
                                                }) { Text("پاک کردن دانلود ناقص") }
                                            }
                                            if (installed) OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("pack-remove"),
                                                onClick = {
                                                    launchRequest({ offlinePlanner.remove() }, local = true) {
                                                        plan = null
                                                        places = emptyList()
                                                        packRevision++
                                                        message = "نسخه محلی حذف شد. بسته‌های داخلی APK بدون تغییر باقی می‌مانند."
                                                    }
                                                }) { Text("حذف نسخه محلی") }
                                        }
                                        Text("© OpenStreetMap contributors · ODbL 1.0", style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (BuildConfig.GPS_PREVIEW) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = batterySaver, enabled = !busy && !previewActive,
                                                onCheckedChange = { batterySaver = it }, modifier = Modifier.testTag("battery-saver"))
                                            Spacer(Modifier.width(8.dp))
                                            Text("GPS کم‌مصرف آزمایشی")
                                        }
                                        Text("در حالت کم‌مصرف، فاصله درخواست GPS حداقل ۵ ثانیه و ۵ متر است؛ در توقف، پیشرفت ممکن است نامطمئن شود.",
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (!useOffline) {
                                    if (BuildConfig.OFFLINE_ROUTING) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = hybridFallback, enabled = !busy, onCheckedChange = { hybridFallback = it },
                                                modifier = Modifier.testTag("hybrid-fallback"))
                                            Spacer(Modifier.width(8.dp))
                                            Text("بازگشت به موتور آفلاین هنگام قطع اتصال")
                                        }
                                        Text("فقط خطای ارتباطی، ترجیح فاصله صفر و پوشش هر دو نقطه در یک بسته آماده. برای بازگشت آنلاین، حالت موتور را تغییر دهید.",
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    SectionHeading("اتصال و داده‌های محلی", "توکن فقط در همین نشست نگهداری می‌شود.")
                                    OutlinedTextField(base, { base = it; plan = null; places = emptyList(); roadData = null; showingOfflineMap = false; message = "" }, label = { Text("آدرس سرور") },
                                        singleLine = true, enabled = !busy, textStyle = coordinateStyle, modifier = Modifier.fillMaxWidth().testTag("server"))
                                    OutlinedTextField(token, { token = it; plan = null; places = emptyList(); roadData = null; showingOfflineMap = false; message = "" }, label = { Text("توکن دسترسی") },
                                        visualTransformation = PasswordVisualTransformation(), singleLine = true,
                                        enabled = !busy, textStyle = coordinateStyle, modifier = Modifier.fillMaxWidth().testTag("token"))
                                    OutlinedButton(modifier = Modifier.testTag("load-roads"), enabled = !busy && token.isNotBlank(), onClick = {
                                        val address = base
                                        val secret = token
                                        launchRequest({ RouteApi(address, secret, BuildConfig.DEBUG).roads() }) {
                                            roadData = it as RoadMap
                                            showingOfflineMap = false
                                        }
                                    }) { Text("دریافت نقشه محلی") }
                                    HorizontalDivider()
                                    SectionHeading("نقشه و جستجوی آفلاین", "ذخیره نقشه و مکان‌ها به معنی مسیریابی آفلاین نیست.")
                                    if (roadData != null && !showingOfflineMap) OutlinedButton(enabled = !busy, onClick = {
                                        val roads = roadData ?: return@OutlinedButton
                                        launchRequest({ roadCache.save(roads) }, local = true) {
                                            message = "نقشه در حافظه خصوصی برنامه ذخیره شد."
                                        }
                                    }) { Text("ذخیره نقشه برای مشاهده آفلاین") }
                                    OutlinedButton(enabled = !busy, onClick = {
                                        launchRequest({ roadCache.read() }, local = true) { result ->
                                            val roads = result as RoadMap?
                                            if (roads == null) message = "نقشه ذخیره‌شده‌ای وجود ندارد."
                                            else {
                                                plan = null
                                                roadData = roads
                                                showingOfflineMap = true
                                            }
                                        }
                                    }) { Text("نمایش نقشه ذخیره‌شده") }
                                    OutlinedButton(enabled = !busy, onClick = {
                                        launchRequest({ roadCache.delete() }, local = true) {
                                            if (showingOfflineMap) {
                                                roadData = null
                                                showingOfflineMap = false
                                            }
                                            message = "نقشه ذخیره‌شده حذف شد."
                                        }
                                    }) { Text("حذف نقشه ذخیره‌شده") }
                                    OutlinedButton(enabled = !busy && token.isNotBlank(), onClick = {
                                        val address = base
                                        val secret = token
                                        launchRequest({ placeCache.save(RouteApi(address, secret, BuildConfig.DEBUG).downloadPlaceIndex()) }) {
                                            places = emptyList()
                                            offlineSearch = true
                                            message = "فهرست مکان‌ها برای جستجوی آفلاین ذخیره شد."
                                        }
                                    }) { Text("دریافت فهرست مکان‌های آفلاین") }
                                    OutlinedButton(enabled = !busy, onClick = {
                                        launchRequest({ placeCache.delete() }, local = true) {
                                            places = emptyList()
                                            message = "فهرست مکان‌های آفلاین حذف شد."
                                        }
                                    }) { Text("حذف فهرست مکان‌های آفلاین") }
                                    } else {
                                        Text("نقشه و مکان‌های گرگان در بسته نصب قرار دارند. برای محاسبه مسیر به سرور یا توکن نیاز نیست.")
                                    }
                                } else {
                                    if (useOffline) Text("پوشش آزمایشی ${activeRegion?.name ?: "نقشه"}؛ مبدا و مقصد باید داخل محدوده باشند.",
                                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("offline-coverage"))
                                    SectionHeading("مسیر شما", "مبدا و مقصد را وارد یا روی نقشه انتخاب کنید.")
                                    OutlinedTextField(origin, { locationRequest?.cancel(); locationRequest = null; gpsStatus = ""; origin = it; originName = ""; plan = null; places = emptyList(); message = "" }, label = { Text("مبدا (عرض، طول)") },
                                        supportingText = if (originName.isNotBlank()) ({ Text(originName) }) else null,
                                        singleLine = true, enabled = !busy, textStyle = coordinateStyle, modifier = Modifier.fillMaxWidth().testTag("origin"))
                                    OutlinedTextField(destination, { destination = it; destinationName = ""; plan = null; message = "" }, label = { Text("مقصد (عرض، طول)") },
                                        supportingText = if (destinationName.isNotBlank()) ({ Text(destinationName) }) else null,
                                        singleLine = true, enabled = !busy, textStyle = coordinateStyle, modifier = Modifier.fillMaxWidth().testTag("destination"))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(enabled = !busy, onClick = ::requestLocation,
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("موقعیت فعلی") }
                                        OutlinedButton(enabled = !busy, modifier = Modifier.weight(1f).semantics { contentDescription = "جابه‌جایی مبدا و مقصد" }.testTag("swap-endpoints").heightIn(min = 48.dp), onClick = {
                                            locationRequest?.cancel()
                                            locationRequest = null
                                            gpsStatus = ""
                                            val point = origin
                                            val name = originName
                                            origin = destination
                                            originName = destinationName
                                            destination = point
                                            destinationName = name
                                            plan = null
                                            places = emptyList()
                                            message = ""
                                        }) { Text("جابه‌جایی") }
                                    }
                                    if (gpsStatus.isNotEmpty()) Text(gpsStatus, style = MaterialTheme.typography.bodySmall)
                                    HorizontalDivider()
                                    OutlinedButton(enabled = !busy, onClick = { searchOpen = !searchOpen; if (!searchOpen) mapPicking = false }, modifier = Modifier.fillMaxWidth().testTag("search-toggle")) {
                                        Text(if (searchOpen) "بستن جستجوی مکان" else "جستجو و انتخاب روی نقشه")
                                    }
                                    OutlinedButton(enabled = !busy, onClick = { favoritesOpen = !favoritesOpen },
                                        modifier = Modifier.fillMaxWidth().testTag("favorites-toggle")) {
                                        Text(if (favoritesOpen) "بستن علاقه‌مندی‌ها" else "مکان‌های موردعلاقه")
                                    }
                                    if (favoritesOpen) {
                                        SectionHeading("مکان‌های موردعلاقه", "فقط مکان‌هایی که خودتان ذخیره می‌کنید، در گوشی می‌مانند.")
                                        if (favoriteError) Text("فایل علاقه‌مندی‌ها قابل خواندن نیست؛ ابتدا آن را پاک کنید.")
                                        OutlinedTextField(favoriteName, { favoriteName = it.filterNot { c -> c.isISOControl() }.take(80) },
                                            label = { Text("نام مقصد") }, singleLine = true,
                                            modifier = Modifier.fillMaxWidth().testTag("favorite-name"))
                                        OutlinedButton(enabled = !busy && !favoriteError && favorites.size < MAX_FAVORITES &&
                                            favoriteName.isNotBlank() && parseCoordinate(destination) != null,
                                            onClick = {
                                                val point = parseCoordinate(destination) ?: return@OutlinedButton
                                                val next = (favorites + Favorite(favoriteName.trim(), point)).distinct()
                                                launchRequest({ favoriteStore.save(next) }, local = true) {
                                                    favorites = next
                                                    favoriteName = ""
                                                }
                                            }, modifier = Modifier.fillMaxWidth().testTag("favorite-save")) { Text("ذخیره مقصد فعلی") }
                                        for ((index, item) in favorites.withIndex()) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(enabled = !busy, modifier = Modifier.weight(1f).testTag("favorite-$index"),
                                                    onClick = {
                                                        destination = format(item.point)
                                                        destinationName = item.name
                                                        plan = null
                                                        places = emptyList()
                                                        message = ""
                                                        favoritesOpen = false
                                                    }) { Text(item.name) }
                                                TextButton(enabled = !busy, onClick = {
                                                    val next = favorites.filterNot { it == item }
                                                    launchRequest({ favoriteStore.save(next) }, local = true) { favorites = next }
                                                }) { Text("حذف") }
                                            }
                                        }
                                        if (favoriteError || favorites.isNotEmpty()) OutlinedButton(enabled = !busy, onClick = {
                                            launchRequest({ favoriteStore.deleteAll() }, local = true) {
                                                favorites = emptyList()
                                                favoriteError = false
                                            }
                                        }) { Text("پاک کردن همه علاقه‌مندی‌ها") }
                                    }
                                    if (searchOpen) {
                                        SectionHeading("جستجو و انتخاب", "ابتدا مشخص کنید کدام نقطه را می‌خواهید تغییر دهید.")
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FilterChip(selected = targetOrigin, onClick = { targetOrigin = true; places = emptyList() }, label = { Text("انتخاب مبدا") }, enabled = !busy)
                                            FilterChip(selected = !targetOrigin, onClick = { targetOrigin = false; places = emptyList() }, label = { Text("انتخاب مقصد") }, enabled = !busy)
                                        }
                                        OutlinedButton(
                                            enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("pick-map"),
                                            onClick = { mapPicking = !mapPicking },
                                        ) { Text(if (mapPicking) "لغو انتخاب روی نقشه" else "انتخاب روی نقشه") }
                                        if (!useOffline) Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = offlineSearch, enabled = !busy,
                                                onCheckedChange = { offlineSearch = it; places = emptyList(); message = "" },
                                                modifier = Modifier.testTag("offline-search"))
                                            Text("جستجو در فهرست ذخیره‌شده؛ احتمال قدیمی بودن", modifier = Modifier.weight(1f))
                                        }
                                        OutlinedTextField(query, { query = it.take(120); places = emptyList() }, label = { Text("جستجوی مکان") },
                                            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("query"))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = preferNearby && parseCoordinate(origin) != null,
                                                enabled = !busy && parseCoordinate(origin) != null,
                                                onCheckedChange = { preferNearby = it; places = emptyList() })
                                            Text("مرتب‌سازی بر اساس نزدیکی به مبدا", modifier = Modifier.weight(1f))
                                        }
                                        Button(enabled = !busy && query.trim().length >= 2 && (useOffline || offlineSearch || token.isNotBlank()), onClick = {
                                            val q = query
                                            val address = base
                                            val secret = token
                                            val near = if (preferNearby) parseCoordinate(origin) else null
                                            val local = offlineSearch || useOffline
                                            launchRequest({
                                                if (useOffline) offlinePlanner.search(q.trim(), near)
                                                else if (local) placeCache.read()?.search(q.trim(), near)
                                                else RouteApi(address, secret, BuildConfig.DEBUG).search(q, near)
                                            }, local = local) { result ->
                                                @Suppress("UNCHECKED_CAST")
                                                val found = result as List<Place>?
                                                places = found.orEmpty()
                                                if (found == null) message = "فهرست مکان‌های آفلاین موجود نیست."
                                                else if (places.isEmpty()) message = "مکانی پیدا نشد."
                                            }
                                        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("جستجو") }
                                        for ((index, place) in places.withIndex()) {
                                            OutlinedButton(enabled = !busy, onClick = { choose(place.point, place.name) },
                                                modifier = Modifier.fillMaxWidth().testTag("place-result-$index")) {
                                                Text(place.name + when (place.kind) {
                                                    "road" -> " (نقطه روی معبر)"
                                                    "address" -> " (پلاک ثبت‌شده؛ ورودی تأیید نشده)"
                                                    else -> ""
                                                })
                                            }
                                        }
                                    }
                                    if (!useOffline) {
                                    SectionHeading("ترجیح مسیر")
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(selected = penalty == 0, onClick = { penalty = 0; plan = null }, label = { Text("کمترین زمان") }, enabled = !busy)
                                        FilterChip(selected = penalty == 60, onClick = { penalty = 60; plan = null }, label = { Text("زمان و فاصله") }, enabled = !busy)
                                    }
                                    } else Text("مسیر آفلاین پیشنهادی موتور؛ بدون مقایسه چند مسیر یا ترافیک زنده.",
                                        style = MaterialTheme.typography.bodySmall)
                                    plan?.let { result ->
                                        HorizontalDivider()
                                        Box(Modifier.bringIntoViewRequester(resultsFocus)) {
                                            Column {
                                                SectionHeading("مسیرهای پیشنهادی", "یک مسیر را برای نمایش روی نقشه انتخاب کنید.")
                                            }
                                        }
                                        recommendationLabel(result.selectionReason)?.let {
                                            Text("دلیل پیشنهاد: " + it, style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            for (score in result.ranking) {
                                                RouteOption(result.routes[score.index], score.index,
                                                    recommended = score.index == result.ranking.first().index,
                                                    selected = selected == score.index, enabled = !busy) { selected = score.index }
                                            }
                                        }
                                        Text("زمان‌ها تخمینی هستند؛ ترافیک زنده و محدودیت معابر تأیید نشده‌اند.", style = MaterialTheme.typography.bodySmall)
                                        if (BuildConfig.GPS_PREVIEW) {
                                            if (useOffline) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Checkbox(checked = autoReroute, enabled = navigation.phase !in listOf(NavigationPhase.RUNNING, NavigationPhase.PAUSED) && !busy,
                                                        onCheckedChange = { autoReroute = it }, modifier = Modifier.testTag("auto-reroute"))
                                                    Text("مسیریابی مجدد آفلاین خودکار (حداکثر ۶ تلاش در هر جلسه)", modifier = Modifier.weight(1f))
                                                }
                                            }
                                            OutlinedButton(
                                                enabled = !busy || previewActive,
                                                modifier = Modifier.testTag("gps-preview"),
                                                onClick = {
                                                    if (previewActive) stopGpsPreview()
                                                    else startGpsPreview(result.routes[selected], batterySaver, useOffline && autoReroute,
                                                        if (useOffline && result.routes[selected].provider == "valhalla_offline") ambiguityIndex else null)
                                                },
                                            ) {
                                                Text(when (navigation.phase) {
                                                    NavigationPhase.RUNNING -> "توقف پایش محلی GPS"
                                                    NavigationPhase.PAUSED -> "ادامه پایش محلی GPS"
                                                    else -> "شروع آزمایشی پایش محلی GPS"
                                                })
                                            }
                                            if (navigation.phase == NavigationPhase.RUNNING) {
                                                TextButton(onClick = ::pauseGpsPreview, enabled = !busy || navigation.rerouting,
                                                    modifier = Modifier.testTag("gps-pause")) { Text("توقف موقت پایش") }
                                            } else if (navigation.phase == NavigationPhase.PAUSED) {
                                                TextButton(onClick = ::stopGpsPreview, enabled = !busy,
                                                    modifier = Modifier.testTag("gps-end")) { Text("پایان پایش") }
                                            }
                                            if (navigation.rerouting) Text("در حال محاسبه مسیر جدید؛ تخمین قبلی معتبر نیست.",
                                                modifier = Modifier.testTag("reroute-active"))
                                            if (BuildConfig.VOICE_PREVIEW && useOffline && navigation.phase in listOf(NavigationPhase.RUNNING, NavigationPhase.PAUSED, NavigationPhase.ARRIVED)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Checkbox(checked = liveVoiceEnabled,
                                                        enabled = navigation.phase == NavigationPhase.RUNNING || liveVoiceEnabled,
                                                        onCheckedChange = {
                                                            liveVoiceEnabled = it
                                                            if (!it) { stopLiveVoice(); liveVoiceStatus = "" }
                                                            else updateLiveVoice()
                                                        }, modifier = Modifier.testTag("live-voice"))
                                                    Text("اعلام صوتی آزمایشی فارسی آفلاین", modifier = Modifier.weight(1f))
                                                }
                                                if (liveVoiceEnabled) {
                                                    Text("حجم صدای راهنما")
                                                    Slider(value = liveVoiceVolume, onValueChange = {
                                                        liveVoiceVolume = it
                                                        stopLiveVoice()
                                                    }, modifier = Modifier.testTag("live-voice-volume"))
                                                    Text("فقط با صدای فارسی نصب‌شده و شواهد معتبر؛ دستور قطعی رانندگی نیست.",
                                                        style = MaterialTheme.typography.bodySmall)
                                                }
                                            }
                                            if (liveVoiceStatus.isNotEmpty() && liveVoiceEnabled) Text(liveVoiceStatus,
                                                modifier = Modifier.testTag("live-voice-status"))
                                            if (previewStatus.isNotEmpty()) Text(previewStatus)
                                            if (previewActive) {
                                                Text(if (navigation.roadContextChecked)
                                                    "کنترل ابهام معابر موازی با نقشه محلی فعال است."
                                                else "فقط تطبیق هندسی با خط مسیر؛ معابر موازی بررسی نمی‌شوند.",
                                                    style = MaterialTheme.typography.bodySmall)
                                                navigation.heading?.let {
                                                    Text("جهت تقریبی حرکت: " + localDigits(it.toInt().toString()) + " درجه از شمال",
                                                        modifier = Modifier.testTag("gps-heading"), style = MaterialTheme.typography.bodySmall)
                                                }
                                            }
                                            progressEstimate?.let { estimate ->
                                                Surface(color = MaterialTheme.colorScheme.primaryContainer,
                                                    shape = RoundedCornerShape(12.dp)) {
                                                    Column(Modifier.fillMaxWidth().padding(12.dp).testTag("route-progress"),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                        Text("فاصله باقی‌مانده: " + formatDistance(estimate.remainingM),
                                                            style = MaterialTheme.typography.titleMedium)
                                                        Text((if (estimate.segmentBased) "زمان تخمینی بر پایه قطعات مسیر: "
                                                            else "زمان تقریبی بر پایه ETA اولیه: ") + formatEta(estimate.remainingSeconds))
                                                        estimate.nextStep?.let { step ->
                                                            Text("مرحله بعدی: " + maneuverLabel(step))
                                                            estimate.metresToNext?.let { Text(formatDistance(it) + " تا مرحله") }
                                                        }
                                                        Text("فقط تخمین از خط مسیر؛ خیابان و جهت حرکت تأیید نشده.",
                                                            style = MaterialTheme.typography.bodySmall)
                                                    }
                                                }
                                            }
                                        }
                                        val maneuvers = result.routes[selected].maneuvers
                                        var expanded by remember(result, selected) { mutableStateOf(false) }
                                        if (maneuvers.isNotEmpty()) {
                                            OutlinedButton(onClick = { expanded = !expanded; if (!expanded) stopSpeechPreview() }, modifier = Modifier.fillMaxWidth()) {
                                                Text(if (expanded) "بستن پیش‌نمایش مسیر" else "پیش‌نمایش مراحل مسیر")
                                            }
                                            if (expanded) {
                                                Text(if (result.routes[selected].provider == "valhalla_offline")
                                                        "دستورهای بومی موتور برای مرور قبل از حرکت؛ جهت رانندگی مسیر به‌طور مستقل تأیید نشده است."
                                                        else "فقط برای بررسی پیش از حرکت؛ راهنمای زنده نیست.", style = MaterialTheme.typography.bodySmall)
                                                if (BuildConfig.VOICE_PREVIEW && !previewActive && !busy && !liveVoiceEnabled) {
                                                    val sample = maneuvers.drop(1).firstNotNullOfOrNull(::maneuverSpeechText)
                                                    if (sample != null) {
                                                        OutlinedButton(onClick = { playSpeechPreview(sample) }) {
                                                            Text("پخش نمونه صوتی فارسی")
                                                        }
                                                        if (speechStatus.isNotEmpty()) Text(speechStatus)
                                                    }
                                                }
                                                for ((index, step) in maneuvers.take(50).withIndex()) {
                                                    Text(localDigits((index + 1).toString()) + ". " + maneuverLabel(step),
                                                        style = MaterialTheme.typography.bodyMedium)
                                                    if (BuildConfig.VOICE_PREVIEW && !previewActive && !busy && !liveVoiceEnabled) {
                                                        maneuverSpeechText(step)?.let { sample ->
                                                            TextButton(onClick = { playSpeechPreview(sample) },
                                                                modifier = Modifier.testTag("speak-step-$index")) { Text("پخش صوتی مرحله") }
                                                        }
                                                    }
                                                    if (step.roadName.isNotBlank()) Text(step.roadName, style = MaterialTheme.typography.bodySmall)
                                                    if (step.distance > 0) Text(String.format(Locale.US, "%.0f متر تا مرحله بعد", step.distance),
                                                        style = MaterialTheme.typography.bodySmall)
                                                }
                                                if (maneuvers.size > 50) Text("۵۰ مرحله نخست نمایش داده شده‌اند.")
                                            }
                                        } else {
                                            Text("پیش‌نمایش دستورهای حرکت در دسترس نیست.", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            if (!settingsOpen) {
                                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                                    Button(
                                        enabled = !busy,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                                            .heightIn(min = 48.dp).testTag("plan-route"),
                                        onClick = ::requestPlan,
                                    ) { Text(if (busy) "در حال دریافت اطلاعات…" else if (plan != null) "محاسبه دوباره" else if (useOffline) "مسیریابی آفلاین" else "مقایسه مسیرها") }
                                }
                            }
                        }
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        panel(Modifier.weight(0.48f).fillMaxHeight())
                        mapContent(Modifier.weight(0.52f).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        val mapFraction = if (plan == null && roadData == null) 0.30f else 0.40f
                        mapContent(Modifier.fillMaxWidth().weight(mapFraction))
                        panel(Modifier.fillMaxWidth().weight(1f - mapFraction))
                    }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); activityResumed = true; mapView.onResume() }
    override fun onPause() {
        transferPause?.set(true)
        activityResumed = false
        stopLiveVoice()
        routeOperations.retire()
        stopSpeechPreview()
        if (navigation.phase == NavigationPhase.RUNNING) pauseGpsPreview()
        locationRequest?.cancel()
        locationRequest = null
        mapView.onPause()
        super.onPause()
    }
    override fun onStop() { mapView.onStop(); super.onStop() }
    override fun onDestroy() {
        routeOperations.retire()
        stopGpsPreview()
        mapView.onDestroy()
        super.onDestroy()
    }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }
}
