package io.meshdriving.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.data.TraceRecord
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T

/**
 * Renders a trace as a vertical route: outbound hops → target → return hops → companion.
 * Each row shows the node name (resolved from contacts when possible), its hash and the
 * SNR measured when that node received the packet.
 */
@Composable
fun TraceRouteView(
    record: TraceRecord,
    resolveName: (String) -> String?,
    modifier: Modifier = Modifier,
    targetNameOverride: String? = null,
) {
    val entries = record.entries
    if (entries.isEmpty()) {
        Text("Empty trace record", style = T.Caption, modifier = modifier)
        return
    }
    val targetIdx = record.targetIndex.coerceIn(0, entries.size - 1)
    data class RowModel(
        val role: String,
        val name: String,
        val hash: String,
        val snr: Double?,
        val kind: Int, // 0 hop, 1 target, 2 return, 3 companion
    )
    val rows = ArrayList<RowModel>(entries.size + 1)
    for (i in entries.indices) {
        val h = entries[i]
        val snr = record.snrs.getOrNull(i)
        if (i < targetIdx) {
            rows.add(RowModel("HOP ${i + 1}", resolveName(h) ?: "Repeater ${h.uppercase()}", h, snr, 0))
        } else if (i == targetIdx) {
            rows.add(RowModel("TARGET", targetNameOverride ?: record.targetName ?: resolveName(h) ?: "Target ${h.uppercase()}", h, snr, 1))
        } else {
            rows.add(RowModel("RETURN ${i - targetIdx}", resolveName(h) ?: "Repeater ${h.uppercase()}", h, snr, 2))
        }
    }
    rows.add(RowModel("BACK AT COMPANION", "Companion", "", record.finalSnr, 3))

    Column(modifier = modifier.fillMaxWidth()) {
        rows.forEachIndexed { idx, row ->
            val accent = when (row.kind) {
                1 -> Pal.Accent
                3 -> Pal.Good
                else -> snrColor(row.snr)
            }
            val rowModifier = if (row.kind == 1) {
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Pal.Accent.copy(alpha = 0.07f))
                    .border(1.dp, Pal.Accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            } else {
                Modifier.fillMaxWidth()
            }
            Row(modifier = rowModifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                // Rail with connector + node dot
                Box(modifier = Modifier.width(26.dp).fillMaxHeight()) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val lineColor = Pal.Outline
                        if (idx > 0) {
                            drawLine(lineColor, Offset(cx, 0f), Offset(cx, cy), strokeWidth = 1.5.dp.toPx())
                        }
                        if (idx < rows.size - 1) {
                            drawLine(lineColor, Offset(cx, cy), Offset(cx, size.height), strokeWidth = 1.5.dp.toPx())
                        }
                        val r = if (row.kind == 1) 5.dp.toPx() else 3.5.dp.toPx()
                        if (row.kind == 1) {
                            drawCircle(accent.copy(alpha = 0.25f), radius = 8.dp.toPx(), center = Offset(cx, cy))
                        }
                        drawCircle(accent, radius = r, center = Offset(cx, cy))
                        drawCircle(Pal.Surface, radius = r * 0.42f, center = Offset(cx, cy))
                    }
                }
                Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp, horizontal = 4.dp)) {
                    Text(row.role, style = T.Label.copy(fontSize = 9.5.sp, letterSpacing = 1.3.sp, color = if (row.kind == 1) Pal.Accent else Pal.Dim))
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = row.name,
                        style = T.Body.copy(
                            fontWeight = if (row.kind == 1) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 14.sp,
                            color = Pal.Text,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (row.hash.isNotEmpty()) {
                        Text("#${row.hash.uppercase()}", style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim), maxLines = 1)
                    }
                }
                Box(modifier = Modifier.padding(end = 8.dp)) {
                    SnrBadge(row.snr)
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 26.dp, top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val outSnr = record.snrs.getOrNull(targetIdx)
            Text(
                text = buildString {
                    append(if (targetIdx == 0) "Direct" else "$targetIdx hop${if (targetIdx == 1) "" else "s"} out")
                    if (entries.size > targetIdx + 1) append(" · ${entries.size - targetIdx - 1} back")
                },
                style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Muted),
            )
            if (outSnr != null) {
                Text("·  target ${Fmt.snr(outSnr)}", style = T.MonoSmall.copy(fontSize = 11.sp, color = snrColor(outSnr)))
            }
        }
    }
}
