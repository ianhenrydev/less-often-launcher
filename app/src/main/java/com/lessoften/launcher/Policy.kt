package com.lessoften.launcher

import java.util.Locale
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

enum class Bucket { Primary, Secondary, Restricted }
data class ConfiguredApp(val packageName: String, val name: String, val bucket: Bucket)
/** Each started session adds one [waitIncreaseMillis] to the next wait until local midnight. */
data class SessionRules(val sessionMillis: Long = 300_000, val firstWaitMillis: Long = 60_000,
    val waitIncreaseMillis: Long = 60_000, val waitLapseMillis: Long = 300_000) {
    init { require(sessionMillis > 0 && firstWaitMillis > 0 && waitIncreaseMillis >= 0 && waitLapseMillis > 0) { "Invalid session rules" } }
}
class BucketPolicy(val entries: List<ConfiguredApp>, val rules: SessionRules = SessionRules()) {
    init { require(entries.map { it.packageName }.distinct().size == entries.size) { "Duplicate package assignment" } }
    private val byPackage = entries.associateBy { it.packageName }
    fun bucket(packageName: String) = byPackage[packageName]?.bucket ?: Bucket.Restricted
    fun configured(packageName: String) = byPackage[packageName]
    companion object {
        fun parse(text: String): BucketPolicy {
            val json = JSONObject(text.removePrefix("\uFEFF"))
            require(json.getInt("schemaVersion") == 2)
            require(json.getString("defaultBucket") == "Restricted")
            val entries = Bucket.entries.flatMap { bucket ->
                val array = json.getJSONArray(bucket.name.lowercase(Locale.ROOT))
                (0 until array.length()).map { i -> array.getJSONObject(i).let {
                    ConfiguredApp(it.getString("package"), it.getString("name"), bucket)
                } }
            }
            fun millis(key: String) = json.getLong(key) * 1000
            return BucketPolicy(entries, SessionRules(millis("sessionDurationSeconds"), millis("firstWaitSeconds"),
                millis("waitIncreaseSeconds"), millis("waitLapseSeconds")))
        }
    }
}

interface DurableStore {
    fun get(key: String): String?
    /** Synchronous, atomic, durable update. Throw on failure before exposing any grant. */
    fun write(values: Map<String, String?>)
}
interface ElapsedClock { fun now(): Long; fun boot(): String? }
/** [waitRemaining] is zero when the wait is finished; [waitStarted] is true while progress is held or counting. */
data class AccessStatus(val sessionRemaining: Long, val waitRemaining: Long, val waitTotal: Long, val waitStarted: Boolean)

/**
 * One session shared by every Restricted package, reached through a wait that advances only between
 * [openCountdown] and [pauseCountdown]. Live progress stays in memory, so losing the process never adds any.
 */
