package io.rahvane.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.round

internal val PlannerColors = lightColorScheme(
    primary = Color(0xFF176B51),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8EEE3),
    onPrimaryContainer = Color(0xFF113E30),
    secondary = Color(0xFF506A61),
    background = Color(0xFFF5F7F4),
    surface = Color.White,
    surfaceVariant = Color(0xFFE7EDE8),
    onSurface = Color(0xFF1C2823),
    onSurfaceVariant = Color(0xFF4A5D54),
    outline = Color(0xFF74867C),
    outlineVariant = Color(0xFFD2DDD5),
    error = Color(0xFF9E3029),
)

internal val PlannerNightColors = darkColorScheme(
    primary = Color(0xFF8EDABB),
    onPrimary = Color(0xFF103C2D),
    primaryContainer = Color(0xFF245441),
    onPrimaryContainer = Color(0xFFD4F5E5),
    secondary = Color(0xFFB5CCC0),
    background = Color(0xFF111C17),
    surface = Color(0xFF192720),
    surfaceVariant = Color(0xFF293C32),
    onSurface = Color(0xFFE5EEE8),
    onSurfaceVariant = Color(0xFFC0D2C7),
    outline = Color(0xFF8FA89A),
    outlineVariant = Color(0xFF3B5146),
    error = Color(0xFFFFB4AB),
)

internal fun localDigits(value: String): String = value.map {
    when (it) {
        in '0'..'9' -> "۰۱۲۳۴۵۶۷۸۹"[it - '0']
        '.' -> '٫'
        else -> it
    }
}.joinToString("")

internal fun formatEta(seconds: Double): String =
    if (seconds < 60) "کمتر از یک دقیقه"
    else localDigits(String.format(Locale.US, "%.0f", round(seconds / 60))) + " دقیقه"

internal fun formatDistance(meters: Double): String =
    if (meters < 1000) localDigits(String.format(Locale.US, "%.0f", meters)) + " متر"
    else localDigits(String.format(Locale.US, "%.1f", meters / 1000)) + " کیلومتر"

internal fun recommendationLabel(reason: String?): String? = when (reason) {
    "only_candidate" -> "تنها مسیر دریافتی"
    "input_order_tiebreak" -> "امتیاز برابر؛ ترتیب ورودی"
    "distance_preference_tradeoff" -> "ترجیح فاصله کمتر با توجه به زمان"
    "lowest_cost" -> "کمترین هزینه مقایسه"
    else -> null
}

@Composable
internal fun SectionHeading(title: String, description: String? = null) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    if (description != null) {
        Text(description, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun RouteOption(
    route: Route, index: Int, recommended: Boolean, selected: Boolean,
    enabled: Boolean, onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("route-" + index).selectable(
            selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect,
        ),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.primaryContainer else colors.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp,
            if (selected) colors.primary else colors.outlineVariant),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RadioButton(selected = selected, enabled = enabled, onClick = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (recommended) Text("پیشنهاد موتور", color = colors.primary,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(formatEta(route.duration), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                Text(formatDistance(route.distance), style = MaterialTheme.typography.bodyMedium)
                Text(when (route.provider) {
                    "valhalla" -> "موتور مستقل Valhalla"
                    "valhalla_offline" -> "محاسبه روی گوشی · Valhalla"
                    else -> route.provider
                },
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
