package org.secondthought.skippingpebbles.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Shares a workout as GPX (for map tools) or as the app's full JSON (for replaying). */
object WorkoutExport {
    fun toGpx(w: Workout): String {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val name = "${activityTitle(w.activity, w.intervals)} ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(w.startTime))}"
        fun trk(title: String, pts: List<TrackPoint>) = buildString {
            if (pts.isEmpty()) return@buildString
            append("  <trk><name>").append(xml(title)).append("</name><trkseg>\n")
            pts.forEach { p ->
                append("    <trkpt lat=\"").append(p.lat).append("\" lon=\"").append(p.lon).append("\">")
                p.alt?.let { append("<ele>").append(String.format(Locale.US, "%.1f", it)).append("</ele>") }
                append("<time>").append(iso.format(Date(p.time))).append("</time>")
                append("</trkpt>\n")
            }
            append("  </trkseg></trk>\n")
        }
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<gpx version=\"1.1\" creator=\"Skipping Pebbles\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
            append("  <metadata><name>").append(xml(name)).append("</name><time>").append(iso.format(Date(w.startTime))).append("</time></metadata>\n")
            append(trk("$name (filtered)", w.points))
            append(trk("$name (raw GPS)", w.rawPoints))
            append("</gpx>\n")
        }
    }

    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun fileBase(w: Workout) =
        "skipping-pebbles-${w.activity.name.lowercase()}-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(w.startTime))}"

    fun shareGpx(context: Context, w: Workout) =
        share(context, "${fileBase(w)}.gpx", toGpx(w), "application/gpx+xml")

    fun shareJson(context: Context, w: Workout) =
        share(context, "${fileBase(w)}.json", WorkoutRepository.toJson(w).toString(2), "application/json")

    private fun share(context: Context, fileName: String, content: String, mime: String) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // keep only the latest export
        val file = File(dir, fileName).apply { writeText(content) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, fileName)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Export workout").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
