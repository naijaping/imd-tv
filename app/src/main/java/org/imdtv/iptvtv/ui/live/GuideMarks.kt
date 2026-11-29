package org.imdtv.iptvtv.ui.live

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** What a programme has set (bits): a recording, a series recording, a reminder. */
object GuideMark {
    const val REC = 1
    const val SERIES = 2
    const val REMIND = 4

    /** [ch]'s programme starting at [start]: its marks from the sets the guide keeps. [recordingNow]: its channel records now and it's on. */
    fun of(ch: Long, start: Long, rec: Set<Pair<Long, Long>>, series: Set<Pair<Long, Long>>, remind: Set<Pair<Long, Long>>, recordingNow: Boolean): Int {
        val k = ch to start
        var m = 0
        if (k in series) m = m or SERIES else if (k in rec || recordingNow) m = m or REC
        if (k in remind) m = m or REMIND
        return m
    }
}

private val REC_RED = Color(0xFFE53935)

/**
 * Draws [marks] right-aligned ending at [right], centred on [cy]: a red dot (recording), two red dots (series),
 * a small white bell (reminder) to their left. Small: they sit in a cell's corner, clear of the title.
 */
fun DrawScope.drawGuideMarks(marks: Int, right: Float, cy: Float, bell: Color = Color.White) {
    if (marks == 0) return
    val r = 3.dp.toPx()
    var x = right
    if (marks and GuideMark.SERIES != 0) {
        drawCircle(REC_RED, r, Offset(x - r, cy)); drawCircle(REC_RED, r, Offset(x - 3 * r - 1.dp.toPx(), cy))
        x -= 4 * r + 1.dp.toPx() + 3.dp.toPx()
    } else if (marks and GuideMark.REC != 0) {
        drawCircle(REC_RED, r, Offset(x - r, cy))
        x -= 2 * r + 3.dp.toPx()
    }
    if (marks and GuideMark.REMIND != 0) drawBell(Offset(x - 9.dp.toPx(), cy - 4.5.dp.toPx()), 9.dp.toPx(), bell)
}

/** A bell [s] px square at [at] (top left). */
private fun DrawScope.drawBell(at: Offset, s: Float, w: Color) {
    drawRoundRect(w, at + Offset(.22f * s, .1f * s), Size(.56f * s, .62f * s), CornerRadius(.28f * s, .28f * s))
    drawRect(w, at + Offset(.1f * s, .6f * s), Size(.8f * s, .14f * s))
    drawCircle(w, .11f * s, at + Offset(.5f * s, .86f * s))
}

/** The marks as a small icon row (the guide header, the dialog). */
@Composable
fun GuideMarkIcons(marks: Int, modifier: Modifier = Modifier) {
    if (marks == 0) return
    val width = (if (marks and GuideMark.SERIES != 0) 16 else if (marks and GuideMark.REC != 0) 9 else 0) + (if (marks and GuideMark.REMIND != 0) 12 else 0)
    Canvas(modifier.size(width.dp, 10.dp).testTag("guideMarks:$marks")) { drawGuideMarks(marks, size.width, size.height / 2) }
}
