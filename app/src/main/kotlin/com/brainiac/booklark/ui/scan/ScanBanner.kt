package com.brainiac.booklark.ui.scan

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.scan.ScanMaker
import com.brainiac.booklark.scan.ScanWorker
import com.brainiac.booklark.scan.Scans

/** Over the library while books are being made from scans: what each is doing, and how far it has got. */
@Composable
fun ScanBanner(making: List<Scans.Making>, container: Color, content: Color) {
    AnimatedVisibility(making.isNotEmpty()) {
        Surface(color = container, contentColor = content) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                for ((i, m) in making.take(3).withIndex()) {
                    if (i > 0) Spacer(Modifier.height(10.dp))
                    Text(
                        "${ScanWorker.heading(m.title, m.book != null)} · ${ScanWorker.phaseText(m.phase, m.page, m.pages)}",
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(6.dp))
                    val counted = m.pages > 0 && (m.phase == ScanMaker.MAKING || m.phase == ScanMaker.READING)
                    if (counted) LinearProgressIndicator({ (m.page / m.pages.toFloat()).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
    }
}
