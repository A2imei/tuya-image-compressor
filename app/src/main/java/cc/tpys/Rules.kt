package cc.tpys

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Smart rules: swap the parameter set for a single image based on format, size or
 * pixel count.
 *
 * Three invariants:
 * - Rules are evaluated top to bottom and **only the first match applies**; no
 *   stacking. Stacking would make the outcome order-dependent and force a
 *   recomputation every time a parameter changes.
 * - A `null` override means "keep the current value"; only non-null fields win.
 * - The global parameters remain the baseline: with no rule hit, behaviour is
 *   identical to a run without rules.
 */
data class Rule(
    val id: String = System.currentTimeMillis().toString(36),
    val name: String = "",
    val enabled: Boolean = true,
    /** Applicable formats, empty = any. Values: JPG / PNG / WEBP / HEIF. */
    val formats: Set<String> = emptySet(),
    /** Source size lower / upper bound in KB; 0 = unbounded. */
    val minKB: Int = 0,
    val maxKB: Int = 0,
    /** Pixel range in megapixels; 0 = unbounded. */
    val minMP: Double = 0.0,
    val maxMP: Double = 0.0,
    /** Overrides; null keeps the global value. */
    val quality: Int? = null,
    val format: Int? = null,
    val targetKB: Int? = null,
    val optPng: Boolean? = null,
    val webpMode: Int? = null
) {
    fun matches(item: Item): Boolean {
        if (formats.isNotEmpty() && item.format.uppercase(Locale.ROOT) !in formats) return false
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

    /** One-line description shown in the rule list and in the log. */
    fun summary(s: Strings): String = buildString {
        if (formats.isNotEmpty()) append(formats.joinToString("/")) else append(s.ruleAnyFormat)
        if (minKB > 0) append(" · ≥${fmtSize(minKB)}")
        if (maxKB > 0) append(" · ≤${fmtSize(maxKB)}")
        if (minMP > 0) append(" · ≥${trimNum(minMP)}MP")
        if (maxMP > 0) append(" · ≤${trimNum(maxMP)}MP")
        val acts = buildList {
            quality?.let { add(s.ruleQuality(it)) }
            format?.let { add(s.ruleOutput(s.formatName(it))) }
            targetKB?.let { if (it > 0) add("≤${fmtSize(it)}") else add(s.ruleNoSizeLimit) }
            optPng?.let { add(if (it) s.rulePngOptimize else s.rulePngKeep) }
            webpMode?.let { add(s.webpModeName(it)) }
        }
        if (acts.isEmpty()) append(s.ruleNoChange) else append(" → ").append(acts.joinToString(s.listSeparator))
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

        private fun fmtSize(kb: Int): String =
            if (kb >= 1024) "${trimNum(kb / 1024.0)}MB" else "${kb}KB"

        private fun trimNum(v: Double): String =
            if (v == v.toInt().toDouble()) "${v.toInt()}" else String.format(Locale.US, "%.1f", v)

        fun fromJson(o: JSONObject): Rule {
            val fmts = mutableSetOf<String>()
            o.optJSONArray("formats")?.let { a ->
                for (i in 0 until a.length()) fmts.add(a.optString(i).uppercase(Locale.ROOT))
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
    /** Returns the effective parameters and the rule that produced them, if any. */
    fun apply(p: Params, rules: List<Rule>, item: Item): Pair<Params, Rule?> {
        for (r in rules) {
            if (r.enabled && r.matches(item)) return r.applyTo(p) to r
        }
        return p to null
    }
}

/** Rule persistence: a JSON array in SharedPreferences. Corrupt data means "no rules". */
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
