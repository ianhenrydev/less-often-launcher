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
        assertEquals(listOf(6, 66, 32), Bucket.entries.map { bucket -> policy.entries.count { it.bucket == bucket } })
        assertEquals(listOf("Phone", "Messages", "Camera", "Maps", "Clock", "Settings"), policy.entries.filter { it.bucket == Bucket.Primary }.map { it.name })
        assertEquals(Bucket.Secondary, policy.bucket("com.Avelo.app"))
        assertEquals(Bucket.Secondary, policy.bucket("com.avelo.app"))
        assertEquals(Bucket.Secondary, policy.bucket("new.benign.app"))
        assertEquals(Bucket.Restricted, policy.bucket("com.beforesoft.launcher"))
        assertEquals(Bucket.Secondary, policy.bucket("com.android.vending"))
        assertEquals(Bucket.Secondary, policy.bucket("com.bose.bosemusic"))
        assertEquals(Bucket.Secondary, policy.bucket("com.usenocturne.nocturne"))
        assertEquals(Bucket.Secondary, policy.bucket("com.cincsystems.ppm1"))
        assertEquals(Bucket.Secondary, policy.bucket("com.comit.caregiver"))
    }
    @Test fun onlyBrowserCustomTabsAreEmbedded() {
        assertTrue(EmbeddedBrowser.isCustomTab("com.android.chrome", "org.chromium.chrome.browser.customtabs.CustomTabActivity"))
        assertTrue(EmbeddedBrowser.isCustomTab("com.android.chrome", "org.chromium.chrome.browser.customtabs.TranslucentCustomTabActivity"))
        assertTrue(EmbeddedBrowser.isCustomTab("org.mozilla.firefox", "org.mozilla.fenix.customtabs.ExternalAppBrowserActivity"))
        assertFalse(EmbeddedBrowser.isCustomTab("com.android.chrome", "org.chromium.chrome.browser.ChromeTabbedActivity"))
        assertFalse(EmbeddedBrowser.isCustomTab("org.mozilla.firefox", "org.mozilla.fenix.HomeActivity"))
        assertFalse(EmbeddedBrowser.isCustomTab("com.android.chrome", null))
        assertFalse(EmbeddedBrowser.isCustomTab("com.example.app", "org.chromium.chrome.browser.customtabs.CustomTabActivity"))
    }
    @Test(expected = IllegalArgumentException::class) fun duplicateAssignmentsFailClosed() {
        BucketPolicy(listOf(ConfiguredApp("a", "One", Bucket.Primary), ConfiguredApp("a", "Two", Bucket.Secondary)))
    }
    @Test fun independentDurableDeadlinesNeverExtendOnRead() {
        val store = MemoryStore(); val clock = FakeClock()
        var sessions = Sessions(store, clock, 600_000)
        sessions.grant("sleeper"); clock.elapsed += 100_000; sessions.grant("chrome")
        assertEquals(500_000, sessions.remaining("sleeper")); assertEquals(600_000, sessions.remaining("chrome"))
        sessions = Sessions(store, clock, 600_000) // Same-boot process recreation
        assertEquals(500_000, sessions.remaining("sleeper"))
        clock.elapsed += 500_000
        assertEquals(0, sessions.remaining("sleeper")); assertEquals(100_000, sessions.remaining("chrome"))
        clock.elapsed += 100_000; assertEquals(0, sessions.remaining("chrome"))
    }
    @Test fun bootAndCorruptStateNeverManufactureAccess() {
        val store = MemoryStore(); val clock = FakeClock(); val sessions = Sessions(store, clock, 600_000)
        sessions.grant("a"); clock.bootId = "boot2"; assertEquals(0, sessions.remaining("a"))
        clock.bootId = null; assertEquals(0, sessions.remaining("a"))
        clock.bootId = "boot1"; store.values["session:a"] = "boot1|9999999999999"; assertEquals(0, sessions.remaining("a"))
        store.values["session:a"] = "bad"; assertEquals(0, sessions.remaining("a"))
    }
    @Test(expected = IllegalStateException::class) fun failedCommitDoesNotGrant() {
        val store = MemoryStore().apply { fail = true }
        Sessions(store, FakeClock(), 600_000).grant("a")
    }
    @Test fun grantsAndCountsCommitTogetherAndSurviveRestart() {
        val store = MemoryStore(); val clock = FakeClock(); val date = LocalDate.of(2026, 10, 30)
        var sessions = Sessions(store, clock, 600_000, { date }, { "America/New_York" })
        sessions.grant("a"); sessions.grant("b")
        sessions = Sessions(store, clock, 600_000, { date }, { "America/New_York" })
        assertEquals(1, sessions.openedToday("a")); assertEquals(2, sessions.openedToday())
        store.fail = true
        try { sessions.grant("a"); fail("commit must fail") } catch (_: IllegalStateException) { }
        assertEquals(1, sessions.openedToday("a"))
    }
    @Test fun corruptGrantCountCannotAppearCompleteAndDoesNotPreventGrant() {
        val date = LocalDate.of(2026, 10, 30); val store = MemoryStore(); val clock = FakeClock()
        store.values["grantCountingStart"] = "2026-10-29|UTC"
        store.values["grant:2026-10-30|UTC"] = "bad"
        val sessions = Sessions(store, clock, 600_000, { date }, { "UTC" })
        assertFalse(sessions.countReliableToday())
        sessions.grant("a")
        assertEquals(600_000, sessions.remaining("a")); assertEquals(1, sessions.openedToday("a"))
        assertFalse(sessions.countReliableToday())
    }
    @Test fun grantCoverageIsCompleteOnlyAfterTrackingStartsAndInTheSameZone() {
        val store = MemoryStore(); val date = LocalDate.of(2026, 10, 31)
        store.values["grantCountingStart"] = "2026-10-29|America/New_York"
        val sessions = Sessions(store, FakeClock(), 600_000, { date }, { "America/New_York" })
        assertFalse(sessions.countReliable(LocalDate.of(2026, 10, 29), "America/New_York"))
        assertTrue(sessions.countReliable(LocalDate.of(2026, 10, 30), "America/New_York"))
        assertFalse(sessions.countReliable(date, "UTC"))
    }
    @Test fun quotesMatchWordsIgnoringPunctuationCaseAndWhitespace() {
        val quote = Quote("t", "We know what we are, but know not what we may be.", "a", "Public domain", "s")
        assertTrue(Quotes.matches("We know what we are, but know not what we may be.", quote))
        assertTrue(Quotes.matches("  WE know what\n we are   but know not what we may be  ", quote))
        assertTrue(Quotes.matches("\u00A0we\u2003know\twhat we are; but know not what we may be!", quote))
        assertFalse(Quotes.matches("We know what we are, but know not what we may", quote))
        assertFalse(Quotes.matches("We know who we are, but know not what we may be.", quote))
        val hyphen = Quote("h", "Time is but the stream I go a-fishing in.", "a", "Public domain", "s")
        assertTrue(Quotes.matches("time is but the stream i go a fishing in", hyphen))
        assertTrue(Quotes.matches("Time is but the stream I go a-fishing in", hyphen))
        val apostrophe = Quote("p", "Do not admire your clothes, don't be angry.", "a", "Public domain", "s")
        assertTrue(Quotes.matches("Do not admire your clothes dont be angry", apostrophe))
        assertTrue(Quotes.matches("Do not admire your clothes, don\u2019t be angry.", apostrophe))
    }
    @Test fun bundledQuotesAreAttributedPublicDomainAndTypeable() {
        val corpus = Quotes.parse(asset("quotes.json"))
        assertTrue(corpus.size >= 20)
        assertTrue(corpus.all { it.license == "Public domain" && it.attribution.isNotBlank() })
        // Only characters a phone keyboard types directly: no curly quotes or long dashes.
        assertTrue(corpus.all { Regex("[A-Za-z ,;:.?!'-]+").matches(it.text) })
        Quotes(corpus, MemoryStore())
    }
    @Test fun canceledAttemptsAndProcessRecreationDoNotRepeatQuotes() {
        val store = MemoryStore(); val corpus = Quotes.parse(asset("quotes.json"))
        var previous = ""
        repeat(500) {
            val current = Quotes(corpus, store).next()
            assertNotEquals(previous, current.id); previous = current.id
            assertTrue(current.text.split(' ').size in 6..16)
        }
    }
}