class Sessions(private val store: DurableStore, private val clock: ElapsedClock, private val rules: SessionRules,
    private val today: () -> LocalDate = { LocalDate.now() }, private val zone: () -> String = { ZoneId.systemDefault().id }) {
    companion object {
        const val SESSION = "session:shared"
        private const val WAIT = "wait"
        private const val LEVEL = "waitLevel"
        private const val COUNT = "restricted-session"
    }
    private data class Counting(val boot: String, val since: Long, val earned: Long)
    private var counting: Counting? = null

    @Synchronized fun remaining(): Long {
        val boot = clock.boot() ?: return 0
        val parts = store.get(SESSION)?.split('|') ?: return 0
        val deadline = parts.getOrNull(1)?.toLongOrNull() ?: return 0
        val now = clock.now()
        if (parts[0] != boot || deadline <= now || deadline - now > rules.sessionMillis) return 0
        return deadline - now
    }
    private fun startedToday(): Int {
        val parts = store.get(LEVEL)?.split('|') ?: return 0
        return if (parts[0] == today().toString()) parts.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(0) ?: 0 else 0
    }
    @Synchronized fun waitTotal(): Long = rules.firstWaitMillis + startedToday() * rules.waitIncreaseMillis
    /** Progress saved by an earlier visit, unless it lapsed, predates this boot or is malformed. */
    private fun paused(): Long? {
        val boot = clock.boot() ?: return null
        val parts = store.get(WAIT)?.split('|') ?: return null
        val earned = parts.getOrNull(1)?.toLongOrNull() ?: return null
        val left = parts.getOrNull(2)?.toLongOrNull() ?: return null
        val away = clock.now() - left
        return earned.takeIf { parts[0] == boot && it >= 0 && away in 0..rules.waitLapseMillis }
    }
    private fun earned(): Long? {
        val live = counting ?: return paused()
        val now = clock.now()
        return if (live.boot == clock.boot() && now >= live.since) live.earned + now - live.since else null
    }
    @Synchronized fun status(): AccessStatus {
        val total = waitTotal(); val earned = earned()
        return AccessStatus(remaining(), (total - (earned ?: 0)).coerceIn(0, total), total, earned != null)
    }
    @Synchronized fun openCountdown() {
        val boot = requireNotNull(clock.boot()) { "Cannot determine boot identity; access remains locked" }
        check(remaining() == 0L) { "A session is already active" }
        if (counting?.boot != boot) counting = Counting(boot, clock.now(), paused() ?: 0)
    }
    @Synchronized fun pauseCountdown() {
        val live = counting ?: return
        val earned = earned()?.coerceAtMost(waitTotal())
        counting = null
        store.write(mapOf(WAIT to earned?.let { "${live.boot}|$it|${clock.now()}" }))
    }
    @Synchronized fun start() {
        val boot = requireNotNull(clock.boot()) { "Cannot determine boot identity; access remains locked" }
        check(remaining() == 0L) { "A session is already active" }
        check(counting != null && status().waitRemaining == 0L) { "The wait is not finished" }
        // Deadline, statistics and the next wait share one durable transaction: a failed commit exposes none.
        val date = today()
        val key = "grant:$date|${zone()}"
        val parsed = runCatching { JSONObject(store.get(key) ?: "{}") }
        val counts = parsed.getOrElse { JSONObject() }
        counts.put(COUNT, counts.optInt(COUNT, 0) + 1)
        val writes = mutableMapOf<String, String?>(SESSION to "$boot|${clock.now() + rules.sessionMillis}",
            key to counts.toString(), LEVEL to "$date|${startedToday() + 1}", WAIT to null)
        if (parsed.isFailure) writes["grantCountingStart"] = "$date|${zone()}"
        store.write(writes)
        counting = null
    }
    fun openedToday(): Int {
        val counts = runCatching { JSONObject(store.get("grant:${today()}|${zone()}") ?: "{}") }.getOrElse { return 0 }
        return counts.keys().asSequence().sumOf { counts.optInt(it, 0) }
    }
    fun countReliable(date: LocalDate, zoneId: String): Boolean {
        val start = store.get("grantCountingStart")?.split('|') ?: return false
        val started = runCatching { LocalDate.parse(start.first()) }.getOrNull() ?: return false
        return start.getOrNull(1) == zoneId && started.isBefore(date) &&
            runCatching { JSONObject(store.get("grant:$date|$zoneId") ?: "{}") }.isSuccess
    }
    fun countReliableToday(): Boolean = countReliable(today(), zone())
}
/** Rounds up so a countdown reaches 0:00 only when no time is left. */
fun clockText(millis: Long): String { val seconds = (millis + 999) / 1000; return "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60) }

data class Quote(val id: String, val text: String, val attribution: String, val license: String, val source: String)
class Quotes(private val corpus: List<Quote>, private val store: DurableStore) {
    init {
        require(corpus.size >= 2)
        require(corpus.map { it.id }.distinct().size == corpus.size)
        require(corpus.map { normalize(it.text) }.distinct().size == corpus.size)
        // The length limit keeps a quote on one phone screen beside the countdown.
        require(corpus.all { it.text.length in 1..200 && it.attribution.isNotBlank() && it.license.isNotBlank() && it.source.isNotBlank() })
    }
    @Synchronized fun next(): Quote {
        val choices = corpus.filter { it.id != store.get("lastQuote") }
        val quote = choices[Random.nextInt(choices.size)]
        store.write(mapOf("lastQuote" to quote.id))
        return quote
    }
    companion object {
        fun normalize(text: String) = text.trim().split(Regex("\\s+")).joinToString(" ").lowercase(Locale.ROOT)
        fun parse(text: String): List<Quote> = JSONArray(text).let { array ->
            (0 until array.length()).map { i -> array.getJSONObject(i).let {
                Quote(it.getString("id"), it.getString("text"), it.getString("attribution"), it.getString("license"), it.getString("source"))
            } }
        }
    }
}

/** Null is an absent secure setting, not a default value. Journal each intent before writing. */
interface ColorSettings { fun read(key: String): String?; fun put(key: String, value: String?) }
class DisplayJournal(private val store: DurableStore, private val settings: ColorSettings) {
    companion object {
        val transform = linkedMapOf("accessibility_display_daltonizer" to "0", "accessibility_display_daltonizer_enabled" to "1")
    }
    var problem: String? = null
        private set
    private fun encode(value: String?) = value?.let { "v$it" } ?: "absent"
    private fun decode(value: String) = if (value == "absent") null else value.removePrefix("v")
    fun active() = store.get("colorJournal") == "active"
    @Synchronized fun apply() {
        if (!active()) {
            store.write(transform.keys.associate { "baseline:$it" to encode(settings.read(it)) } + mapOf("colorJournal" to "active"))
        }
        if (store.get("colorConflict") != null) { problem = store.get("colorConflict"); return }
        for ((key, value) in transform) {
            val current = settings.read(key)
            val baseline = decode(requireNotNull(store.get("baseline:$key")))
            val confirmed = store.get("confirmed:$key")
            if (confirmed != null && current != value) { conflict(); return }
            if (confirmed == null && current != value && current != baseline) { conflict(); return }
            if (current != value) {
                store.write(mapOf("planned:$key" to value))
                settings.put(key, value)
            }
            // Confirm also when the baseline already equals the transform: later changes still
            // belong to the user, and must not be overwritten on every foreground event.
            if (confirmed == null) store.write(mapOf("confirmed:$key" to value))
        }
        problem = null
    }
    private fun conflict() {
        val message = "Color correction changed outside Less Often. Automatic writes paused; review the saved baseline in setup/recovery."
        store.write(mapOf("colorConflict" to message)); problem = message
    }
    @Synchronized fun restore() {
        if (!active()) return
        for ((key, owned) in transform.entries.reversed()) {
            val baseline = decode(requireNotNull(store.get("baseline:$key")))
            val current = settings.read(key)
            if (current == baseline) continue
            if (current != owned || store.get("planned:$key") == null) { conflict(); return }
            settings.put(key, baseline)
        }
        store.write(transform.keys.flatMap { listOf("baseline:$it" to null, "planned:$it" to null, "confirmed:$it" to null) }.toMap() +
            mapOf("colorJournal" to null, "colorConflict" to null))
        problem = null
    }
}
