package com.lessoften.launcher

import java.util.Locale
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

enum class Bucket { Primary, Secondary, Restricted }
data class ConfiguredApp(val packageName: String, val name: String, val bucket: Bucket)
data class SessionRules(val sessionMillis: Long = 300_000, val waitMillis: Long = 60_000, val waitLapseMillis: Long = 300_000) {
    init { require(sessionMillis > 0 && waitMillis > 0 && waitLapseMillis > 0) { "Invalid session rules" } }
}
/** Built-in groups, overridden by choices saved on the phone. Primary apps are fixed. */
class BucketPolicy(val entries: List<ConfiguredApp>, val rules: SessionRules = SessionRules(), private val store: DurableStore? = null) {
    init { require(entries.map { it.packageName }.distinct().size == entries.size) { "Duplicate package assignment" } }
    private val byPackage = entries.associateBy { it.packageName }
    fun configured(packageName: String) = byPackage[packageName]
    fun bucket(packageName: String): Bucket {
        val builtIn = byPackage[packageName]?.bucket
        if (builtIn == Bucket.Primary) return Bucket.Primary
        return when (store?.get(choiceKey(packageName))) {
            Bucket.Secondary.name -> Bucket.Secondary
            Bucket.Restricted.name -> Bucket.Restricted
            else -> builtIn ?: Bucket.Restricted
        }
    }
    /** Immediate. The other direction needs [Sessions.finishMove]. */
    fun restrict(packageName: String) {
        require(byPackage[packageName]?.bucket != Bucket.Primary) { "Home apps cannot be moved" }
        requireNotNull(store).write(mapOf(choiceKey(packageName) to Bucket.Restricted.name))
    }
    companion object {
        fun choiceKey(packageName: String) = "bucket:$packageName"
        fun parse(text: String, store: DurableStore? = null): BucketPolicy {
            val json = JSONObject(text.removePrefix("\uFEFF"))
            require(json.getInt("schemaVersion") == 3)
            require(json.getString("defaultBucket") == "Restricted")
            val entries = Bucket.entries.flatMap { bucket ->
                val array = json.getJSONArray(bucket.name.lowercase(Locale.ROOT))
                (0 until array.length()).map { i -> array.getJSONObject(i).let {
                    ConfiguredApp(it.getString("package"), it.getString("name"), bucket)
                } }
            }
            fun millis(key: String) = json.getLong(key) * 1000
            return BucketPolicy(entries, SessionRules(millis("sessionDurationSeconds"), millis("waitSeconds"), millis("waitLapseSeconds")), store)
        }
    }
}

interface DurableStore {
    fun get(key: String): String?
    fun keys(): Set<String>
    /** Synchronous, atomic, durable update. Throw on failure before exposing any grant. */
    fun write(values: Map<String, String?>)
}
interface ElapsedClock { fun now(): Long; fun boot(): String? }
/** [waitRemaining] is zero when the wait is finished; [waitStarted] is true while progress is held or counting. */
data class AccessStatus(val sessionRemaining: Long, val waitRemaining: Long, val waitStarted: Boolean)

/**
 * One session shared by every Restricted package, and the waits that lead to it or to unrestricting one app.
 * A wait advances only between [openCountdown] and [pauseCountdown]. Its `app` is null for a session.
 * Live progress stays in memory, so losing the process never adds any.
 */
class Sessions(private val store: DurableStore, private val clock: ElapsedClock, private val rules: SessionRules,
    private val today: () -> LocalDate = { LocalDate.now() }) {
    companion object { const val SESSION = "session:shared" }
    private data class Counting(val app: String?, val boot: String, val since: Long, val earned: Long)
    private var counting: Counting? = null
    private fun waitKey(app: String?) = if (app == null) "wait:session" else "wait:app"

    @Synchronized fun remaining(): Long {
        val boot = clock.boot() ?: return 0
        val parts = store.get(SESSION)?.split('|') ?: return 0
        val deadline = parts.getOrNull(1)?.toLongOrNull() ?: return 0
        val now = clock.now()
        if (parts[0] != boot || deadline <= now || deadline - now > rules.sessionMillis) return 0
        return deadline - now
    }
    /** Progress saved by an earlier visit, unless it lapsed, predates this boot, is malformed or is for another app. */
    private fun paused(app: String?): Long? {
        val boot = clock.boot() ?: return null
        val parts = store.get(waitKey(app))?.split('|') ?: return null
        val earned = parts.getOrNull(1)?.toLongOrNull() ?: return null
        val left = parts.getOrNull(2)?.toLongOrNull() ?: return null
        val away = clock.now() - left
        return earned.takeIf { parts[0] == boot && parts.getOrNull(3) == app.orEmpty() && it >= 0 && away in 0..rules.waitLapseMillis }
    }
    private fun earned(app: String?): Long? {
        val live = counting?.takeIf { it.app == app } ?: return paused(app)
        val now = clock.now()
        return if (live.boot == clock.boot() && now >= live.since) live.earned + now - live.since else null
    }
    @Synchronized fun status(app: String? = null): AccessStatus {
        val earned = earned(app)
        return AccessStatus(remaining(), (rules.waitMillis - (earned ?: 0)).coerceIn(0, rules.waitMillis), earned != null)
    }
    @Synchronized fun openCountdown(app: String? = null) {
        val boot = requireNotNull(clock.boot()) { "Cannot determine boot identity; access remains locked" }
        check(app != null || remaining() == 0L) { "A session is already active" }
        val live = counting
        if (live?.boot == boot && live.app == app) return
        check(live == null || live.boot != boot) { "Another wait is counting" }
        counting = Counting(app, boot, clock.now(), paused(app) ?: 0)
    }
    @Synchronized fun pauseCountdown() {
        val live = counting ?: return
        val earned = earned(live.app)?.coerceAtMost(rules.waitMillis)
        counting = null
        store.write(mapOf(waitKey(live.app) to earned?.let { "${live.boot}|$it|${clock.now()}|${live.app.orEmpty()}" }))
    }
    private fun requireFinished(app: String?) {
        val live = counting
        check(live != null && live.app == app && status(app).waitRemaining == 0L) { "The wait is not finished" }
    }
    @Synchronized fun start() {
        val boot = requireNotNull(clock.boot()) { "Cannot determine boot identity; access remains locked" }
        check(remaining() == 0L) { "A session is already active" }
        requireFinished(null)
        // Deadline, count and cleared wait share one durable transaction: a failed commit exposes none.
        val key = DailyUsage.SESSIONS + today()
        store.write(mapOf(SESSION to "$boot|${clock.now() + rules.sessionMillis}", key to "${(store.get(key)?.toIntOrNull() ?: 0) + 1}", waitKey(null) to null))
        counting = null
    }
    /** Moves a Restricted app to Secondary once its own wait is finished. */
    @Synchronized fun finishMove(app: String) {
        requireFinished(app)
        store.write(mapOf(BucketPolicy.choiceKey(app) to Bucket.Secondary.name, waitKey(app) to null))
        counting = null
    }
}

