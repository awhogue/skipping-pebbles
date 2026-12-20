package org.secondthought.skippingpebbles.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.Format
import org.secondthought.skippingpebbles.data.IntervalPlan
import org.secondthought.skippingpebbles.data.activityTitle
import org.secondthought.skippingpebbles.data.title
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.Workout
import org.secondthought.skippingpebbles.tracking.Snapshot
import org.secondthought.skippingpebbles.tracking.WorkoutController
import org.secondthought.skippingpebbles.tracking.WorkoutState
import org.secondthought.skippingpebbles.ui.theme.Accent
import org.secondthought.skippingpebbles.ui.theme.EndRed
import org.secondthought.skippingpebbles.ui.theme.StartGreen
import org.secondthought.skippingpebbles.ui.theme.Muted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SetupItem(val title: String, val detail: String, val action: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    live: Snapshot?,
    history: List<Workout>,
    units: Units,
    setup: List<SetupItem>,
    onStart: (ActivityType, intervals: Boolean) -> Unit,
    onOpen: (Workout) -> Unit,
    onManual: () -> Unit,
    onSettings: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Skipping Pebbles", fontFamily = Condensed, fontSize = 26.sp) },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") } },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp)) {
            items(setup) { s ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { s.action() },
                    colors = CardDefaults.cardColors(containerColor = EndRed.copy(alpha = 0.18f)),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(s.title, fontSize = 16.sp)
                        Text(s.detail, color = Muted, fontSize = 13.sp)
                    }
                }
            }
            item {
                if (live != null) LiveCard(live) else StartCard(onStart, onManual)
            }
            item { SectionHeader("History") }
            if (history.isEmpty()) item { Text("No workouts yet.", color = Muted) }
            items(history, key = { it.id }) { w ->
                HistoryRow(w, units) { onOpen(w) }
                HorizontalDivider(color = Muted.copy(alpha = 0.2f))
            }
        }
    }
}

@Composable
private fun StartCard(onStart: (ActivityType, Boolean) -> Unit, onManual: () -> Unit) {
    // Same order as the watch menu.
    val options = listOf(
        ActivityType.RUN to false, ActivityType.RUN to true,
        ActivityType.WALK to false, ActivityType.BIKE to false,
        ActivityType.TREADMILL_RUN to false, ActivityType.TREADMILL_RUN to true,
        ActivityType.TREADMILL_WALK to false,
    )
    Column {
        SectionHeader("Start a workout")
        Text("Start from your watch, or here:", color = Muted)
        Spacer(Modifier.padding(4.dp))
        options.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                row.forEach { (a, iv) ->
                    Button(onClick = { onStart(a, iv) }, modifier = Modifier.weight(1f)) {
                        Text(activityTitle(a, if (iv) IntervalPlan.DEFAULT else null), maxLines = 1)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        TextButton(onClick = onManual) {
            Icon(Icons.Default.Add, null)
            Spacer(Modifier.width(4.dp))
            Text("Log a workout manually")
        }
    }
}

@Composable
private fun LiveCard(s: Snapshot) {
    val u = s.units
    Column {
        val title = activityTitle(s.activity, s.intervals)
        SectionHeader(if (s.state == WorkoutState.PAUSED) "$title · paused" else title)
        s.interval?.let { ph ->
            Text(
                "${if (ph.run) "Run" else "Walk"} ${Format.duration(ph.remainingSec.toLong())}",
                color = if (ph.run) StartGreen else Accent, fontFamily = Condensed, fontSize = 56.sp,
            )
            Text("Round ${ph.rep} · ${s.intervals!!.label}", color = Muted)
        }
        StatGrid(
            listOf(
                Format.duration(s.activeSec) to "Duration",
                Format.distance(s.distanceM, u) to "Distance (${u.label})",
                Format.pace(s.avgPaceSecPerUnit) to "Avg pace (${u.paceLabel})",
                (if (s.activity.indoor) s.steps.toString() else Format.pace(s.paceSecPerUnit)) to
                    (if (s.activity.indoor) "Steps" else "Pace (${u.paceLabel})"),
            ),
            size = 44.sp,
        )
        if (s.gpsAcquiring) Text("Waiting for GPS…", color = Muted)
        if (s.gpsLost) Text("GPS signal lost", color = EndRed)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(onClick = { WorkoutController.togglePause() }, Modifier.weight(1f)) {
                Text(if (s.state == WorkoutState.PAUSED) "Resume" else "Pause")
            }
            OutlinedButton(onClick = { WorkoutController.lap() }, Modifier.weight(1f)) { Text("Lap") }
            Button(
                onClick = { WorkoutController.stop(save = true) }, Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = EndRed),
            ) { Text("Finish") }
        }
    }
}

@Composable
private fun HistoryRow(w: Workout, units: Units, onClick: () -> Unit) {
    val df = SimpleDateFormat("EEE, MMM d · h:mm a", Locale.getDefault())
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("${Format.distance(w.distanceM, units)}${units.label} ${w.title}", fontSize = 18.sp)
            Text(df.format(Date(w.startTime)), color = Muted, fontSize = 13.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Format.duration(w.activeSec), fontFamily = Condensed, fontSize = 20.sp)
            Text("${Format.pace(w.avgPaceSecPerUnit(units))} /${units.label}", color = Muted, fontSize = 13.sp)
        }
    }
}
