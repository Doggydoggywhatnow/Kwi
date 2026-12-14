// Port of OpeningHours/OpeningHoursRecognizerView.swift and CameraView.swift, using ML Kit for text recognition

package app.kwi.ui.measure

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.kwi.ocr.BoxRect
import app.kwi.ocr.HoursRecognizer
import app.kwi.ocr.RecognizedWord
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.util.tr
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

fun presentOpeningHoursRecognizer(context: android.content.Context, onAccept: (String) -> Unit) {
    CameraPermission.withCamera(context, onDenied = {
        MessageDisplay.showAlert(tr("Error"), tr("Camera access is required to recognize opening hours."))
    }) {
        Modals.present { dismiss -> OpeningHoursRecognizerPage({ onAccept(it); dismiss() }, dismiss) }
    }
}

@Composable
fun OpeningHoursRecognizerPage(onAccept: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val session = remember { CameraSession(context, lifecycleOwner, previewView) }
    val recognizer = remember { HoursRecognizer() }
    var text by remember { mutableStateOf("") }
    var finished by remember { mutableStateOf(false) }
    var boxes by remember { mutableStateOf<List<BoxRect>>(emptyList()) }
    var imageSize by remember { mutableStateOf(Pair(1, 1)) }
    var languageMenu by remember { mutableStateOf(false) }
    var language by remember { mutableStateOf(recognizer.language) }

    DisposableEffect(Unit) {
        val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        var busy = false
        val analyzer = ImageAnalysis.Analyzer @OptIn(ExperimentalGetImage::class) { proxy ->
            val media = proxy.image
            if (busy || recognizer.finished || media == null) {
                proxy.close()
                return@Analyzer
            }
            busy = true
            val rotation = proxy.imageInfo.rotationDegrees
            val input = InputImage.fromMediaImage(media, rotation)
            val (w, h) = if (rotation % 180 == 0) Pair(proxy.width, proxy.height) else Pair(proxy.height, proxy.width)
            ocr.process(input).addOnSuccessListener { result ->
                val words = ArrayList<RecognizedWord>()
                val lineBoxes = ArrayList<BoxRect>()
                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        val conf = line.confidence
                        line.boundingBox?.let { lineBoxes.add(BoxRect(it.left.toDouble(), it.top.toDouble(), it.width().toDouble(), it.height().toDouble())) }
                        for (e in line.elements) {
                            val b = e.boundingBox ?: continue
                            words.add(RecognizedWord(e.text, BoxRect(b.left.toDouble(), b.top.toDouble(), b.width().toDouble(), b.height().toDouble()), conf))
                        }
                    }
                }
                imageSize = Pair(w, h)
                boxes = lineBoxes
                recognizer.update(words)
                text = recognizer.text
                finished = recognizer.finished
            }.addOnCompleteListener {
                busy = false
                proxy.close()
            }
        }
        session.start(analyzer = analyzer)
        onDispose {
            session.stop()
            ocr.close()
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView({ previewView }, Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                if (finished) return@Canvas
                val (iw, ih) = imageSize
                val scale = maxOf(size.width / iw, size.height / ih)
                val dx = (size.width - iw * scale) / 2
                val dy = (size.height - ih * scale) / 2
                for (b in boxes) {
                    drawRect(
                        Color.Red,
                        Offset((b.x * scale + dx).toFloat(), (b.y * scale + dy).toFloat()),
                        Size((b.w * scale).toFloat(), (b.h * scale).toFloat()),
                        style = Stroke(2f),
                    )
                }
            }
            Box(Modifier.padding(8.dp)) {
                Text(
                    language.name,
                    color = Color.Black,
                    fontSize = 15.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White).clickable { languageMenu = true }.padding(12.dp, 6.dp),
                )
                DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                    for (l in HoursRecognizer.languageList) {
                        DropdownMenuItem(text = { Text(l.name) }, onClick = {
                            languageMenu = false
                            recognizer.language = l
                            language = l
                            recognizer.restart()
                            text = ""
                            finished = false
                        })
                    }
                }
            }
        }
        Text(
            text,
            color = Color.White,
            fontSize = 17.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().height(100.dp).padding(8.dp),
        )
        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            CapsuleButton(tr("Cancel"), true, onCancel)
            CapsuleButton(tr("Retry"), true) {
                recognizer.restart()
                text = ""
                finished = false
            }
            CapsuleButton(tr("Accept"), finished) { onAccept(text) }
        }
    }
    @Suppress("UNUSED_EXPRESSION")
    Alignment.Center
}

@Composable
private fun CapsuleButton(title: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        title,
        color = Color.White,
        fontSize = 17.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (enabled) Color(0xFF007AFF) else Color.Gray)
            .clickable(enabled = enabled, onClick = onClick).padding(16.dp, 12.dp),
    )
}
