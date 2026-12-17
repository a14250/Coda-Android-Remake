package dev.coda.android.lyrics

/**
 * LRC 解析，对齐 Coda `Core/Models/LyricsParser.swift` 的行为：
 *  - 一行多时间戳时展开成多行
 *  - 识别 `[offset:+/-ms]` 并整体平移
 *  - 过滤作词/作曲/编曲/制作/出品 等制作信息行（Coda 的 `isCredit`）
 */
object LyricsParser {

    data class Line(val startMs: Long, val text: String)

    private val timeTag = Regex("""\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)]""", RegexOption.IGNORE_CASE)

    private val creditLabels = listOf(
        "作词", "作曲", "填词", "词曲", "编曲", "编配", "编写", "制作", "监制", "出品",
        "混音", "缩混", "母带", "录音", "配唱", "和声", "吉他", "贝斯", "鼓", "键盘",
        "弦乐", "统筹", "企划", "策划", "发行", "OP", "SP", "出品人", "制作人",
        "lyricist", "composer", "arranger", "producer", "mixing", "mastering",
        "written by", "lyrics by", "music by", "composed by", "arranged by",
    )

    fun isCredit(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        val lower = t.lowercase()
        // 形如「作词：xxx」「Producer: xxx」
        val head = t.substringBefore('：').substringBefore(':').trim().lowercase()
        if (creditLabels.any { lower.startsWith(it.lowercase()) && (lower.length == it.length || lower[it.length] in ":： ") }) return true
        return creditLabels.any { head == it.lowercase() }
    }

    fun parse(source: String): List<Line> {
        val offsetMs = offsetTag.find(source)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val out = mutableListOf<Line>()
        for (raw in source.lineSequence()) {
            val text = raw.trim()
            if (text.isEmpty()) continue
            val tags = timeTag.findAll(text).toList()
            if (tags.isEmpty()) continue
            val content = text.substring(tags.last().range.last + 1).trim()
            if (content.isEmpty() || isCredit(content)) continue
            for (tag in tags) {
                val m = tag.groupValues[1].toLong()
                val s = tag.groupValues[2].toLong()
                val fracRaw = tag.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> fracRaw.toLong() * 100
                    2 -> fracRaw.toLong() * 10
                    else -> fracRaw.take(3).toLong()
                }
                out += Line(m * 60_000 + s * 1_000 + ms + offsetMs, content)
            }
        }
        return out.sortedBy { it.startMs }
    }

    /** 当前时间对应的行号；无匹配返回 -1。二分查找，播放时每帧调用也不心疼。 */
    fun activeIndex(lines: List<Line>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].startMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}
