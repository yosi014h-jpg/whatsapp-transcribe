package com.whispercppdemo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.whispercppdemo.ui.theme.WhisperCppDemoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Speak → text, fully on the phone, for other apps (Leo).
 * Opened with the standard "recognize speech" request and returns the text the standard way,
 * so it works offline and nothing is kept: no file, no history.
 */
class DictateActivity : ComponentActivity() {
    private enum class Phase { RECORDING, WORKING, ERROR }

    private var phase by mutableStateOf(Phase.RECORDING)
    private var seconds by mutableIntStateOf(0)
    private var message by mutableStateOf("")
    private var heardVoice by mutableStateOf(false)

    @Volatile
    private var stopRequested = false
    private var recordJob: Job? = null

    private val micPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startRecording() else fail("בלי הרשאת מיקרופון אי אפשר להקליט")
    }

    // the model loads while the user speaks
    private val model by lazy { lifecycleScope.async(Dispatchers.Default) { Engine.ensureLoaded(applicationContext) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model.start()
        setContent {
            WhisperCppDemoTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Screen() }
            }
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
        else micPerm.launch(Manifest.permission.RECORD_AUDIO)
    }

    @androidx.compose.runtime.Composable
    private fun Screen() {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val prompt = intent.getStringExtra(RecognizerIntent.EXTRA_PROMPT) ?: "דבר עכשיו"
                    Text("🎤 $prompt", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    when (phase) {
                        Phase.RECORDING -> {
                            Text(if (heardVoice) "מקליט… $seconds שנ׳" else "מקשיב… $seconds שנ׳", fontSize = 16.sp)
                            Text("כשתסיים לדבר זה ייעצר לבד, או לחץ \"סיימתי\".", fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { stopRequested = true }) { Text("סיימתי") }
                                TextButton(onClick = { cancel() }) { Text("ביטול") }
                            }
                        }
                        Phase.WORKING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text("מתמלל בטלפון… $seconds שנ׳", fontSize = 16.sp)
                        }
                        Phase.ERROR -> {
                            Text(message, fontSize = 15.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (message.contains("מודל")) Button(onClick = {
                                    startActivity(Intent(this@DictateActivity, MainActivity::class.java))
                                    cancel()
                                }) { Text("פתח את אפליקציית התמלול") }
                                else Button(onClick = {
                                    stopRequested = false
                                    heardVoice = false
                                    seconds = 0
                                    phase = Phase.RECORDING
                                    startRecording()
                                }) { Text("נסה שוב") }
                                TextButton(onClick = { cancel() }) { Text("סגור") }
                            }
                        }
                    }
                    Text("הכל נשאר בטלפון. שום דבר לא נשלח לאינטרנט ולא נשמר.", fontSize = 12.sp)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        recordJob = lifecycleScope.launch(Dispatchers.IO) {
            val rate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, rate))
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { fail("לא הצלחתי לפתוח את המיקרופון") }
                return@launch
            }
            val maxSamples = rate * 60 // one minute is plenty for a reminder
            val all = ShortArray(maxSamples)
            var n = 0
            val chunk = ShortArray(rate / 10) // 100ms
            var quiet = 0
            var loud = 0
            var noise = -1f
            try {
                rec.startRecording()
                while (isActive && !stopRequested && n < maxSamples) {
                    val r = rec.read(chunk, 0, minOf(chunk.size, maxSamples - n))
                    if (r <= 0) continue
                    System.arraycopy(chunk, 0, all, n, r)
                    n += r
                    var sum = 0.0
                    for (i in 0 until r) sum += (chunk[i] / 32768f).let { it * it }
                    val rms = sqrt(sum / r).toFloat()
                    // learn the room's background level in the first half second
                    if (n <= rate / 2) noise = if (noise < 0) rms else minOf(noise, rms)
                    val speech = rms > maxOf(0.012f, noise * 3)
                    if (speech) { loud++; quiet = 0 } else quiet++
                    if (loud >= 3 && !heardVoice) withContext(Dispatchers.Main) { heardVoice = true }
                    // stop by itself after 2 seconds of silence once something was said
                    if (loud >= 3 && quiet >= 20) break
                    // nothing said for 8 seconds
                    if (loud < 3 && n >= rate * 8) break
                    val s = n / rate
                    if (s != seconds) withContext(Dispatchers.Main) { seconds = s }
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
            if (!isActive) return@launch
            if (loud < 3) {
                withContext(Dispatchers.Main) { fail("לא שמעתי דיבור. נסה שוב.") }
                return@launch
            }
            val samples = FloatArray(n) { all[it] / 32768f }
            withContext(Dispatchers.Main) { phase = Phase.WORKING; seconds = 0 }
            val started = System.currentTimeMillis()
            val ticker = launch(Dispatchers.Main) {
                while (isActive) {
                    seconds = ((System.currentTimeMillis() - started) / 1000).toInt()
                    kotlinx.coroutines.delay(500)
                }
            }
            try {
                val ctx = model.await()
                    ?: throw IllegalStateException("מודל התמלול לא מותקן. פתח את אפליקציית התמלול והורד אותו.")
                val text = ctx.transcribeData(samples, printTimestamp = false)
                    .replace(Regex("\\[[^\\]]*\\]|\\([^)]*\\)"), " ") // [מוזיקה] and the like
                    .replace(Regex("\\s+"), " ").trim()
                withContext(Dispatchers.Main) {
                    if (text.isBlank()) fail("לא זוהה דיבור. נסה שוב.")
                    else {
                        setResult(RESULT_OK, Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(text)))
                        finish()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { fail(e.message ?: "התמלול נכשל") }
            } finally {
                ticker.cancel()
            }
        }
    }

    private fun fail(msg: String) {
        message = msg
        phase = Phase.ERROR
    }

    private fun cancel() {
        stopRequested = true
        recordJob?.cancel()
        setResult(RESULT_CANCELED)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        cancel()
    }
}
