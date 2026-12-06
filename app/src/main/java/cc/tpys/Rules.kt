package cc.tpys

import org.json.JSONArray
import org.json.JSONObject

/**
 * 智能规则：按「格式 / 体积 / 像素」给单张图换一套参数。
 *
 * 三条约定：
 * - 从上到下匹配，**只应用第一条命中的规则**，不做叠加——叠加会让结果依赖顺序，
 *   调一次参数就要重算一遍"到底哪条生效了"，不符合这个 App「看一眼就知道在干什么」的调性。
 * - 规则里 null 表示"这一项不动"，落回当前全局参数；非 null 才覆盖。
 * - 全局参数仍然是基线：一条规则都没命中时，行为和没有规则完全一致。
 */
data class Rule(
    val id: String = System.currentTimeMillis().toString(36),
    val name: String = "",
    val enabled: Boolean = true,
    /** 适用格式，空 = 任意。取值 JPG / PNG / WEBP / HEIF */
    val formats: Set<String> = emptySet(),
    /** 原图体积下限 / 上限，KB；0 = 不限 */
    val minKB: Int = 0,
    val maxKB: Int = 0,
    /** 像素范围，单位 MP（百万像素）；0 = 不限 */
    val minMP: Double = 0.0,
    val maxMP: Double = 0.0,
    /** 覆盖项；null 表示沿用全局 */
    val quality: Int? = null,
    val format: Int? = null,
    val targetKB: Int? = null,
    val optPng: Boolean? = null,
    val webpMode: Int? = null
) {
    fun matches(item: Item): Boolean {
        if (formats.isNotEmpty() && item.format.uppercase() !in formats) return false
        val kb = item.srcSize / 1024
        if (minKB > 0 && kb < minKB) return false
        if (maxKB > 0 && kb > maxKB) return false
        val mp = item.megapixels
        if (minMP > 0 && mp < minMP) return false
        if (maxMP > 0 && mp > maxMP) return false
        return true
    }

    fun applyTo(p: Params): Params = p.copy(
        quality = quality ?: p.quality,
        format = format ?: p.format,
        targetKB = targetKB ?: p.targetKB,
        optPng = optPng ?: p.optPng,
        webpMode = webpMode ?: p.webpMode
    )

    fun summary(): String = buildString {
        if (formats.isNotEmpty()) append(formats.joinToString("/")) else append("任意格式")
        if (minKB > 0) append(" · ≥${fmtSize(minKB)}")
        if (maxKB > 0) append(" · ≤${fmtSize(maxKB)}")
        if (minMP > 0) append(" · ≥${trimNum(minMP)}MP")
        if (maxMP > 0) append(" · ≤${trimNum(maxMP)}MP")
        val acts = buildList {
            quality?.let { add("质量 $it") }
            format?.let { add("输出 " + FORMAT_NAME[it] ?: "跟随") }
            targetKB?.let { if (it > 0) add("≤${fmtSize(it)}") else add("不限体积") }
            optPng?.let { add(if (it) "PNG 优化" else "PNG 不优化") }
            webpMode?.let { add(WEBP_MODE_NAME[it] ?: "WebP") }
        }
        if (acts.isEmpty()) append(" → 不改参数") else append(" → ").append(acts.joinToString("，"))
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("enabled", enabled)
        put("formats", JSONArray(formats.toList()))
        put("minKB", minKB)
        put("maxKB", maxKB)
        put("minMP", minMP)
        put("maxMP", maxMP)
        quality?.let { put("quality", it) }
        format?.let { put("format", it) }
        targetKB?.let { put("targetKB", it) }
        optPng?.let { put("optPng", it) }
        webpMode?.let { put("webpMode", it) }
    }

    companion object {
        val FORMAT_NAME = mapOf(0 to "跟随", 1 to "JPG", 2 to "PNG", 3 to "WEBP")
        val WEBP_MODE_NAME = mapOf(0 to "WebP 有损", 1 to "WebP 近无损", 2 to "WebP 无损", 3 to "WebP 自动")

        private fun fmtSize(kb: Int): String =
            if (kb >= 1024) "${trimNum(kb / 1024.0)}MB" else "${kb}KB"

        private fun trimNum(v: Double): String =
            if (v == v.toInt().toDouble()) "${v.toInt()}" else String.format(java.util.Locale.US, "%.1f", v)

        fun fromJson(o: JSONObject): Rule {
            val fmts = mutableSetOf<String>()
            o.optJSONArray("formats")?.let { a ->
                for (i in 0 until a.length()) fmts.add(a.optString(i).uppercase())
            }
            return Rule(
                id = o.optString("id", System.currentTimeMillis().toString(36)),
                name = o.optString("name", ""),
                enabled = o.optBoolean("enabled", true),
                formats = fmts,
                minKB = o.optInt("minKB", 0),
                maxKB = o.optInt("maxKB", 0),
                minMP = o.optDouble("minMP", 0.0),
                maxMP = o.optDouble("maxMP", 0.0),
                quality = if (o.has("quality")) o.optInt("quality") else null,
                format = if (o.has("format")) o.optInt("format") else null,
                targetKB = if (o.has("targetKB")) o.optInt("targetKB") else null,
                optPng = if (o.has("optPng")) o.optBoolean("optPng") else null,
                webpMode = if (o.has("webpMode")) o.optInt("webpMode") else null
            )
        }
    }
}

object RuleEngine {
    /** 返回（实际生效参数，命中的规则）；没命中时规则为 null，参数原样返回 */
    fun apply(p: Params, rules: List<Rule>, item: Item): Pair<Params, Rule?> {
        for (r in rules) {
            if (r.enabled && r.matches(item)) return r.applyTo(p) to r
        }
        return p to null
    }
}

/** 规则的存取：SharedPreferences 里存一段 JSON 数组，坏了就当没有规则，绝不让 App 起不来 */
object RuleStore {
    fun encode(rules: List<Rule>): String {
        val arr = JSONArray()
        rules.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    fun decode(raw: String?): List<Rule> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { runCatching { Rule.fromJson(it) }.getOrNull() }
            }
        }.getOrDefault(emptyList())
    }
}

