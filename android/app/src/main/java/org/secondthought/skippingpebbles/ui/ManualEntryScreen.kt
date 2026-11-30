package org.secondthought.skippingpebbles.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.Workout
import org.secondthought.skippingpebbles.ui.theme.Muted
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ManualEntryScreen(units: Units, onBack: () -> Unit, onSave: (Workout) -> Unit) {
    val context = LocalContext.current
    var activity by remember { mutableStateOf(ActivityType.TREADMILL_RUN) }
    var h by remember { mutableStateOf("") }
    var m by remember { mutableStateOf("") }
    var s by remember { mutableStateOf("") }
    var dist by remember { mutableStateOf("") }
    var steps by remember { mutableStateOf("") }
    var startMs by remember { mutableLongStateOf(System.currentTimeMillis() - 30 * 60_000L) }

    val durSec = (h.toLongOrNull() ?: 0) * 3600 + (m.toLongOrNull() ?: 0) * 60 + (s.toLongOrNull() ?: 0)
    val distM = (dist.toDoubleOrNull() ?: 0.0) * units.meters
    val valid = durSec > 0 && distM > 0

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Log workout") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState())) {
            SectionHeader("Activity")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActivityType.entries.forEach { a ->
                    FilterChip(selected = a == activity, onClick = { activity = a }, label = { Text(a.label) })
                }
            }

            SectionHeader("Started")
            val df = SimpleDateFormat("EEE, MMM d  h:mm a", Locale.getDefault())
            OutlinedButton(onClick = {
                val c = Calendar.getInstance().apply { timeInMillis = startMs }
                DatePickerDialog(context, { _, y, mo, d ->
                    c.set(y, mo, d)
                    TimePickerDialog(context, { _, hh, mm ->
                        c.set(Calendar.HOUR_OF_DAY, hh); c.set(Calendar.MINUTE, mm)
                        startMs = c.timeInMillis
                    }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), false).show()
                }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
            }) { Text(df.format(Date(startMs))) }

            SectionHeader("Duration")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField(h, { h = it }, "h", Modifier.weight(1f))
                NumField(m, { m = it }, "min", Modifier.weight(1f))
                NumField(s, { s = it }, "sec", Modifier.weight(1f))
            }

            SectionHeader("Distance")
            OutlinedTextField(
                dist, { dist = it }, suffix = { Text(units.label) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )

            SectionHeader("Steps (optional)")
            NumField(steps, { steps = it }, "steps", Modifier.fillMaxWidth())

            Button(
                enabled = valid,
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                onClick = {
                    onSave(
                        Workout(
                            id = UUID.randomUUID().toString(),
                            activity = activity,
                            startTime = startMs,
                            endTime = startMs + durSec * 1000,
                            activeSec = durSec,
                            distanceM = distM,
                            steps = steps.toLongOrNull() ?: 0,
                            manualEntry = true,
                        )
                    )
                },
            ) { Text("Save") }
            if (!valid) Text("Enter a duration and distance.", color = Muted, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun NumField(v: String, onChange: (String) -> Unit, suffix: String, modifier: Modifier) {
    OutlinedTextField(
        v, { onChange(it.filter(Char::isDigit)) },
        suffix = { Text(suffix) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier,
    )
}
