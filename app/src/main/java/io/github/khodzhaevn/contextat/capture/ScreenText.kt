package io.github.khodzhaevn.contextat.capture

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.khodzhaevn.contextat.core.LiveLine
import io.github.khodzhaevn.contextat.core.TextPick
import io.github.khodzhaevn.contextat.data.await

/** Слово на снимке: где стоит, в каком абзаце и каким по счёту символом начинается. */
class ScreenWord(val text: String, val box: Rect, val block: ScreenBlock, val offset: Int) {
    val clean = TextPick.clean(text)
    val sentence: String get() = TextPick.sentenceAround(block.text, offset)
}
class ScreenBlock { var text = ""; val words = ArrayList<ScreenWord>() }

/** Распознавание текста на телефоне, без интернета. */
object ScreenText {
    private val client by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Строки как есть, с уверенностью распознавания: для живых субтитров. */
    suspend fun lines(b: Bitmap): List<LiveLine> = client.process(InputImage.fromBitmap(b, 0)).await().textBlocks.flatMap { it.lines }.mapNotNull { l ->
        l.boundingBox?.let { r -> LiveLine(l.text, r.left, r.top, r.right, r.bottom, l.confidence) } }

    suspend fun read(b: Bitmap): List<ScreenBlock> = client.process(InputImage.fromBitmap(b, 0)).await().textBlocks.mapNotNull { tb ->
        val out = ScreenBlock(); val sb = StringBuilder()
        tb.lines.forEachIndexed { li, line -> line.elements.forEachIndexed { wi, e ->
            val t = e.text; val box = e.boundingBox
            // перенос слова на новую строку: «wan-» + «der»
            val join = li > 0 && wi == 0 && sb.length > 1 && sb.last() == '-' && sb[sb.length - 2].isLetter() && t.firstOrNull()?.isLowerCase() == true
            if (join) sb.setLength(sb.length - 1) else if (sb.isNotEmpty()) sb.append(' ')
            if (box != null && TextPick.clean(t).isNotEmpty()) out.words.add(ScreenWord(t, box, out, sb.length))
            sb.append(t)
        } }
        out.text = sb.toString()
        out.takeIf { it.words.isNotEmpty() }
    }
}
