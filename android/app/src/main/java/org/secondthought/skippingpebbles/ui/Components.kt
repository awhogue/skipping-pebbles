package org.secondthought.skippingpebbles.ui

import android.graphics.Typeface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.secondthought.skippingpebbles.ui.theme.Muted

val Condensed = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))

@Composable
fun BigStat(value: String, label: String, modifier: Modifier = Modifier, size: TextUnit = 56.sp) {
    Column(modifier.padding(vertical = 8.dp)) {
        Text(value, fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = size, lineHeight = size)
        Text(label, color = Muted, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun StatGrid(stats: List<Pair<String, String>>, size: TextUnit = 56.sp) {
    Column {
        stats.chunked(2).forEach { row ->
            Row {
                row.forEach { (v, l) -> BigStat(v, l, Modifier.weight(1f), size) }
                if (row.size == 1) Column(Modifier.weight(1f)) {}
            }
        }
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier.padding(top = 24.dp, bottom = 8.dp),
        fontFamily = Condensed,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
    )
}
