package com.lessoften.launcher

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class MemoryStore : DurableStore {
    val values = mutableMapOf<String, String>()
    var fail = false
    override fun get(key: String) = values[key]
    override fun write(values: Map<String, String?>) {
        check(!fail)
        values.forEach { (k, v) -> if (v == null) this.values.remove(k) else this.values[k] = v }
    }
}
class FakeClock(var elapsed: Long = 1000, var bootId: String? = "boot1") : ElapsedClock {
    override fun now() = elapsed
    override fun boot() = bootId
}
class PolicyTest {
    private fun asset(name: String) = File("src/main/assets/$name").readText()
    @Test fun exactApprovedBucketsAndCaseSensitiveDefaults() {
        val policy = BucketPolicy.parse(asset("app-buckets.json"))
        assertEquals(listOf(6, 57, 40), Bucket.entries.map { bucket -> policy.entries.count { it.bucket == bucket } })
        assertEquals(listOf("Phone", "Messages", "Camera", "Maps", "Clock", "Settings"), policy.entries.filter { it.bucket == Bucket.Primary }.map { it.name })
        assertEquals(Bucket.Secondary, policy.bucket("com.Avelo.app"))
        assertEquals(Bucket.Restricted, policy.bucket("com.avelo.app"))
        assertEquals(Bucket.Restricted, policy.bucket("new.benign.app"))
        assertEquals(Bucket.Restricted, policy.bucket("com.beforesoft.launcher"))
        assertEquals(Bucket.Restricted, policy.bucket("com.android.vending"))
        assertEquals(Bucket.Secondary, policy.bucket("com.cincsystems.ppm1"))
        assertEquals(Bucket.Secondary, policy.bucket("com.comit.caregiver"))
    }
    @Test(expected = IllegalArgumentException::class) fun duplicateAssignmentsFailClosed() {
        BucketPolicy(listOf(ConfiguredApp("a", "One", Bucket.Primary), ConfiguredApp("a", "Two", Bucket.Secondary)))
    }
    private val minute = 60_000L
    private val day = LocalDate.of(2026, 12, 27)
    private fun sessions(store: DurableStore, clock: FakeClock, date: () -> LocalDate = { day }, zone: String = "UTC") =
        Sessions(store, clock, SessionRules(), date, { zone })
    private fun Sessions.waitAndStart(clock: FakeClock) { openCountdown(); clock.elapsed += status().waitRemaining; start() }
    private fun rejected(action: () -> Unit) {
        try { action() } catch (_: IllegalStateException) { return } catch (_: IllegalArgumentException) { return }
        fail("must be rejected")
    }
    @Test fun bundledRulesMatchTheApprovedTimes() {
        assertEquals(SessionRules(5 * minute, minute, minute, 5 * minute), BucketPolicy.parse(asset("app-buckets.json")).rules)
    }
    @Test fun sessionNeedsTheWholeWaitAndNeverExtendsOnRead() {
        val store = MemoryStore(); val clock = FakeClock(); var access = sessions(store, clock)
        rejected { access.start() }
        access.openCountdown(); clock.elapsed += minute - 1
        rejected { access.start() }
        assertEquals(1, access.status().waitRemaining); assertEquals(0, access.remaining())
        clock.elapsed += 1; access.start()
        assertEquals(5 * minute, access.remaining())
        clock.elapsed += 2 * minute
        access = sessions(store, clock) // Same-boot process recreation
        assertEquals(3 * minute, access.remaining())
        clock.elapsed += 3 * minute; assertEquals(0, access.remaining())
    }
    @Test fun waitAdvancesOnlyOnTheCountdown() {
        val store = MemoryStore(); val clock = FakeClock(); var access = sessions(store, clock)
        assertFalse(access.status().waitStarted)
        access.openCountdown(); clock.elapsed += 20_000; access.pauseCountdown()
        clock.elapsed += 4 * minute
        access = sessions(store, clock)
        assertTrue(access.status().waitStarted); assertEquals(40_000, access.status().waitRemaining)
        access.openCountdown(); clock.elapsed += 10_000; assertEquals(30_000, access.status().waitRemaining)
        access.openCountdown(); assertEquals(30_000, access.status().waitRemaining) // Reopening is not a restart
    }
    @Test fun pausedAndReadyWaitsLapseAfterFiveMinutes() {
        listOf(20_000L, 3 * minute).forEach { watched ->
            val store = MemoryStore(); val clock = FakeClock(); val access = sessions(store, clock)
            access.openCountdown(); clock.elapsed += watched; access.pauseCountdown()
            clock.elapsed += 5 * minute; assertEquals((minute - watched).coerceAtLeast(0), access.status().waitRemaining)
            clock.elapsed += 1; assertEquals(minute, access.status().waitRemaining); assertFalse(access.status().waitStarted)
            access.openCountdown(); rejected { access.start() }
        }
    }
    @Test fun readyWaitStillNeedsTheCountdownScreenToStart() {
        val clock = FakeClock(); val access = sessions(MemoryStore(), clock)
        access.openCountdown(); clock.elapsed += minute; access.pauseCountdown()
        rejected { access.start() }
        access.openCountdown(); access.start(); assertEquals(5 * minute, access.remaining())
    }
    @Test fun eachStartedSessionAddsAMinuteUntilMidnight() {
        val store = MemoryStore(); val clock = FakeClock(); var date = day; val access = sessions(store, clock, { date })
        for (number in 1..20) {
            assertEquals(number * minute, access.waitTotal())
            access.waitAndStart(clock); clock.elapsed += 5 * minute
        }
        access.openCountdown(); clock.elapsed += 1000; access.pauseCountdown() // Abandoned waits do not count
        assertEquals(21 * minute, access.waitTotal())
        assertEquals(21 * minute, sessions(store, clock, { date }).waitTotal())
        date = date.plusDays(1); assertEquals(minute, access.waitTotal())
    }
    @Test fun nextWaitCannotBeginDuringASession() {
        val clock = FakeClock(); val access = sessions(MemoryStore(), clock)
        access.waitAndStart(clock)
        rejected { access.openCountdown() }; rejected { access.start() }
        clock.elapsed += 5 * minute; access.openCountdown()
        assertEquals(2 * minute, access.status().waitRemaining)
    }
    @Test fun bootAndCorruptStateNeverManufactureAccess() {
        val store = MemoryStore(); val clock = FakeClock(); val access = sessions(store, clock)
        access.waitAndStart(clock)
        clock.bootId = "boot2"; assertEquals(0, access.remaining())
        clock.bootId = null; assertEquals(0, access.remaining()); rejected { access.openCountdown() }
        clock.bootId = "boot1"
        for (bad in listOf("boot1|9999999999999", "boot1|", "bad", "")) { store.values[Sessions.SESSION] = bad; assertEquals(0, access.remaining()) }
        store.values["session:com.example.old"] = "boot1|${clock.elapsed + minute}"; assertEquals(0, access.remaining())
        for (bad in listOf("bad", "boot2|60000|${clock.elapsed}", "boot1|60000|${clock.elapsed + 1}", "boot1|-5|${clock.elapsed}", "boot1|60000|x")) {
            store.values["wait"] = bad; assertFalse(bad, access.status().waitStarted)
        }
        store.values["waitLevel"] = "$day|-4"; assertEquals(minute, access.waitTotal())
        store.values["waitLevel"] = "junk"; assertEquals(minute, access.waitTotal())
    }
    @Test fun rebootDuringTheCountdownDiscardsProgress() {
        val clock = FakeClock(); val access = sessions(MemoryStore(), clock)
        access.openCountdown(); clock.elapsed += minute; clock.bootId = "boot2"
        assertEquals(minute, access.status().waitRemaining); rejected { access.start() }
    }
    @Test fun failedSaveStartsNothingAndCanBeRetried() {
        val store = MemoryStore(); val clock = FakeClock(); val access = sessions(store, clock)
        access.openCountdown(); clock.elapsed += minute; store.fail = true
        rejected { access.start() }
        assertEquals(0, access.remaining()); assertEquals(0, access.openedToday()); assertEquals(minute, access.waitTotal())
        store.fail = false; access.start()
        assertEquals(5 * minute, access.remaining()); assertEquals(1, access.openedToday()); assertEquals(2 * minute, access.waitTotal())
    }
    @Test fun failedPauseLosesProgressRatherThanGainingIt() {
        val store = MemoryStore(); val clock = FakeClock(); val access = sessions(store, clock)
        access.openCountdown(); clock.elapsed += 30_000; store.fail = true
        rejected { access.pauseCountdown() }
        assertEquals(minute, access.status().waitRemaining)
    }
    @Test fun countsSurviveRestartAndKeepEarlierPerAppCounts() {
        val store = MemoryStore(); val clock = FakeClock()
        store.values["grant:$day|UTC"] = """{"com.example.one":2,"com.example.two":1}"""
        sessions(store, clock).waitAndStart(clock)
        assertEquals(4, sessions(store, clock).openedToday())
        assertEquals(2 * minute, sessions(store, clock).waitTotal()) // Older counts do not lengthen the wait
    }
    @Test fun corruptGrantCountCannotAppearCompleteAndDoesNotPreventGrant() {
        val store = MemoryStore(); val clock = FakeClock()
        store.values["grantCountingStart"] = "${day.minusDays(1)}|UTC"
        store.values["grant:$day|UTC"] = "bad"
        val access = sessions(store, clock)
        assertFalse(access.countReliableToday())
        access.waitAndStart(clock)
        assertEquals(5 * minute, access.remaining()); assertEquals(1, access.openedToday())
        assertFalse(access.countReliableToday())
    }
    @Test fun grantCoverageIsCompleteOnlyAfterTrackingStartsAndInTheSameZone() {
        val store = MemoryStore(); val date = LocalDate.of(2026, 10, 31)
        store.values["grantCountingStart"] = "2026-10-29|America/New_York"
        val access = sessions(store, FakeClock(), { date }, "America/New_York")
        assertFalse(access.countReliable(LocalDate.of(2026, 10, 29), "America/New_York"))
        assertTrue(access.countReliable(LocalDate.of(2026, 10, 30), "America/New_York"))
        assertFalse(access.countReliable(date, "UTC"))
    }
    @Test fun clockTextRoundsUp() {
        assertEquals(listOf("0:00", "0:01", "1:00", "4:12", "12:05"), listOf(0L, 1L, 59_001L, 252_000L, 725_000L).map(::clockText))
    }
    @Test fun quotesAreSourcedAndFitTheScreen() {
        val corpus = Quotes.parse(asset("quotes.json"))
        Quotes(corpus, MemoryStore()) // Enforces unique text and IDs, metadata and length
        assertTrue(corpus.size >= 140)
        assertEquals(6, corpus.count { it.license == "CC0-1.0" })
        corpus.filter { it.license != "CC0-1.0" }.forEach {
            assertEquals(it.id, "Public domain", it.license)
            assertTrue(it.id, it.source.matches(Regex("Translated by [A-Z].+; https://(www\\.gutenberg\\.org|en\\.wikisource\\.org)/.+")))
            assertTrue(it.id, it.attribution.matches(Regex("(Marcus Aurelius|Epictetus|Seneca), .+ [0-9.]+")))
        }
    }
    @Test fun canceledAttemptsAndProcessRecreationDoNotRepeatQuotes() {
        val store = MemoryStore(); val corpus = Quotes.parse(asset("quotes.json"))
        var previous = ""
        repeat(500) { val current = Quotes(corpus, store).next(); assertNotEquals(previous, current.id); previous = current.id }
    }
}
