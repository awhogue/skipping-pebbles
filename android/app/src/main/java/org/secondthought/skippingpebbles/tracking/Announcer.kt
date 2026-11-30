package org.secondthought.skippingpebbles.tracking

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.secondthought.skippingpebbles.data.Format
import org.secondthought.skippingpebbles.data.ReadoutStat
import org.secondthought.skippingpebbles.data.Units
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** Text-to-speech readouts that duck other audio while speaking. */
class Announcer(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .build()
    private var ready = false
    private val pending = mutableListOf<String>()
    private val outstanding = AtomicInteger(0)
    private var seq = 0

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            tts.language = Locale.getDefault()
            tts.setAudioAttributes(attrs)
            pending.forEach { speak(it) }
        }
        pending.clear()
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = release()
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = release()
        })
    }

    private fun release() {
        if (outstanding.decrementAndGet() <= 0) {
            outstanding.set(0)
            audio.abandonAudioFocusRequest(focus)
        }
    }

    fun speak(text: String) {
        if (!ready) { pending += text; return }
        if (outstanding.getAndIncrement() == 0) audio.requestAudioFocus(focus)
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "u${seq++}")
    }

    fun readout(s: Snapshot, stats: Set<ReadoutStat>, lastLap: EngineEvent.LapCompleted?) {
        val u = s.units
        val parts = ReadoutStat.entries.filter { it in stats }.map { stat ->
            when (stat) {
                ReadoutStat.DISTANCE -> "Distance ${Format.spokenDistance(s.distanceM, u)}"
                ReadoutStat.TOTAL_TIME -> "Time ${Format.spokenDuration(s.activeSec)}"
                ReadoutStat.LAP_TIME -> "Lap time ${Format.spokenDuration(lastLap?.lapSec ?: s.lapSec)}"
                ReadoutStat.PACE -> "Pace ${Format.spokenPace(s.paceSecPerUnit, u)}"
                ReadoutStat.AVG_PACE -> "Average pace ${Format.spokenPace(s.avgPaceSecPerUnit, u)}"
                ReadoutStat.LAP_PACE -> {
                    val (sec, m) = lastLap?.let { it.lapSec to it.lapDistanceM } ?: (s.lapSec to s.lapDistanceM)
                    "Lap pace ${Format.spokenPace(paceOf(sec, m, u), u)}"
                }
            }
        }
        if (parts.isNotEmpty()) speak(parts.joinToString(". "))
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
        audio.abandonAudioFocusRequest(focus)
    }

    companion object {
        fun paceOf(sec: Long, meters: Double, u: Units): Long =
            if (meters < 10) 0 else (sec / meters * u.meters).toLong()
    }
}
