package com.lessoften.launcher

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors

/** Gate/window coverage contains only time boundaries and a boolean, never screen or notification content. */
internal class GateCoverage(context: Context) {
    private val appContext = context.applicationContext
    private val boot = runCatching { android.provider.Settings.Global.getInt(appContext.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)
    private val prefs = context.getSharedPreferences("gate_coverage", Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor()
    private companion object {
        /** An unchanged state is persisted at most this often; transitions are persisted immediately. */
        const val CHECKPOINT_MILLIS = 30_000L
        /** Consecutive checkpoints of one state within this window extend the same interval. */
        const val MERGE_MILLIS = CHECKPOINT_MILLIS + 5_000L
    }
    private var previousAllowed: Boolean? = null
    private var previousElapsed = 0L
    fun prune() {
        val wall = System.currentTimeMillis(); val zone = ZoneId.systemDefault()
        worker.execute { runCatching {
            val today = Instant.ofEpochMilli(wall).atZone(zone).toLocalDate()
            if (prefs.getBoolean("pruneBlocked:$today|${zone.id}", false)) return@runCatching
            val cutoff = Instant.ofEpochMilli(wall).atZone(zone).toLocalDate().minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
            val source = JSONArray(prefs.getString("intervals", "[]")); val kept = JSONArray()
            for (i in 0 until source.length()) if (source.getJSONObject(i).optLong("end") >= cutoff) kept.put(source.getJSONObject(i))
            val edit = prefs.edit()
            if (kept.length() != source.length()) edit.putString("intervals", kept.toString())
            val oldest = Instant.ofEpochMilli(wall).atZone(zone).toLocalDate().minusDays(7)
            prefs.all.keys.filter { it.startsWith("pruneBlocked:") }.forEach { key ->
                val day = runCatching { java.time.LocalDate.parse(key.removePrefix("pruneBlocked:").substringBefore('|')) }.getOrNull()
                if (day == null || day.isBefore(oldest)) edit.remove(key)
            }
            edit.apply()
        } }
    }
    /**
     * Each write re-serializes the whole retained history, so an unchanged state is only checkpointed every
     * [CHECKPOINT_MILLIS]. On a transition the old state is first extended to now, so no unknown gap opens
     * between the two intervals.
     */
    @Synchronized fun observe(allowed: Boolean) {
        val elapsed = SystemClock.elapsedRealtime()
        val prior = previousAllowed
        if (allowed == prior && elapsed - previousElapsed in 0 until CHECKPOINT_MILLIS) return
        previousAllowed = allowed; previousElapsed = elapsed
        val wall = System.currentTimeMillis(); val zone = ZoneId.systemDefault().id
        worker.execute { runCatching {
            if (prior != null && prior != allowed) append(wall, elapsed, zone, boot, prior)
            // A new process (or a restart after stop) must not bridge the unobserved gap since the last checkpoint.
            append(wall, elapsed, zone, boot, allowed, mergeable = prior != null)
        } }
    }
    /** Persists the current state up to now; call before reading intervals so the tail is not stale. */
    fun flush() {
        if (GateService.current == null) return
        val pending = synchronized(this) { previousAllowed?.also { previousElapsed = SystemClock.elapsedRealtime() } } ?: return
        val wall = System.currentTimeMillis(); val elapsed = SystemClock.elapsedRealtime(); val zone = ZoneId.systemDefault().id
        runCatching { worker.submit { runCatching { append(wall, elapsed, zone, boot, pending) } }.get(1, java.util.concurrent.TimeUnit.SECONDS) }
    }
    /** Records the final state up to now and forgets it, so a later flush cannot extend coverage past a disconnect. */
    @Synchronized fun stop() {
        val prior = previousAllowed ?: return
        previousAllowed = null
        val wall = System.currentTimeMillis(); val elapsed = SystemClock.elapsedRealtime(); val zone = ZoneId.systemDefault().id
        worker.execute { runCatching { append(wall, elapsed, zone, boot, prior) } }
    }
    private fun append(wall: Long, elapsed: Long, zone: String, boot: Int, allowed: Boolean, mergeable: Boolean = true) {
        val list = runCatching { JSONArray(prefs.getString("intervals", "[]")) }.getOrElse { JSONArray() }
        val keepAfter = Instant.ofEpochMilli(wall).atZone(ZoneId.of(zone)).toLocalDate().minusDays(7).atStartOfDay(ZoneId.of(zone)).toInstant().toEpochMilli()
        val prior = if (list.length() > 0) list.optJSONObject(list.length() - 1) else null
        val deltaElapsed = if (prior == null) 0 else elapsed - prior.optLong("elapsed")
        val deltaWall = if (prior == null) 0 else wall - prior.optLong("end")
        val date = Instant.ofEpochMilli(wall).atZone(ZoneId.of(zone)).toLocalDate()
        val blockedKey = "pruneBlocked:$date|$zone"
        if (prior != null && (deltaElapsed < 0 || kotlin.math.abs(deltaWall - deltaElapsed) > 3_000 || prior.optString("zone") != zone))
            prefs.edit().putBoolean(blockedKey, true).apply()
        val pruneBlocked = prefs.getBoolean(blockedKey, false) ||
            prefsForUsage().getBoolean("invalid:$date|$zone", false)
        val result = JSONArray()
        for (i in 0 until list.length()) {
            val item = list.getJSONObject(i)
            if (pruneBlocked || item.optLong("end") >= keepAfter) result.put(item)
        }
        val last = if (result.length() > 0) result.getJSONObject(result.length() - 1) else null
        val elapsedDelta = if (last == null) Long.MAX_VALUE else elapsed - last.optLong("elapsed")
        val wallDelta = if (last == null) Long.MAX_VALUE else wall - last.optLong("end")
        if (mergeable && last != null && last.optInt("boot", -2) == boot && last.optString("zone") == zone && last.optBoolean("allowed") == allowed &&
            elapsedDelta in 0..MERGE_MILLIS && kotlin.math.abs(wallDelta - elapsedDelta) < 500) {
            last.put("end", wall); last.put("elapsed", elapsed)
        } else {
            result.put(JSONObject().put("start", wall).put("end", wall).put("elapsed", elapsed).put("boot", boot).put("zone", zone).put("allowed", allowed))
        }
        prefs.edit().putString("intervals", result.toString()).apply()
    }
    private fun prefsForUsage() = appContext.getSharedPreferences("usage_partial", Context.MODE_PRIVATE)
}