/** Sessions started and time with a Restricted app on screen, per local day. */
class DailyUsage(private val store: DurableStore, private val clock: ElapsedClock, private val today: () -> LocalDate = { LocalDate.now() }) {
    companion object {
        const val SESSIONS = "sessions:"
        const val TIME = "restricted:"
        private const val GAP = 2_000L // The service checks twice a second; a longer silence was not observed use.
        private const val SAVE = 10_000L
        /** Before 0.3.1, counts were kept per package and time zone. */
        fun migrate(store: DurableStore) {
            val old = store.keys().filter { it.startsWith("grant:") }
            val totals = mutableMapOf<String, Int>()
            old.forEach { key ->
                val date = key.removePrefix("grant:").substringBefore('|')
                val counts = runCatching { JSONObject(store.get(key) ?: "{}") }.getOrNull() ?: return@forEach
                totals.merge(SESSIONS + date, counts.keys().asSequence().sumOf { counts.optInt(it, 0) }, Int::plus)
            }
            val writes = totals.mapValues { (key, count) -> (count + (store.get(key)?.toIntOrNull() ?: 0)).toString() } +
                (old + listOf("grantCountingStart", "grantHistory", "waitLevel", "wait")).filter { store.get(it) != null }.associateWith { null }
            if (writes.isNotEmpty()) store.write(writes)
        }
    }
    private var since: Long? = null
    private var unsaved = 0L
    private var date = today()
    fun sessions(day: LocalDate): Int = store.get(SESSIONS + day)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
    private fun saved(day: LocalDate) = store.get(TIME + day)?.toLongOrNull()?.coerceAtLeast(0) ?: 0
    @Synchronized fun millis(day: LocalDate): Long = saved(day) + if (day == date) unsaved else 0
    @Synchronized fun observe(inUse: Boolean) {
        val now = clock.now(); val day = today()
        val previous = since
        since = if (inUse) now else null
        if (previous != null && now - previous in 0..GAP) unsaved += now - previous
        if (unsaved > 0 && (!inUse || day != date || unsaved >= SAVE)) {
            store.write(mapOf(TIME + date to (saved(date) + unsaved).toString()))
            unsaved = 0
        }
        if (unsaved == 0L) date = day
    }
    /** Keeps today and the seven days before it. */
    fun prune() {
        val oldest = today().minusDays(7)
        val expired = store.keys().filter { key ->
            val prefix = listOf(SESSIONS, TIME).firstOrNull(key::startsWith) ?: return@filter false
            runCatching { LocalDate.parse(key.removePrefix(prefix)) }.getOrNull()?.isBefore(oldest) ?: true
        }
        if (expired.isNotEmpty()) store.write(expired.associateWith { null })
    }
}
/** Rounds up so a countdown reaches 0:00 only when no time is left. */
fun clockText(millis: Long): String { val seconds = (millis + 999) / 1000; return "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60) }

/** Bundled public-domain landscape; [id] names its file. */
data class Painting(val id: String, val title: String, val artist: String, val date: String) {
    val credit get() = "$artist, $title, $date"
    companion object {
        fun parse(text: String): List<Painting> = JSONArray(text).let { array ->
            (0 until array.length()).map { i -> array.getJSONObject(i).let { Painting(it.getString("id"), it.getString("title"), it.getString("artist"), it.getString("date")) } }
        }
    }
}
/** Never repeats the previous choice, including across cancellation and restarts. */
class Paintings(private val all: List<Painting>, private val store: DurableStore) {
    init { require(all.size >= 2 && all.map { it.id }.distinct().size == all.size) }
    @Synchronized fun next(): Painting {
        val last = store.get("lastPainting")
        return all.filter { it.id != last }.random().also { store.write(mapOf("lastPainting" to it.id)) }
    }
}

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
