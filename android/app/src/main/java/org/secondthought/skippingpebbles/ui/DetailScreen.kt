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
import org.secondthought.skippingpebbles.data.WorkoutExport
import org.secondthought.skippingpebbles.data.usesStepFusion
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.Workout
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
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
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
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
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
                Text("${Format.distance(w.distanceM, units)}${units.label} ${w.activity.label}", fontSize = 26.sp)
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

                if (w.activity.indoor) {
                    OutlinedButton(onClick = { showCorrect = true }, Modifier.padding(top = 8.dp)) {
                        Text("Correct distance")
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
