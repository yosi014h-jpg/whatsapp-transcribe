package com.whispercppdemo.ui.main

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(viewModel: MainScreenViewModel) {
    val clipboard = LocalClipboardManager.current

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.importModel(uris)
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.transcribe(uri)
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("תמלול והקראה", style = MaterialTheme.typography.headlineSmall)
            Text(viewModel.status, style = MaterialTheme.typography.bodyMedium)
            if (viewModel.isBusy || viewModel.transcribing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (!viewModel.modelReady && !viewModel.isBusy) {
                val p = viewModel.downloadProgress
                if (p == null) {
                    Button(onClick = { viewModel.downloadModel(allowMobileData = false) }) {
                        Text("הורד מודל עברית ב-WiFi (450MB)")
                    }
                    OutlinedButton(onClick = { viewModel.downloadModel(allowMobileData = true) }) {
                        Text("הורד גם בגלישה סלולרית")
                    }
                } else {
                    if (p >= 0f) Text("${(p * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { viewModel.cancelDownload() }) { Text("בטל הורדה") }
                }
            }

            Divider()
            Text("תמלול הודעה קולית", style = MaterialTheme.typography.titleMedium)
            Text(
                "בווטסאפ: לחיצה ארוכה על ההודעה הקולית ← שיתוף ← תמלול והקראה.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                onClick = { audioPicker.launch(arrayOf("audio/*", "application/ogg")) },
                enabled = viewModel.modelReady && !viewModel.isBusy
            ) { Text("בחר הקלטה מהטלפון") }

            if (viewModel.transcript.isNotEmpty()) {
                SelectionContainer {
                    Text(viewModel.transcript, style = MaterialTheme.typography.bodyLarge)
                }
                if (!viewModel.transcribing) FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Button(onClick = { clipboard.setText(AnnotatedString(viewModel.transcript)); viewModel.clearAll() }) {
                        Text("העתק")
                    }
                    OutlinedButton(onClick = { viewModel.shareTranscript() }) {
                        Text("שלח כטקסט")
                    }
                    OutlinedButton(onClick = { viewModel.sendToLeo() }) {
                        Text("שלח לליאו")
                    }
                    OutlinedButton(onClick = { viewModel.ttsText = viewModel.transcript; viewModel.clearTranscript() }) {
                        Text("להקראה")
                    }
                }
            }

            Divider()
            Text("הקראה ושליחה לווטסאפ", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = viewModel.ttsField,
                onValueChange = { viewModel.ttsField = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp),
                label = { Text("הטקסט להקראה") }
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Button(
                    onClick = { viewModel.addNikud() },
                    enabled = !viewModel.nikudBusy && viewModel.ttsText.isNotBlank()
                ) { Text("נקד") }
                OutlinedButton(onClick = { viewModel.removeNikud() }) { Text("הסר ניקוד") }
            }
            viewModel.nikudProgress?.let { p ->
                LinearProgressIndicator(progress = p, modifier = Modifier.fillMaxWidth())
            }
            Text("תיקון ניקוד: עמוד עם הסמן אחרי האות, ולחץ על הניקוד:", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                NIKUD_KEYS.forEach { (label, mark) ->
                    OutlinedButton(
                        onClick = { viewModel.insertMark(mark) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    ) { Text(label) }
                }
            }
            Text("קול", style = MaterialTheme.typography.titleSmall)
            if (viewModel.voices.isEmpty()) {
                Text("נמצא רק קול ברירת המחדל.", style = MaterialTheme.typography.bodySmall)
            }
            VoiceOption("ברירת מחדל", viewModel.selectedVoice == null) { viewModel.selectVoice(null) }
            viewModel.voices.forEachIndexed { i, name ->
                VoiceOption("קול ${i + 1}  ($name)", viewModel.selectedVoice == name) { viewModel.selectVoice(name) }
            }

            Text("גובה הקול: ${"%.1f".format(viewModel.pitch)} (נמוך יותר = עמוק יותר)", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = viewModel.pitch,
                onValueChange = { viewModel.updatePitch(it) },
                valueRange = 0.5f..1.5f
            )
            Text("מהירות: ${"%.1f".format(viewModel.rate)}", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = viewModel.rate,
                onValueChange = { viewModel.updateRate(it) },
                valueRange = 0.6f..1.6f
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.previewVoice() }) { Text("השמע") }
                OutlinedButton(onClick = { viewModel.stopPreview() }) { Text("עצור") }
            }
            Button(
                onClick = { viewModel.speakAndShare() },
                enabled = !viewModel.isBusy
            ) { Text("הקרא ושתף לווטסאפ") }

            Divider()
            if (viewModel.modelReady && viewModel.canUpgrade && viewModel.downloadProgress == null) {
                Button(
                    onClick = { viewModel.downloadModel(allowMobileData = true) },
                    enabled = !viewModel.isBusy
                ) { Text("החלף למודל מהיר (450MB)") }
            }
            OutlinedButton(
                onClick = { modelPicker.launch(arrayOf("*/*")) },
                enabled = !viewModel.isBusy
            ) { Text(if (viewModel.modelReady) "החלף קובץ מודל" else "בחר קובץ מודל") }
        }
    }
}

@Composable
private fun VoiceOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/** label shown on the key (on the letter ב, so the mark is visible) and the mark it inserts */
private val NIKUD_KEYS = listOf(
    "בָ קמץ" to "\u05B8",
    "בַ פתח" to "\u05B7",
    "בֵ צירה" to "\u05B5",
    "בֶ סגול" to "\u05B6",
    "בִ חיריק" to "\u05B4",
    "בֹ חולם" to "\u05B9",
    "בֻ קובוץ" to "\u05BB",
    "בְ שווא" to "\u05B0",
    "בֲ חטף פתח" to "\u05B2",
    "בּ דגש" to "\u05BC",
    "שׁ ימנית" to "\u05C1",
    "שׂ שמאלית" to "\u05C2",
)
