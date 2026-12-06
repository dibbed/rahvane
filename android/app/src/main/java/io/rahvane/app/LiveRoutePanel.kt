package io.rahvane.app

import android.os.SystemClock
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun LiveRoutePanel(
    route: Route,
    fix: GpsFix?,
    destination: Coordinate,
    base: String,
    token: String,
    penalty: Int,
    gpsMessage: String,
    onMarker: (Coordinate?) -> Unit,
    onReroute: (Plan, Coordinate) -> Unit,
    onStop: () -> Unit
) {
    val context = LocalContext.current
    val monitor = remember(route) { RouteMonitor(route.geometry) }
    val gate = remember { RerouteGate() }
    val progress = remember(route) { RouteProgress(route.geometry, route.maneuvers) }
    var cue by remember(route) { mutableStateOf<NextCue?>(null) }
    var spokenStep by remember(route) { mutableStateOf<Int?>(null) }
    var warnedOutside by remember(route) { mutableStateOf(false) }
    var status by remember(route) { mutableStateOf(RouteStatus.UNCERTAIN) }
    var accepted by remember(route) { mutableStateOf<GpsFix?>(null) }
    var autoReroute by remember { mutableStateOf(false) }
    var voiceEnabled by remember { mutableStateOf(false) }
    var speaker by remember { mutableStateOf<TextToSpeech?>(null) }
    var voiceReady by remember { mutableStateOf(false) }
    var voiceMessage by remember { mutableStateOf("") }
    var request by remember { mutableStateOf<GpsFix?>(null) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(fix, monitor) {
        val sample = fix
        if (sample == null) {
            monitor.resetEvidence()
            progress.reset()
            cue = null
            status = RouteStatus.UNCERTAIN
            accepted = null
            onMarker(null)
            return@LaunchedEffect
        }
        val now = SystemClock.elapsedRealtime()
        status = monitor.update(sample, now)
        cue = progress.update(sample, now, status)
        accepted = sample.takeIf { freshFix(it, now) }
        onMarker(accepted?.point)
        delay((10_001L - (now - sample.elapsedMs)).coerceIn(0L, 10_001L))
        monitor.resetEvidence()
        progress.reset()
        cue = null
        status = RouteStatus.UNCERTAIN
        accepted = null
        onMarker(null)
    }

    LaunchedEffect(accepted, status, autoReroute, request) {
        val sample = accepted
        if (autoReroute && request == null && sample != null &&
            gate.admit(status, sample, SystemClock.elapsedRealtime())) request = sample
    }

    LaunchedEffect(request) {
        val sample = request ?: return@LaunchedEffect
        error = ""
        try {
            val result = withContext(Dispatchers.IO) {
                RouteApi(base, token, BuildConfig.DEBUG).plan(sample.point, destination, penalty)
            }
            if (result.routes[result.ranking.first().index].geometry.size > 20_000) {
                error = "مسیر جدید برای پایش محلی بیش از حد طولانی است."
            } else {
                onReroute(result, sample.point)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "مسیر جدید دریافت نشد؛ مسیر قبلی فقط برای مشاهده باقی مانده است."
        } finally {
            request = null
        }
    }

    DisposableEffect(voiceEnabled) {
        var active = true
        var engine: TextToSpeech? = null
        if (voiceEnabled) {
            voiceMessage = "در حال بررسی صدای فارسی روی گوشی…"
            engine = TextToSpeech(context) { result ->
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (active) {
                        val tts = engine
                        val voice = if (result == TextToSpeech.SUCCESS) tts?.voices?.firstOrNull {
                            it.locale.language == "fa" && !it.isNetworkConnectionRequired &&
                                !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                        } else null
                        voiceReady = voice != null && tts?.setVoice(voice) == TextToSpeech.SUCCESS
                        speaker = if (voiceReady) tts else null
                        voiceMessage = if (voiceReady) "صدای فارسی آفلاین فعال است."
                            else "صدای فارسی آفلاین در دستگاه در دسترس نیست."
                    }
                }
            }
        }
        onDispose {
            active = false
            engine?.stop()
            engine?.shutdown()
            speaker = null
            voiceReady = false
        }
    }

    LaunchedEffect(status, voiceReady, cue) {
        val next = cue
        if (!voiceReady) return@LaunchedEffect
        if (status == RouteStatus.OFF_ROUTE) {
            if (!warnedOutside) {
                speaker?.speak("احتمال خروج از مسیر", TextToSpeech.QUEUE_FLUSH, null, "off-route")
                warnedOutside = true
            }
        } else {
            warnedOutside = false
            if (status != RouteStatus.NEAR_ROUTE || next == null) {
                speaker?.stop()
            } else if (next.index != spokenStep && next.remainingM in 70.0..180.0 &&
                next.maneuver.kind !in listOf("depart", "arrive", "new name") &&
                maneuverLabel(next.maneuver) != "دستور این مرحله قابل نمایش نیست") {
                val metres = (next.remainingM / 10).toInt() * 10
                speaker?.speak("حدود $metres متر دیگر، " + maneuverLabel(next.maneuver),
                    TextToSpeech.QUEUE_FLUSH, null, "step-" + next.index)
                spokenStep = next.index
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("پایش آزمایشی مسیر", style = MaterialTheme.typography.titleLarge)
        Text(when (status) {
            RouteStatus.NEAR_ROUTE -> "موقعیت نزدیک مسیر است؛ تطبیق خیابان تأیید نشده."
            RouteStatus.OFF_ROUTE -> "احتمال خروج از مسیر"
            RouteStatus.UNCERTAIN -> "موقعیت نامطمئن یا در انتظار GPS"
        }, modifier = Modifier.testTag("live-status"), style = MaterialTheme.typography.titleMedium)
        if (gpsMessage.isNotBlank()) Text(gpsMessage)
        Text("این قابلیت هنوز برای راهنمایی حین رانندگی اعتبارسنجی نشده است.")
        cue?.let { next ->
            Text("مرحله بعدی احتمالی: " + maneuverLabel(next.maneuver), style = MaterialTheme.typography.titleMedium)
            Text(String.format(Locale.US, "حدود %.0f متر روی مسیر", next.remainingM))
        }
        Row {
            Checkbox(
                checked = autoReroute, enabled = request == null,
                onCheckedChange = { autoReroute = it }, modifier = Modifier.testTag("auto-reroute")
            )
            Text("بازدرخواست خودکار مسیر؛ موقعیت فعلی برای سرور ارسال می‌شود.", modifier = Modifier.weight(1f))
        }
        Row {
            Checkbox(checked = voiceEnabled, onCheckedChange = { voiceEnabled = it })
            Text("راهنمای صوتی آزمایشی و هشدار خروج از مسیر با صدای آفلاین فارسی", modifier = Modifier.weight(1f))
        }
        if (voiceEnabled) Text(voiceMessage)
        if (request != null) {
            Text("در حال دریافت مسیر جدید…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Button(onClick = onStop, modifier = Modifier.fillMaxWidth().testTag("stop-monitoring")) {
            Text("پایان پایش")
        }
    }
}
