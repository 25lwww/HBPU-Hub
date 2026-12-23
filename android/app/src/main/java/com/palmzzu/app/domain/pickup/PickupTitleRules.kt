package com.palmzzu.app.domain.pickup

/**
 * 快递卡片标题的「关键词」规则（纯 JVM，无 Android 依赖，可单测）。
 *
 * 卡片默认只展示商品名称的关键词（短标签），点标题文字才展开完整名称：
 * - 名称本身不超过预算 → 原样返回（此时没有「展开」一说）；
 * - 否则优先在标点处断句（逗号 / 分号 / 竖线等）；
 * - 没有标点就在「显示宽度预算」内截断：CJK 记 1、ASCII 记 0.55、空格记 0.35；
 * - 截断点落在英文 / 数字串中间时，回退到该串开头，不把「100W」「200A」切成半截。
 */
object PickupTitleRules {

    /** 折叠态关键词的显示宽度预算（≈ 10 个汉字）。 */
    const val KEYWORD_WIDTH_BUDGET = 10f

    /** 优先断句的标点（命中后取它之前的部分）。 */
    private val BREAK_CHARS = charArrayOf('，', ',', '。', '；', ';', '|', '｜', '、', '！', '!', '？', '?', '】', '）', ')')

    private val WHITESPACE = Regex("\\s+")

    /** 把标题里的连续空白（含换行 / 全角空格）归一成单个半角空格并去首尾。 */
    fun normalize(raw: String): String = raw.trim().replace(WHITESPACE, " ")

    /**
     * 从完整商品名称里取「关键词」：返回的串是 [normalize] 后的前缀（不追加省略号，
     * 省略号由 UI 的 `TextOverflow.Ellipsis` 负责，避免重复）。
     */
    fun keyword(full: String, budget: Float = KEYWORD_WIDTH_BUDGET): String {
        val text = normalize(full)
        if (text.isEmpty()) return ""
        if (displayWidth(text) <= budget) return text

        // 1) 预算窗口内出现断句标点 → 取标点之前（避免把「xxx，yyy」整段塞进关键词）
        var acc = 0f
        for (i in text.indices) {
            val c = text[i]
            if (i > 0 && c in BREAK_CHARS) {
                val cut = text.substring(0, i).trimEnd()
                if (cut.isNotEmpty()) return cut
            }
            acc += charWidth(c)
            if (acc > budget) break
        }

        // 2) 按显示宽度取前缀
        var end = 0
        var width = 0f
        for (i in text.indices) {
            val cw = charWidth(text[i])
            if (width + cw > budget) break
            width += cw
            end = i + 1
        }
        if (end <= 0) end = 1

        // 3) 不把 ASCII 字母 / 数字串切成半截（回退到该串开头，至少保留 2 个字符）
        if (end < text.length && isAsciiWord(text[end - 1]) && isAsciiWord(text[end])) {
            var start = end
            while (start > 0 && isAsciiWord(text[start - 1])) start--
            if (start >= 2) end = start
        }

        val cut = text.substring(0, end).trimEnd()
        return cut.ifEmpty { text.substring(0, 1) }
    }

    /** 关键词是否短于完整名称（短于 → UI 才提供展开 / 收起）。 */
    fun isExpandable(full: String, budget: Float = KEYWORD_WIDTH_BUDGET): Boolean {
        val text = normalize(full)
        return text.isNotEmpty() && keyword(text, budget) != text
    }

    /** 显示宽度：CJK / 全角 1，空格 0.35，其余（英文、数字、半角符号）0.55。 */
    fun displayWidth(text: String): Float {
        var w = 0f
        for (c in text) w += charWidth(c)
        return w
    }

    private fun charWidth(c: Char): Float = when {
        c == ' ' -> 0.35f
        c.code >= 0x2E80 -> 1f
        else -> 0.55f
    }

    private fun isAsciiWord(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
}