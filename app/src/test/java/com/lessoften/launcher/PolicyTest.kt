package com.lessoften.launcher

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class MemoryStore : DurableStore {
    val values = mutableMapOf<String, String>()
    var fail = false
    override fun get(key: String) = values[key]
    override fun keys() = values.keys.toSet()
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
    private fun sessions(store: DurableStore, clock: FakeClock, date: () -> LocalDate = { day }) = Sessions(store, clock, SessionRules(), date)
    private fun Sessions.waitAndStart(clock: FakeClock) { openCountdown(); clock.elapsed += status().waitRemaining; start() }
    private fun rejected(action: () -> Unit) {
        try { action() } catch (_: IllegalStateException) { return } catch (_: IllegalArgumentException) { return }
        fail("must be rejected")
    }
    @Test fun bundledRulesMatchTheApprovedTimes() {
        assertEquals(SessionRules(5 * minute, minute, 5 * minute), BucketPolicy.parse(asset("app-buckets.json")).rules)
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
            val clock = FakeClock(); val access = sessions(MemoryStore(), clock)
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
    @Test fun waitNeverGrowsAndCannotBeginDuringASession() {
        val clock = FakeClock(); val access = sessions(MemoryStore(), clock)
        repeat(5) {
            assertEquals(minute, access.status().waitRemaining)
            access.waitAndStart(clock)
            rejected { access.openCountdown() }; rejected { access.start() }
            clock.elapsed += 5 * minute
        }
    }
    @Test fun bootAndCorruptStateNeverManufactureAccess() {
        val store = MemoryStore(); val clock = FakeClock(); val access = sessions(store, clock)
        access.waitAndStart(clock)
        clock.bootId = "boot2"; assertEquals(0, access.remaining())
        clock.bootId = null; assertEquals(0, access.remaining()); rejected { access.openCountdown() }
        clock.bootId = "boot1"
        for (bad in listOf("boot1|9999999999999", "boot1|", "bad", "")) { store.values[Sessions.SESSION] = bad; assertEquals(0, access.remaining()) }
        val now = clock.elapsed
        for (bad in listOf("bad", "boot2|60000|$now|", "boot1|60000|${now + 1}|", "boot1|-5|$now|", "boot1|60000|x|", "boot1|60000|$now", "boot1|60000|$now|other.app")) {
            store.values["wait:session"] = bad; assertFalse(bad, access.status().waitStarted)
        }
    }
    @Test fun rebootDuringTheCountdownDiscardsProgress() {
        val clock = FakeClock(); val access = sessions(MemoryStore(), clock)
        access.openCountdown(); clock.elapsed += minute; clock.bootId = "boot2"
        assertEquals(minute, access.status().waitRemaining); rejected { access.start() }
    }
    @Test fun failedSaveStartsNothingAndCanBeRetried() {
        val store = MemoryStore(); val clock = FakeClock(); val access = sessions(store, clock); val usage = DailyUsage(store, clock) { day }
        access.openCountdown(); clock.elapsed += minute; store.fail = true
        rejected { access.start() }
        assertEquals(0, access.remaining()); assertEquals(0, usage.sessions(day))
        store.fail = false; access.start()
        assertEquals(5 * minute, access.remaining()); assertEquals(1, usage.sessions(day))
    }
    @Test fun failedPauseLosesProgressRatherThanGainingIt() {
        val store = MemoryStore(); val clock = FakeClock(); val access = sessions(store, clock)
        access.openCountdown(); clock.elapsed += 30_000; store.fail = true
        rejected { access.pauseCountdown() }
        assertEquals(minute, access.status().waitRemaining)
    }
    private fun policy(store: DurableStore) = BucketPolicy(listOf(ConfiguredApp("home", "Home", Bucket.Primary),
        ConfiguredApp("mail", "Mail", Bucket.Secondary), ConfiguredApp("video", "Video", Bucket.Restricted)), store = store)
    @Test fun restrictingIsImmediateAndSurvivesRestart() {
        val store = MemoryStore(); policy(store).restrict("mail")
        assertEquals(Bucket.Restricted, policy(store).bucket("mail"))
        rejected { policy(store).restrict("home") }
        store.values[BucketPolicy.choiceKey("home")] = "Restricted"; assertEquals(Bucket.Primary, policy(store).bucket("home"))
        store.values[BucketPolicy.choiceKey("video")] = "junk"; assertEquals(Bucket.Restricted, policy(store).bucket("video"))
        store.values[BucketPolicy.choiceKey("new.app")] = "Primary"; assertEquals(Bucket.Restricted, policy(store).bucket("new.app"))
    }
    @Test fun unrestrictingNeedsThatAppsOwnFinishedWait() {
        val store = MemoryStore(); val clock = FakeClock(); val access = sessions(store, clock)
        rejected { access.finishMove("video") }
        access.openCountdown(); clock.elapsed += minute
        rejected { access.finishMove("video") } // A session wait does not count
        access.start()
        access.openCountdown("video"); clock.elapsed += minute - 1 // Allowed during a session, which does not skip it
        rejected { access.finishMove("video") }
        clock.elapsed += 1
        rejected { access.finishMove("new.app") }; rejected { access.openCountdown("new.app") }
        store.fail = true; rejected { access.finishMove("video") }
        assertEquals(Bucket.Restricted, policy(store).bucket("video"))
        store.fail = false; access.finishMove("video")
        assertEquals(Bucket.Secondary, policy(store).bucket("video"))
        assertEquals(minute, access.status("video").waitRemaining)
    }
    @Test fun waitsForDifferentPurposesDoNotShareProgress() {
        val clock = FakeClock(); val access = sessions(MemoryStore(), clock)
        access.openCountdown(); clock.elapsed += 50_000; access.pauseCountdown()
        access.openCountdown("video"); assertEquals(minute, access.status("video").waitRemaining)
        clock.elapsed += 40_000; access.pauseCountdown()
        assertEquals(10_000, access.status().waitRemaining)
        assertEquals(20_000, access.status("video").waitRemaining)
        assertEquals(minute, access.status("other").waitRemaining)
        access.openCountdown("other"); access.pauseCountdown() // Only one app's progress is kept
        assertEquals(minute, access.status("video").waitRemaining)
    }
    private fun DailyUsage.use(clock: FakeClock, millis: Long) {
        observe(true); repeat((millis / 500).toInt()) { clock.elapsed += 500; observe(true) }
    }
    @Test fun restrictedTimeCountsOnlyObservedUse() {
        val store = MemoryStore(); val clock = FakeClock(); val usage = DailyUsage(store, clock) { day }
        usage.use(clock, 61_000); usage.observe(false)
        assertEquals(61_000, usage.millis(day))
        clock.elapsed += minute; usage.observe(false); usage.observe(true) // Home or a locked screen
        assertEquals(61_000, usage.millis(day))
        clock.elapsed += 10 * minute; usage.observe(true) // Asleep or not running
        assertEquals(61_000, usage.millis(day))
        clock.elapsed += 1_500; usage.observe(false)
        assertEquals(62_500, DailyUsage(store, clock) { day }.millis(day)) // Saved for a restart
    }
    @Test fun restrictedTimeSplitsAtMidnightAndLosesLittleOnACrash() {
        val store = MemoryStore(); val clock = FakeClock(); var date = day; val usage = DailyUsage(store, clock) { date }
        usage.use(clock, 25_000)
        assertTrue(DailyUsage(store, clock) { date }.millis(day) >= 15_000)
        date = day.plusDays(1); usage.use(clock, 5_000); usage.observe(false)
        assertEquals(25_000, usage.millis(day)); assertEquals(5_000, usage.millis(date))
    }
    @Test fun failedUsageSaveKeepsTimeForTheNextOne() {
        val store = MemoryStore(); val clock = FakeClock(); val usage = DailyUsage(store, clock) { day }
        usage.use(clock, 5_000); store.fail = true; rejected { usage.observe(false) }
        store.fail = false; usage.observe(false)
        assertEquals(5_000, DailyUsage(store, clock) { day }.millis(day))
    }
    @Test fun upgradeKeepsSessionCountsAndDropsOldState() {
        val store = MemoryStore(); val clock = FakeClock()
        store.values.putAll(mapOf("grant:$day|UTC" to """{"com.example.one":2,"restricted-session":1}""", "grant:$day|Asia/Tokyo" to """{"restricted-session":1}""",
            "grant:${day.minusDays(1)}|UTC" to "bad", "grantCountingStart" to "x", "waitLevel" to "$day|4", "wait" to "boot1|1|1", "lastQuote" to "a"))
        repeat(2) { DailyUsage.migrate(store) }
        assertEquals(mapOf("sessions:$day" to "4", "lastQuote" to "a"), store.values)
        sessions(store, clock).waitAndStart(clock)
        assertEquals(5, DailyUsage(store, clock) { day }.sessions(day))
    }
    @Test fun historyKeepsSevenEarlierDays() {
        val store = MemoryStore()
        for (age in 0L..9L) { store.values["sessions:${day.minusDays(age)}"] = "1"; store.values["restricted:${day.minusDays(age)}"] = "1000" }
        store.values["sessions:junk"] = "1"; store.values["bucket:sessions"] = "Secondary"
        DailyUsage(store, FakeClock()) { day }.prune()
        assertEquals(17, store.values.size); assertTrue("bucket:sessions" in store.values)
        assertTrue("sessions:${day.minusDays(7)}" in store.values)
    }
    @Test fun everyPaintingIsBundledCreditedAndFreeToUse() {
        val json = org.json.JSONArray(asset("art/art.json")); val paintings = Painting.parse(asset("art/art.json"))
        assertEquals(12, paintings.size)
        assertEquals(paintings.map { "${it.id}.webp" }.toSet(), File("src/main/assets/art").list()!!.filter { it.endsWith(".webp") }.toSet())
        for (i in 0 until json.length()) json.getJSONObject(i).let {
            assertEquals("CC0-1.0", it.getString("license"))
            assertTrue(it.getString("source").startsWith("https://")); assertTrue(it.getString("museum").isNotBlank())
        }
        val store = MemoryStore(); var previous = ""
        repeat(200) { val next = Paintings(paintings, store).next().id; assertNotEquals(previous, next); previous = next }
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
