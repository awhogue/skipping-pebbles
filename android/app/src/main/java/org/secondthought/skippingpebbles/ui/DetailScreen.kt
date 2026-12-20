package org.secondthought.skippingpebbles.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.secondthought.skippingpebbles.data.Format
import org.secondthought.skippingpebbles.data.IntervalSummary
import org.secondthought.skippingpebbles.data.title
import org.secondthought.skippingpebbles.data.WorkoutExport
import org.secondthought.skippingpebbles.data.WorkoutProfile
import org.secondthought.skippingpebbles.tracking.WorkoutReplay
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.secondthought.skippingpebbles.data.usesStepFusion
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.Workout
import org.secondthought.skippingpebbles.ui.theme.Accent
import org.secondthought.skippingpebbles.ui.theme.Background
import org.secondthought.skippingpebbles.ui.theme.StartGreen
import org.secondthought.skippingpebbles.ui.theme.Muted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    w: Workout,
    units: Units,
    promptCorrection: Boolean,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    onCorrectDistance: (meters: Double) -> Unit,
) {
    var showCorrect by remember { mutableStateOf(promptCorrection && w.activity.indoor) }
    var confirmDelete by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var mapExpanded by remember { mutableStateOf(false) }
    val profile by produceState<WorkoutProfile?>(null, w) {
        // Replaying an older workout to rebuild its distance timeline takes a moment.
        value = withContext(Dispatchers.Default) { WorkoutProfile.of(w, WorkoutReplay.distanceSamples(w)) }
    }
    val scroll = rememberScrollState()
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete") }
                    if (!w.manualEntry) {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (w.points.isNotEmpty() || w.rawPoints.isNotEmpty()) DropdownMenuItem(
                                text = { Text("Export GPX") },
                                onClick = { menuOpen = false; WorkoutExport.shareGpx(context, w) },
                            )
                            DropdownMenuItem(
                                text = { Text("Export data (JSON)") },
                                onClick = { menuOpen = false; WorkoutExport.shareJson(context, w) },
                            )
                        }
                    }
                },
                // Transparent over the map; solid once content scrolls underneath.
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (scroll.value > 0) Background else Color.Transparent),
            )
        },
    ) { pad ->
        if (mapExpanded) {
            Dialog(
                onDismissRequest = { mapExpanded = false },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                Box(Modifier.fillMaxSize()) {
                    RouteMap(w.points, Modifier.fillMaxSize(), interactive = true)
                    IconButton(
                        onClick = { mapExpanded = false },
                        modifier = Modifier.statusBarsPadding().padding(8.dp).background(Color(0x99000000), CircleShape),
                    ) { Icon(Icons.Default.Close, "Close map", tint = Color.White) }
                }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            if (w.points.size >= 2) {
                Box(Modifier.fillMaxWidth().height(380.dp)) {
                    RouteMap(w.points, Modifier.fillMaxSize(), interactive = false)
                    // Transparent layer above the map catches the tap (the map itself ignores gestures).
                    Box(Modifier.fillMaxSize().clickable(onClickLabel = "Expand map") { mapExpanded = true })
                    Icon(Icons.Default.Fullscreen, null, tint = Color.White,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)
                            .background(Color(0x99000000), CircleShape).padding(6.dp))
                }
            } else {
                Box(Modifier.padding(pad))
            }
            Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                val df = SimpleDateFormat("EEEE, MMM d 'at' h:mm a", Locale.getDefault())
                Text("${Format.distance(w.distanceM, units)}${units.label} ${w.title}", fontSize = 26.sp)
                Text(df.format(Date(w.startTime)), color = Muted, fontSize = 20.sp)
                if (w.manualEntry) Text("Manual entry", color = Muted)

                SectionHeader("Summary")
                StatGrid(
                    buildList {
                        add(Format.distance(w.distanceM, units) to "Distance\n(${units.label})")
                        add(Format.duration(w.activeSec) to "Duration")
                        add(Format.pace(w.avgPaceSecPerUnit(units)) to "Avg Pace\n(${units.paceLabel})")
                        if (w.steps > 0) add(w.steps.toString() to "Steps")
                    }
                )

                // How the step cross-check compares with each source alone (helps tuning).
                if (w.activity.usesStepFusion && w.gpsOnlyM > 0) {
                    val parts = buildList {
                        add("GPS only ${Format.distance(w.gpsOnlyM, units)}")
                        if (w.steps > 0 && w.strideM > 0) add("steps × stride ${Format.distance(w.steps * w.strideM, units)}")
                    }
                    Text(parts.joinToString(" · ") + " ${units.label}", color = Muted, modifier = Modifier.padding(top = 4.dp))
                }

                profile?.let { ProfileCharts(it, units) }

                if (w.activity.indoor) {
                    OutlinedButton(onClick = { showCorrect = true }, Modifier.padding(top = 8.dp)) {
                        Text("Correct distance")
                    }
                }

                IntervalSummary.of(w)?.let { iv ->
                    SectionHeader("Intervals")
                    Text("${iv.reps} rounds of ${w.intervals!!.label} run/walk", color = Muted,
                        modifier = Modifier.padding(bottom = 4.dp))
                    for ((label, sec, m) in listOf(Triple("Run", iv.runSec, iv.runM), Triple("Walk", iv.walkSec, iv.walkM))) {
                        val pace = if (m > 10) (sec / m * units.meters).toLong() else 0
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(0.8f), color = if (label == "Run") StartGreen else Accent)
                            Text(Format.distance(m, units), Modifier.weight(1f))
                            Text(Format.duration(sec), Modifier.weight(1f))
                            Text("${Format.pace(pace)} /${units.label}", Modifier.weight(1.2f), color = Muted)
                        }
                    }
                }

                if (w.laps.size > 1) {
                    SectionHeader("Laps")
                    var prev = org.secondthought.skippingpebbles.data.Split(0.0, 0)
                    w.laps.forEachIndexed { i, l ->
                        val d = l.distanceM - prev.distanceM
                        val t = l.elapsedSec - prev.elapsedSec
                        val pace = if (d > 10) (t / d * units.meters).toLong() else 0
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}${if (l.manual) " •" else ""}", Modifier.weight(0.5f), color = Muted)
                            Text(Format.distance(d, units), Modifier.weight(1f))
                            Text(Format.duration(t), Modifier.weight(1f))
                            Text("${Format.pace(pace)} /${units.label}", Modifier.weight(1.2f), color = Muted)
                        }
                        prev = l
                    }
                }
            }
        }
    }

    if (showCorrect) {
        var text by remember { mutableStateOf(Format.distance(w.distanceM, units)) }
        AlertDialog(
            onDismissRequest = { showCorrect = false },
            title = { Text("Treadmill distance") },
            text = {
                Column {
                    Text("Enter the distance shown on the treadmill. Your stride length will be recalibrated from it.", color = Muted)
                    OutlinedTextField(
                        value = text, onValueChange = { text = it },
                        suffix = { Text(units.label) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    text.toDoubleOrNull()?.takeIf { it > 0 }?.let { onCorrectDistance(it * units.meters) }
                    showCorrect = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showCorrect = false }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete workout?") },
            text = { Text("This removes it from Skipping Pebbles. Records already written to Health Connect stay there.") },
            confirmButton = { Button(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProfileCharts(p: WorkoutProfile, units: Units) {
    var selected by remember(p) { mutableStateOf<Double?>(null) }
    val xMax = p.totalM
    val xTicks = niceTicks(0.0, xMax / units.meters, 4).filter { it > 0 }.map { it * units.meters }
    val xLabel = { m: Double ->
        val v = m / units.meters
        (if (v >= 10 || v == Math.floor(v)) "%.0f" else "%.1f").format(Locale.US, v) + " " + units.label
    }

    // Pace in seconds per unit; robust range so a stop or GPS blip doesn't flatten the line.
    val pace = p.pace.map { (x, spm) -> x to spm?.let { it * units.meters } }
    val sorted = pace.mapNotNull { it.second }.sorted()
    if (sorted.size >= 10) {
        val lo = sorted[sorted.size / 20]
        val hi = sorted[sorted.size * 19 / 20]
        val stepSec = listOf(15.0, 30.0, 60.0, 120.0, 300.0, 600.0).first { (hi - lo) / it <= 4 }
        val yLo = Math.floor(lo / stepSec) * stepSec
        val yHi = Math.ceil(hi / stepSec) * stepSec
        val ticks = generateSequence(yLo) { it + stepSec }.takeWhile { it <= yHi + 1e-6 }.toList()
        SectionHeader("Pace")
        ProfileChart(
            title = "",
            summary = "${units.paceLabel} · drag to inspect",
            points = pace,
            xMax = xMax,
            yRange = yLo..(if (yHi > yLo) yHi else yLo + stepSec),
            yTicks = ticks,
            yLabel = { Format.pace(it.toLong()) },
            xLabel = xLabel,
            xReadout = { "%.2f %s".format(Locale.US, it / units.meters, units.label) },
            xTicks = xTicks,
            color = PaceColor,
            invertY = true,
            selectedX = selected,
            onSelect = { selected = it },
        )
    }

    if (p.elevation.isNotEmpty()) {
        val toUnit = if (units == Units.MILES) 3.28084 else 1.0
        val uLabel = if (units == Units.MILES) "ft" else "m"
        val elev = p.elevation.map { (x, m) -> x to m * toUnit }
        val lo = elev.minOf { it.second!! }
        val hi = elev.maxOf { it.second!! }
        // At least 30 ft / 10 m of range, so a flat route looks flat.
        val minSpan = 10 * toUnit
        val mid = (lo + hi) / 2
        val yLo = minOf(lo, mid - minSpan / 2)
        val yHi = maxOf(hi, mid + minSpan / 2)
        SectionHeader("Elevation")
        ProfileChart(
            title = "",
            summary = "↑ %.0f  ↓ %.0f %s".format(Locale.US, p.gainM * toUnit, p.lossM * toUnit, uLabel),
            points = elev,
            xMax = xMax,
            yRange = yLo..yHi,
            yTicks = niceTicks(yLo, yHi, 3),
            yLabel = { if (kotlin.math.abs(it) < 0.5) "0 $uLabel" else "%+.0f %s".format(Locale.US, it, uLabel) },
            xLabel = xLabel,
            xReadout = { "%.2f %s".format(Locale.US, it / units.meters, units.label) },
            xTicks = xTicks,
            color = ElevationColor,
            invertY = false,
            selectedX = selected,
            onSelect = { selected = it },
        )
        Text("Relative to the start. GPS altitude is approximate.", color = Muted, fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp))
    }
}
