package org.secondthought.skippingpebbles.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.IntervalPlan
import org.secondthought.skippingpebbles.data.ReadoutMode
import org.secondthought.skippingpebbles.data.ReadoutStat
import org.secondthought.skippingpebbles.data.Settings
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.ui.theme.Muted
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: Settings, hcGranted: Boolean, onRequestHealthConnect: () -> Unit, onBack: () -> Unit) {
    var units by remember { mutableStateOf(settings.units) }
    var mode by remember { mutableStateOf(settings.readoutMode) }
    var rDist by remember { mutableStateOf(settings.readoutDistance.fmt()) }
    var rMin by remember { mutableStateOf(settings.readoutMinutes.toString()) }
    var stats by remember { mutableStateOf(settings.readoutStats) }
    var autoLap by remember { mutableStateOf(settings.autoLapDistance.fmt()) }
    var hc by remember { mutableStateOf(settings.healthConnectEnabled) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
            SectionHeader("Units")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Units.entries.forEach { u ->
                    FilterChip(u == units, { units = u; settings.units = u }, label = { Text(if (u == Units.MILES) "Miles" else "Kilometers") })
                }
            }

            SectionHeader("Audio readouts")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ReadoutMode.OFF to "Off", ReadoutMode.DISTANCE to "By distance", ReadoutMode.TIME to "By time").forEach { (m, l) ->
                    FilterChip(m == mode, { mode = m; settings.readoutMode = m }, label = { Text(l) })
                }
            }
            when (mode) {
                ReadoutMode.DISTANCE -> DecimalField("Every", rDist, units.label) {
                    rDist = it; it.toDoubleOrNull()?.takeIf { v -> v > 0 }?.let { v -> settings.readoutDistance = v }
                }
                ReadoutMode.TIME -> DecimalField("Every", rMin, "min") {
                    rMin = it; it.toIntOrNull()?.takeIf { v -> v > 0 }?.let { v -> settings.readoutMinutes = v }
                }
                ReadoutMode.OFF -> {}
            }
            if (mode != ReadoutMode.OFF) {
                Text("Announce:", color = Muted, modifier = Modifier.padding(top = 8.dp))
                ReadoutStat.entries.forEach { st ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(st in stats, { on ->
                            stats = if (on) stats + st else stats - st
                            settings.readoutStats = stats
                        })
                        Text(st.label)
                    }
                }
            }

            SectionHeader("Laps")
            DecimalField("Auto-lap every", autoLap, units.label, help = "0 turns auto-lap off. UP on the watch marks a manual lap.") {
                autoLap = it; it.toDoubleOrNull()?.takeIf { v -> v >= 0 }?.let { v -> settings.autoLapDistance = v }
            }

            SectionHeader("Intervals")
            Text(
                "Run Intervals and Treadmill Intervals alternate running and walking. " +
                    "The watch counts down each one and vibrates before the switch.",
                color = Muted,
            )
            var ivRun by remember { mutableStateOf(settings.intervals.runSec.toString()) }
            var ivWalk by remember { mutableStateOf(settings.intervals.walkSec.toString()) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DecimalField("Run", ivRun, "sec", Modifier.weight(1f)) {
                    ivRun = it.filter(Char::isDigit)
                    ivRun.toIntOrNull()?.takeIf { x -> x in IntervalPlan.MIN_SEC..IntervalPlan.MAX_SEC }
                        ?.let { x -> settings.intervals = settings.intervals.copy(runSec = x) }
                }
                DecimalField("Walk", ivWalk, "sec", Modifier.weight(1f)) {
                    ivWalk = it.filter(Char::isDigit)
                    ivWalk.toIntOrNull()?.takeIf { x -> x in IntervalPlan.MIN_SEC..IntervalPlan.MAX_SEC }
                        ?.let { x -> settings.intervals = settings.intervals.copy(walkSec = x) }
                }
            }

            SectionHeader("Steps per ${units.label}")
            Text(
                "Used to check GPS distance against your watch's steps, and for treadmill distance. " +
                    "Walk and Run are a starting point: each workout fine-tunes its own stride from GPS. " +
                    "Treadmill values update when you correct a treadmill workout's distance.",
                color = Muted,
            )
            listOf(
                listOf(ActivityType.WALK, ActivityType.RUN),
                listOf(ActivityType.TREADMILL_WALK, ActivityType.TREADMILL_RUN),
            ).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { a ->
                        // Stored as stride length; shown as steps per mile/km.
                        var v by remember(units) { mutableStateOf(Math.round(units.meters / settings.strideM(a)).toString()) }
                        DecimalField(a.label, v, "steps", Modifier.weight(1f)) {
                            v = it.filter(Char::isDigit)
                            v.toIntOrNull()?.takeIf { x -> x in 300..10000 }?.let { x -> settings.setStrideM(a, units.meters / x) }
                        }
                    }
                }
            }

            SectionHeader("Health Connect")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Save workouts to Health Connect", Modifier.weight(1f))
                Switch(hc, { hc = it; settings.healthConnectEnabled = it })
            }
            Text(
                if (hcGranted) "Permissions granted. Workouts sync to Google Fit / Fitbit through Health Connect."
                else "Permissions not granted yet.",
                color = Muted,
            )
            if (hc && !hcGranted) OutlinedButton(onClick = onRequestHealthConnect, Modifier.padding(vertical = 8.dp)) {
                Text("Grant Health Connect access")
            }
            Text("", Modifier.padding(bottom = 32.dp))
        }
    }
}

@Composable
private fun DecimalField(
    label: String, value: String, suffix: String, modifier: Modifier = Modifier.fillMaxWidth(),
    help: String? = null, onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value, onChange,
        label = { Text(label) },
        suffix = { Text(suffix) },
        supportingText = help?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = modifier.padding(top = 8.dp),
    )
}

private fun Double.fmt() = if (this == Math.floor(this)) String.format(Locale.US, "%.1f", this) else toString()
