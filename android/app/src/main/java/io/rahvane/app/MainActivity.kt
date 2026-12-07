package io.rahvane.app

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import java.util.Locale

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
    private var previewMonitor: RouteMonitor? = null
    private var previewActive by mutableStateOf(false)
    private var previewStatus by mutableStateOf("")
    private var previewFreshUntilNs by mutableLongStateOf(0L)
    private var activityResumed = false
    private var speechPreview: SpeechPreview? = null
    private var speechStatus by mutableStateOf("")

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
        MapLibre.getInstance(this)
        mapView = MapView(this)
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { ready ->
            map = ready
            ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(36.845, 54.435), 13.0))
            ready.addOnMapClickListener {
                pickPoint?.invoke(Coordinate(it.latitude, ((it.longitude + 180) % 360 + 360) % 360 - 180))
                true
            }
            ready.setStyle(Style.Builder().fromJson(
                """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#e9eee7"}}]}"""
            )) { loaded ->
                style = loaded
                loaded.addSource(GeoJsonSource("roads", emptyFeatures()))
                loaded.addLayer(LineLayer("roads", "roads").withProperties(lineColor("#ffffff"), lineWidth(2.5f)))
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
                MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF196B50))) {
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

    private fun startGpsPreview(shape: List<Coordinate>) {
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
        val monitor = RouteMonitor(shape)
        previewMonitor = monitor
        previewStatus = "در انتظار نمونهٔ تازه GPS"
        try {
            gpsPreview.start(register = { accept ->
                val callback = object : LocationListener {
                    override fun onLocationChanged(location: Location) = accept(location)
                    override fun onProviderDisabled(provider: String) {
                        if (provider == LocationManager.GPS_PROVIDER) accept(null)
                    }
                }
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, mainExecutor, callback)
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
                        monitor.resetEvidence()
                        previewStatus = "نمونه برای پایش قابل استفاده نیست."
                    } else {
                        val sample = GpsFix(Coordinate(location.latitude, location.longitude),
                            location.accuracy.toDouble(), location.elapsedRealtimeNanos / 1_000_000L)
                        previewStatus = when (monitor.update(sample, nowNs / 1_000_000L)) {
                            RouteStatus.NEAR_ROUTE -> "نزدیک خط مسیر؛ خیابان تأیید نشده."
                            RouteStatus.UNCERTAIN -> "موقعیت نسبت به مسیر نامطمئن است."
                            RouteStatus.OFF_ROUTE -> "احتمال فاصله گرفتن از خط مسیر."
                        }
                    }
                }
            }
            previewActive = gpsPreview.isActive
        } catch (_: SecurityException) {
            stopGpsPreview()
            previewStatus = "مجوز GPS در دسترس نیست."
        } catch (_: IllegalArgumentException) {
            stopGpsPreview()
            previewStatus = "GPS در دسترس نیست."
        }
    }

    private fun stopGpsPreview() {
        previewActive = false
        previewStatus = ""
        previewFreshUntilNs = 0L
        previewMonitor = null
        gpsPreview.stop()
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

    private fun collection(features: List<JSONObject>) = JSONObject().put("type", "FeatureCollection")
        .put("features", JSONArray(features)).toString()

    private fun feature(type: String, coordinates: JSONArray) = JSONObject()
        .put("type", "Feature").put("properties", JSONObject())
        .put("geometry", JSONObject().put("type", type).put("coordinates", coordinates))

    private fun pointJson(point: Coordinate) = JSONArray(listOf(point.lon, point.lat))

    private fun updateMap(plan: Plan?, selected: Int, origin: Coordinate?, destination: Coordinate?) {
        val current = style ?: return
        val lines = plan?.routes.orEmpty().map { route ->
            feature("LineString", JSONArray(route.geometry.map(::pointJson)))
        }
        current.getSourceAs<GeoJsonSource>("alternates")?.setGeoJson(collection(
            lines.filterIndexed { index, _ -> index != selected }
        ))
        current.getSourceAs<GeoJsonSource>("selected")?.setGeoJson(collection(
            lines.filterIndexed { index, _ -> index == selected }
        ))
        for ((id, point) in listOf("origin" to origin, "destination" to destination)) {
            current.getSourceAs<GeoJsonSource>(id)?.setGeoJson(collection(
                if (point == null) emptyList() else listOf(feature("Point", pointJson(point)))
            ))
        }
    }

    private fun fit(plan: Plan) {
        val points = plan.routes.flatMap { it.geometry }.distinct()
        if (points.size < 2) return
        val bounds = LatLngBounds.Builder().includes(points.map { LatLng(it.lat, it.lon) }).build()
        map?.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 48))
    }

    private fun format(point: Coordinate) = String.format(Locale.US, "%.5f, %.5f", point.lat, point.lon)

    @Composable
    private fun Planner() {
        var base by remember { mutableStateOf(if (BuildConfig.DEBUG) "http://10.0.2.2:8000" else "") }
        var token by remember { mutableStateOf("") }
        var origin by remember { mutableStateOf("36.84000, 54.43000") }
        var destination by remember { mutableStateOf("36.85000, 54.44000") }
        var targetOrigin by remember { mutableStateOf(true) }
        var query by remember { mutableStateOf("") }
        var preferNearby by remember { mutableStateOf(false) }
        var offlineSearch by remember { mutableStateOf(false) }
        val placeCache = remember { PlaceCache(filesDir) }
        var places by remember { mutableStateOf(emptyList<Place>()) }
        var plan by remember { mutableStateOf<Plan?>(null) }
        var roadData by remember { mutableStateOf<RoadMap?>(null) }
        val roadCache = remember { RoadCache(filesDir) }
        var showingOfflineMap by remember { mutableStateOf(false) }
        var selected by remember { mutableIntStateOf(0) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        var penalty by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        fun choose(point: Coordinate) {
            if (targetOrigin) origin = format(point) else destination = format(point)
            targetOrigin = !targetOrigin
            plan = null
            places = emptyList()
        }
        SideEffect { pickPoint = { if (!busy) choose(it) } }
        LaunchedEffect(gpsResult) {
            gpsResult?.let {
                origin = format(it)
                plan = null
                targetOrigin = false
                map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lon), 15.0))
                gpsResult = null
            }
        }
        if (mapReady) SideEffect { updateMap(plan, selected, parseCoordinate(origin), parseCoordinate(destination)) }
        LaunchedEffect(roadData, mapReady) {
            if (mapReady) {
                val roads = roadData
                style?.getSourceAs<GeoJsonSource>("roads")?.setGeoJson(roads?.geojson ?: emptyFeatures())
                if (roads != null && plan == null && roads.east - roads.west < 180 &&
                    roads.east > roads.west && roads.north > roads.south) {
                    val bounds = LatLngBounds.Builder().includes(listOf(
                        LatLng(roads.south, roads.west), LatLng(roads.north, roads.east)
                    )).build()
                    map?.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 36))
                }
            }
        }
        LaunchedEffect(plan, selected) {
            if (gpsPreview.isActive) stopGpsPreview()
            stopSpeechPreview()
        }
        LaunchedEffect(previewFreshUntilNs) {
            val deadline = previewFreshUntilNs
            if (deadline > 0) {
                val remainingNs = (deadline - SystemClock.elapsedRealtimeNanos()).coerceAtLeast(0L)
                delay(remainingNs / 1_000_000L + 1L)
                if (gpsPreview.isActive && previewFreshUntilNs == deadline) {
                    previewMonitor?.resetEvidence()
                    previewStatus = "آخرین نمونه دیگر تازه نیست."
                    previewFreshUntilNs = 0L
                }
            }
        }
        LaunchedEffect(plan, mapReady) {
            if (mapReady) plan?.let(::fit)
        }

        fun launchRequest(action: () -> Any?, local: Boolean = false, onSuccess: (Any?) -> Unit) {
            locationRequest?.cancel()
            locationRequest = null
            gpsStatus = ""
            busy = true
            message = ""
            scope.launch {
                try {
                    onSuccess(withContext(Dispatchers.IO) { action() })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    message = if (local) "عملیات فایل نقشه ناموفق بود." else when ((error as? ApiFailure)?.status) {
                        401 -> "توکن دسترسی معتبر نیست."
                        429 -> "تعداد درخواست‌ها بیش از حد مجاز است."
                        503 -> "سرویس یا مسیر در دسترس نیست."
                        else -> "دریافت اطلاعات ناموفق بود. تنظیمات اتصال را بررسی کنید."
                    }
                } finally { busy = false }
            }
        }
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            AndroidView(factory = { mapView }, modifier = Modifier.fillMaxWidth().weight(0.43f).testTag(if (mapReady) "map-ready" else "map-loading"))
            Column(Modifier.fillMaxWidth().weight(0.57f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("راه‌وانه", style = MaterialTheme.typography.headlineSmall)
                Text(if (roadData == null) "نقشه پایه هنوز دریافت نشده است." else if (showingOfflineMap) "نقشه ذخیره‌شده؛ احتمال قدیمی بودن" else "معابر نقشه محلی", modifier = Modifier.testTag("roads-status"), style = MaterialTheme.typography.bodySmall)
                Text("© OpenStreetMap contributors", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(base, { base = it; plan = null; places = emptyList(); roadData = null }, label = { Text("آدرس سرور") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("server"))
                OutlinedTextField(token, { token = it; plan = null; places = emptyList(); roadData = null }, label = { Text("توکن دسترسی") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("token"))
                OutlinedButton(modifier = Modifier.testTag("load-roads"), enabled = !busy && token.isNotBlank(), onClick = {
                    val address = base
                    val secret = token
                    launchRequest({ RouteApi(address, secret, BuildConfig.DEBUG).roads() }) {
                        roadData = it as RoadMap
                        showingOfflineMap = false
                    }
                }) { Text("دریافت نقشه محلی") }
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = targetOrigin, onClick = { targetOrigin = true }, label = { Text("انتخاب مبدا") }, enabled = !busy)
                    FilterChip(selected = !targetOrigin, onClick = { targetOrigin = false }, label = { Text("انتخاب مقصد") }, enabled = !busy)
                }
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
                Row {
                    Checkbox(checked = offlineSearch, enabled = !busy,
                        onCheckedChange = { offlineSearch = it; places = emptyList(); message = "" },
                        modifier = Modifier.testTag("offline-search"))
                    Text("جستجو در فهرست ذخیره‌شده؛ احتمال قدیمی بودن", modifier = Modifier.weight(1f))
                }
                OutlinedTextField(query, { query = it.take(120); places = emptyList() }, label = { Text("جستجوی مکان") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("query"))
                Row {
                    Checkbox(checked = preferNearby && parseCoordinate(origin) != null,
                        enabled = !busy && parseCoordinate(origin) != null,
                        onCheckedChange = { preferNearby = it; places = emptyList() })
                    Text("مرتب‌سازی بر اساس نزدیکی به مبدا", modifier = Modifier.weight(1f))
                }
                Button(enabled = !busy && query.trim().length >= 2 && (offlineSearch || token.isNotBlank()), onClick = {
                    val q = query
                    val address = base
                    val secret = token
                    val near = if (preferNearby) parseCoordinate(origin) else null
                    val local = offlineSearch
                    launchRequest({
                        if (local) placeCache.read()?.search(q.trim(), near)
                        else RouteApi(address, secret, BuildConfig.DEBUG).search(q, near)
                    }, local = local) { result ->
                        @Suppress("UNCHECKED_CAST")
                        val found = result as List<Place>?
                        places = found.orEmpty()
                        if (found == null) message = "فهرست مکان‌های آفلاین موجود نیست."
                        else if (places.isEmpty()) message = "مکانی پیدا نشد."
                    }
                }) { Text("جستجو") }
                for (place in places) {
                    OutlinedButton(enabled = !busy, onClick = { choose(place.point) }, modifier = Modifier.fillMaxWidth()) {
                                                Text(place.name + when (place.kind) {
                            "road" -> " (نقطه روی معبر)"
                            "address" -> " (پلاک ثبت‌شده؛ ورودی تأیید نشده)"
                            else -> ""
                        })
                    }
                }
                OutlinedTextField(origin, { origin = it; plan = null }, label = { Text("مبدا (عرض، طول)") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("origin"))
                OutlinedButton(enabled = !busy, onClick = ::requestLocation) { Text("موقعیت فعلی برای مبدا") }
                if (gpsStatus.isNotEmpty()) Text(gpsStatus, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(destination, { destination = it; plan = null }, label = { Text("مقصد (عرض، طول)") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("destination"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = penalty == 0, onClick = { penalty = 0; plan = null }, label = { Text("کمترین زمان") }, enabled = !busy)
                    FilterChip(selected = penalty == 60, onClick = { penalty = 60; plan = null }, label = { Text("زمان و فاصله") }, enabled = !busy)
                }
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("plan-route"), onClick = {
                    val a = parseCoordinate(origin)
                    val b = parseCoordinate(destination)
                    val address = base
                    val secret = token
                    val cost = penalty
                    plan = null
                    if (a == null || b == null || a == b || secret.isBlank()) {
                        message = "مختصات متفاوت و توکن معتبر وارد کنید."
                    } else launchRequest({ RouteApi(address, secret, BuildConfig.DEBUG).plan(a, b, cost) }) {
                        val result = it as Plan
                        plan = result
                        selected = result.ranking.first().index
                    }
                }) { Text(if (busy) "در حال دریافت اطلاعات…" else "مقایسه مسیرها") }
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
                plan?.let { result ->
                    for (score in result.ranking) {
                        val route = result.routes[score.index]
                        FilterChip(modifier = Modifier.testTag("route-" + score.index), selected = selected == score.index, onClick = { selected = score.index },
                            label = { Text(String.format(Locale.US, "%.1f km | %.1f min | %s", route.distance / 1000, route.duration / 60, route.provider)) })
                    }
                    Text("زمان‌ها تخمینی هستند؛ ترافیک زنده و محدودیت معابر تأیید نشده‌اند.", style = MaterialTheme.typography.bodySmall)
                    if (BuildConfig.GPS_PREVIEW) {
                        OutlinedButton(
                            enabled = !busy,
                            modifier = Modifier.testTag("gps-preview"),
                            onClick = {
                                if (previewActive) stopGpsPreview()
                                else startGpsPreview(result.routes[selected].geometry)
                            },
                        ) {
                            Text(if (previewActive) "توقف پایش محلی GPS" else "شروع آزمایشی پایش محلی GPS")
                        }
                        if (previewStatus.isNotEmpty()) Text(previewStatus)
                    }
                    val maneuvers = result.routes[selected].maneuvers
                    var expanded by remember(result, selected) { mutableStateOf(false) }
                    if (maneuvers.isNotEmpty()) {
                        OutlinedButton(onClick = { expanded = !expanded; if (!expanded) stopSpeechPreview() }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (expanded) "بستن پیش‌نمایش مسیر" else "پیش‌نمایش مراحل مسیر")
                        }
                        if (expanded) {
                            Text("فقط برای بررسی پیش از حرکت؛ راهنمای زنده نیست.", style = MaterialTheme.typography.bodySmall)
                            if (BuildConfig.VOICE_PREVIEW && !previewActive && !busy) {
                                val sample = maneuvers.drop(1).firstNotNullOfOrNull(::maneuverSpeechText)
                                if (sample != null) {
                                    OutlinedButton(onClick = { playSpeechPreview(sample) }) {
                                        Text("پخش نمونه صوتی فارسی")
                                    }
                                    if (speechStatus.isNotEmpty()) Text(speechStatus)
                                }
                            }
                            for (step in maneuvers.take(50)) {
                                Text(maneuverLabel(step), style = MaterialTheme.typography.bodyMedium)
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
        }
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); activityResumed = true; mapView.onResume() }
    override fun onPause() {
        activityResumed = false
        stopSpeechPreview()
        stopGpsPreview()
        locationRequest?.cancel()
        locationRequest = null
        mapView.onPause()
        super.onPause()
    }
    override fun onStop() { mapView.onStop(); super.onStop() }
    override fun onDestroy() { stopSpeechPreview(); mapView.onDestroy(); super.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }
}
