package org.sonora.personal.ui.lyrics

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import org.sonora.personal.data.lyrics.LyricLine
import org.sonora.personal.data.lyrics.WordTimes
import kotlin.math.roundToInt

/** Small steps back in time that the fill does not follow, in ms: the time runs on between the player's reports and
 *  is put right by each. */
internal const val SWEEP_BACK = 600L

/** The colour of the letters still to come on a line that fills, in the full screen player (0x80FFFFFF). */
internal val KaraokeRest = Color(0x80FFFFFF)

/** The line's text as it is drawn: the text, and after it on a line of its own the romanization, smaller. */
internal fun shownText(line: LyricLine): String =
    if (line.romanized.isEmpty()) line.text else line.text + "\n" + line.romanized

/** The fill's memory for the line being sung (lyricSwept): the time it was last lit for. */
internal class Sweep {
    var swept = 0L

    fun reset() {
        swept = 0L
    }

    /** sweep(line, at)'s count: how many letters of the line are lit: whole words that were sung, and as
     *  much of the one being sung as its time has run, at [time]. -1 = the words do not fit the text shown, so nothing is
     *  lit (the line stays in its plain lit colour). */
    fun lit(words: WordTimes, shown: String, time: Long): Int {
        var at = time
        // The time runs on between the player's reports and is put right by each: a small step back is not drawn.
        if (at < swept && swept - at < SWEEP_BACK) at = swept
        swept = at
        var filled = 0
        var from = 0
        val length = words.length
        for (i in 0 until words.count) {
            val to = words.endsAt(i)
            if (at >= words.end(i)) {
                filled = to
                from = to
                continue
            }
            filled = if (at > words.start(i)) {
                from + ((to - from) * (at - words.start(i)).toFloat() / maxOf(1L, words.end(i) - words.start(i))).roundToInt()
            } else {
                from
            }
            break
        }
        if (length > shown.length) return -1
        // A letter written as a pair is lit whole.
        if (filled in 1 until length && Character.isHighSurrogate(shown[filled - 1])) filled++
        return filled
    }
}

/** Faded: the romanization is lighter than whatever colour the line is lit in. */
internal fun Color.faded(): Color = copy(alpha = (alpha * 255f * 0.7f).roundToInt() / 255f)

/** A row's text with its spans. [base] is the row's colour. [filled] >= 0 = the line fills (karaoke): its first
 *  [filled] letters are [lit] and its romanization stays lit, a shade lighter; -1 = the line is in one colour.
 *  [romanLineHeight] is the romanization's own line height. */
internal fun lineText(
    line: LyricLine,
    base: Color,
    lit: Color,
    filled: Int,
    romanLineHeight: TextUnit,
): AnnotatedString = buildAnnotatedString {
    append(line.text)
    if (filled > 0) addStyle(SpanStyle(color = lit), 0, minOf(filled, line.text.length))
    if (line.romanized.isNotEmpty()) {
        append('\n')
        val from = length
        append(line.romanized)
        // The text's own paragraph keeps the room under its last line, as the old line spacing added it between
        // every two lines; the romanization's last line has none under it.
        addStyle(
            ParagraphStyle(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Top, LineHeightStyle.Trim.None)),
            0,
            from,
        )
        addStyle(
            ParagraphStyle(
                lineHeight = romanLineHeight,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Top, LineHeightStyle.Trim.LastLineBottom),
            ),
            from,
            length,
        )
        addStyle(SpanStyle(fontSize = 0.7.em, color = if (filled >= 0) lit.faded() else base.faded()), from, length)
    }
}
