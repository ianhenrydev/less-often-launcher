package com.lessoften.probe

import android.app.*
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.*
import android.net.Uri
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray

/** Sits through the actual wait: never a grant endpoint, modified production duration, or private preferences. */
class ProbeInstrumentation : Instrumentation() {
    private lateinit var automation: UiAutomation
    private var mode = "smoke"
    private val launcher = "com.lessoften.launcher"
    private val probe = "com.lessoften.probe"
    private var grantRequestedAt = 0L
    private var grantObservedAt = 0L
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); mode = arguments?.getString("mode") ?: "smoke"; start() }
    override fun onStart() {
        automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        @Suppress("DEPRECATION")
        val wakeLock = targetContext.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "$probe:acceptance")
        try {
            check(!targetContext.getSystemService(KeyguardManager::class.java).isKeyguardLocked) { "Unlock the Pixel before interactive device tests" }
            wakeLock.acquire(15 * 60_000L)
            check(shell("settings get secure enabled_accessibility_services").contains("$launcher/")) { "Enable Less Often accessibility first" }
            when (mode) {
                "display" -> displayRoundTrip()
                "notification" -> notification()
                "launcher" -> launcherNavigation()
                "color-transitions" -> colorTransitions()
                "manage" -> manageApps()
                "card" -> sessionCard()
                else -> smoke()
            }
            finish(0, Bundle().apply { putString("stream", "PASS: $mode\n") })
        } catch (e: Throwable) {
            report("Visible window metadata: " + automation.windows.joinToString { "type=${it.type},focused=${it.isFocused},package=${it.root?.packageName}" })
            key(KeyEvent.KEYCODE_HOME)
            finish(1, Bundle().apply { putString("stream", "FAIL: ${e.message}\n${e.stackTraceToString()}\n") })
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }
    private fun report(message: String) { sendStatus(0, Bundle().apply { putString("stream", "$message\n") }) }
    private fun shell(command: String) = automation.executeShellCommand(command).use {
        ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
    }
    private fun nodes(pkg: String): List<AccessibilityNodeInfo> {
        fun visit(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = listOf(node) +
            (0 until node.childCount).flatMap { i -> node.getChild(i)?.let { visit(it) } ?: emptyList() }
        return automation.windows.mapNotNull { it.root }.filter { it.packageName?.toString() == pkg }.flatMap { visit(it) }
    }
    private fun waitUntil(message: String, timeout: Long = 10_000, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < until) { if (condition()) return; SystemClock.sleep(100) }
        error(message)
    }
    private val startLabel = "Start 5-minute session"
    private fun isGate() = nodes(launcher).any { it.text?.toString() == "Do you really want to do this?" || it.text?.toString() == "Ready, if you still want to." }
    private fun waitSeconds(): Int? = nodes(launcher).mapNotNull { it.text?.toString() }.firstOrNull { it.matches(Regex("\\d+:\\d\\d")) }
        ?.split(':')?.let { it[0].toInt() * 60 + it[1].toInt() }
    private fun openDestination(value: String) {
        shell("am start -a android.intent.action.VIEW -d $value -n $probe/.ProbeActivity")
    }
    private fun key(code: Int) {
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_HOME) {
            shell("input keyevent $code")
            return
        }
        val time = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            automation.injectInputEvent(KeyEvent(time, SystemClock.uptimeMillis(), action, code, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD), true)
        }
    }
    private fun quote(): String {
        val array = JSONArray(context.assets.open("quotes.json").bufferedReader().use { it.readText() })
        val texts = (0 until array.length()).map { array.getJSONObject(it).getString("text") }
        return nodes(launcher).firstNotNullOfOrNull { node -> node.text?.toString()?.takeIf { it in texts } } ?: error("No quote")
    }
    /** Read-only check of the shared deadline, never a grant/write endpoint. */
    private fun accessRemaining(): Long {
        val xml = shell("run-as $launcher cat shared_prefs/runtime.xml")
        val record = Regex("<string name=\"session:shared\">([^<]+)</string>").find(xml)?.groupValues?.get(1)?.split('|') ?: return 0
        val boot = android.provider.Settings.Global.getInt(targetContext.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1).toString()
        if (record.firstOrNull() != boot) return 0
        return ((record.getOrNull(1)?.toLongOrNull() ?: 0) - SystemClock.elapsedRealtime()).takeIf { it in 1..300_000 } ?: 0
    }
    private fun restrictedMillis() = Regex("<string name=\"restricted:${java.time.LocalDate.now()}\">(\\d+)<").find(shell("run-as $launcher cat shared_prefs/runtime.xml"))?.groupValues?.get(1)?.toLong() ?: 0L
    private fun requireLocked() = check(accessRemaining() == 0L) { "Let the active session expire before this mode" }
    private fun startButton(startLabel: String = this.startLabel) = nodes(launcher).firstOrNull { it.text?.toString() == startLabel && it.isVisibleToUser }
    private fun finishWait(label: String = startLabel) {
        val left = waitSeconds() ?: error("Countdown missing")
        report("Waiting ${left}s on the countdown")
        if (left > 0) check(startButton(label) == null) { "Session could start before the wait finished" }
        val began = SystemClock.elapsedRealtime()
        waitUntil("The wait did not finish", left * 1000L + 5_000) { check(isGate()) { "Countdown closed during the wait" }; startButton(label) != null }
        check(SystemClock.elapsedRealtime() - began >= (left - 2) * 1000L) { "The wait finished early" }
        grantRequestedAt = SystemClock.elapsedRealtime()
        check(startButton(label)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        waitUntil("Countdown did not close after starting") { !isGate() }
        grantObservedAt = SystemClock.elapsedRealtime()
    }
    private fun pillFrame(): android.graphics.Rect? {
        val dump = shell("dumpsys window windows")
        val block = dump.split(Regex("(?m)^  Window #")).firstOrNull { it.lineSequence().first().contains("Less Often session timer") } ?: return null
        return Regex("[ m]frame=\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]", RegexOption.IGNORE_CASE).find(block)?.destructured
            ?.let { (l, t, r, b) -> android.graphics.Rect(l.toInt(), t.toInt(), r.toInt(), b.toInt()) }
    }
    private fun tap(node: AccessibilityNodeInfo) {
        val bounds = android.graphics.Rect(); node.getBoundsInScreen(bounds)
        shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
    }
    private fun clickText(text: String) {
        var node = nodes(launcher).lastOrNull { it.text?.toString() == text } ?: error("Launcher text missing: $text")
        while (!node.isClickable) node = node.parent ?: error("Not clickable: $text")
        tap(node)
    }
    private fun launcherNavigation() {
        requireLocked()
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Primary Home not shown") { nodes(launcher).any { it.text?.toString() == "Phone" } }
        val primary = listOf("Phone", "Messages", "Camera", "Maps", "Clock", "Settings")
        val visible = nodes(launcher).mapNotNull { it.text?.toString() }.filter { it in primary }.distinct()
        check(visible == primary) { "Wrong Home entry order: $visible" }
        clickText("Settings")
        waitUntil("Primary Settings did not launch directly") { automation.windows.any {
            it.root?.packageName?.toString() in setOf("com.android.settings", "com.google.android.settings.intelligence")
        } }
        check(!isGate())
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Home did not return") { nodes(launcher).any { it.text?.toString() == "Secondary" } }
        clickText("Secondary")
        waitUntil("Secondary drawer missing") { nodes(launcher).any { it.text?.toString() == "Manage apps" } && nodes(launcher).none { it.text?.toString() == "Phone" } }
        clickText("Calculator")
        waitUntil("Secondary Calculator did not launch directly") { automation.windows.any { it.root?.packageName?.toString() == "com.google.android.calculator" } }
        check(!isGate())
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Home did not return after Calculator") { nodes(launcher).any { it.text?.toString() == "Restricted session" } }
        check(nodes(launcher).none { it.text?.toString() == "Restricted" }) { "Home has a second way into Restricted apps" }
        clickText("Restricted session")
        waitUntil("Home card did not open the countdown") { isGate() }
        val previous = quote()
        key(KeyEvent.KEYCODE_BACK)
        waitUntil("Back did not cancel the countdown") { !isGate() }
        waitUntil("Home not available after Back") { nodes(launcher).any { it.text?.toString() == "Restricted session" } }
        clickText("Restricted session")
        waitUntil("Countdown did not open again") { isGate() }
        check(quote() != previous)
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Home did not cancel the countdown") { !isGate() }
        waitUntil("Home card missing after cancel") { nodes(launcher).any { it.text?.toString() == "Restricted session" } }
        val card = android.graphics.Rect().also { nodes(launcher).last { node -> node.text?.toString() == "Restricted session" }.getBoundsInScreen(it) }
        report("Session card at ${card.centerX()} ${card.centerY()}")
        report("PASS: exact Home order; Primary and Secondary open directly; one way into Restricted; Back/Home cancellation; quote differs")
    }
    private fun sessionCard() {
        requireLocked()
        fun openCard() {
            key(KeyEvent.KEYCODE_HOME)
            waitUntil("Home missing") { !isGate() && nodes(launcher).any { it.text?.toString() == "Restricted session" } }
            clickText("Restricted session")
            waitUntil("Home card did not open the countdown") { isGate() }
        }
        openCard()
        val label = listOf("Start 1-minute wait", "Resume wait").first { startButton(it) != null }
        val before = waitSeconds()
        SystemClock.sleep(3_000)
        check(waitSeconds() == before) { "The wait started without its button" }
        check(startButton() == null)
        check(startButton(label)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        waitUntil("The button did not start the wait") { startButton(label) == null }
        SystemClock.sleep(4_000)
        openCard()
        val paused = waitSeconds() ?: error("Countdown missing")
        check(paused < before!!) { "The wait did not advance after its button" }
        SystemClock.sleep(2_000)
        check(waitSeconds() == paused) { "A paused wait resumed without its button" }
        check(startButton("Resume wait")!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        waitUntil("The wait did not resume") { startButton("Resume wait") == null }
        finishWait()
        waitUntil("The Restricted drawer did not open") { nodes(launcher).any { it.text?.toString()?.startsWith("All open") == true } }
        key(KeyEvent.KEYCODE_HOME)
        report("PASS: the Home card waits for its button to start and resume, then opens the Restricted drawer")
    }
    private fun probeRow(): AccessibilityNodeInfo {
        repeat(40) {
            nodes(launcher).firstOrNull { it.text?.toString() == "Less Often Test Probe" && it.isVisibleToUser }?.let { return it }
            check(nodes(launcher).first { it.isScrollable }.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) { "Probe missing from Manage apps" }
            SystemClock.sleep(250)
        }
        error("Probe missing from Manage apps")
    }
    private fun toggleProbe() {
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Home missing") { nodes(launcher).any { it.text?.toString() == "Secondary" } }
        clickText("Secondary")
        waitUntil("Manage apps missing") { nodes(launcher).any { it.text?.toString() == "Manage apps" } }
        clickText("Manage apps")
        waitUntil("Manage apps did not open") { nodes(launcher).any { it.text?.toString()?.startsWith("Switch an app on") == true } }
        var node = probeRow()
        while (!node.isClickable) node = node.parent ?: error("Probe row is not clickable")
        tap(node)
    }
    /** Only the disposable probe is moved; the user's own choices are never touched. */
    private fun manageApps() {
        openDestination("lessoften-test://manage/1")
        waitUntil("Probe must start Restricted and locked") { isGate() }
        toggleProbe()
        val label = "Move Less Often Test Probe to Secondary"
        waitUntil("Unrestricting did not open a countdown") { isGate() }
        check((waitSeconds() ?: 0) >= 57) { "Unrestricting used progress from another wait" }
        finishWait(label)
        openDestination("lessoften-test://manage/2")
        waitUntil("Unrestricted app did not open") { nodes(probe).any { it.text?.toString() == "Destination: lessoften-test://manage/2" } }
        SystemClock.sleep(1_500); check(!isGate()) { "Unrestricted app was still gated" }
        check(shell("settings get secure accessibility_display_daltonizer_enabled").trim() == "0") { "Unrestricted app is still gray" }
        toggleProbe()
        SystemClock.sleep(800); check(!isGate()) { "Restricting asked for a wait" }
        openDestination("lessoften-test://manage/3")
        waitUntil("Restricting did not take effect") { isGate() }
        key(KeyEvent.KEYCODE_HOME)
        report("PASS: unrestricting needs its own full wait, then opens directly in color; restricting is immediate")
    }
    private fun notification() {
        requireLocked()
        key(KeyEvent.KEYCODE_HOME)
        val manager = targetContext.getSystemService(NotificationManager::class.java)
        ProbeNotifications.post(targetContext)
        waitUntil("Native notification missing while package locked") { manager.activeNotifications.any { it.id == 42 } }
        val native = manager.activeNotifications.first { it.id == 42 }.notification
        check(native.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == "Destination 42; no personal data")
        // Exercise the real native inline-action PendingIntent with a synthetic RemoteInput response.
        val reply = native.actions.first { it.title.toString() == "Reply test" }
        val result = Intent()
        RemoteInput.addResultsToIntent(reply.remoteInputs, result, Bundle().apply { putCharSequence("reply", "synthetic test") })
        reply.actionIntent.send(targetContext, 0, result)
        waitUntil("Native inline reply did not complete") {
            manager.activeNotifications.any { it.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == "Inline reply received without opening the app" }
        }
        check(!isGate()) { "Background inline reply opened an unexpected gate" }
        report("PASS: native notification persists with preview; native inline-action PendingIntent works while locked without opening an app")
        ProbeNotifications.post(targetContext)
        check(automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS))
        fun ownNotification(): AccessibilityNodeInfo? = (automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow))
            .flatMap { it.findAccessibilityNodeInfosByText("Less Often synthetic notification") + it.findAccessibilityNodeInfosByText("Less Often Test Probe") }.firstOrNull()
        val shadeUntil = SystemClock.elapsedRealtime() + 4000
        while (ownNotification() == null && SystemClock.elapsedRealtime() < shadeUntil) SystemClock.sleep(100)
        val found = ownNotification()
        if (found != null) {
            var row: AccessibilityNodeInfo = found
            while (!row.isClickable) row = row.parent ?: error("Native notification row is not clickable")
            check(row.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            report("Native notification row tapped in system shade")
        } else {
            key(KeyEvent.KEYCODE_HOME)
            report("NOTE: shade text unavailable to automation; executing this notification's actual content PendingIntent. Literal tray-tap check remains manual.")
            native.contentIntent.send(
                targetContext, 0, null, null, null, null,
                ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle())
        }
        waitUntil("Notification activity was not gated") { isGate() }
        finishWait()
        waitUntil("Native notification destination was discarded") {
            nodes(probe).any { it.text?.toString() == "Destination: lessoften-test://notification/42" }
        }
        report("PASS: native notification content destination gated and preserved")
        shell("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $probe/.OtherEntry")
        waitUntil("Alias did not share the session") { nodes(probe).any { it.text?.toString() == "Destination: generic-home" } }
        check(!isGate())
        report("PASS: separate launcher alias shares the session")
        key(KeyEvent.KEYCODE_HOME)
        // Leave only synthetic content foregrounded with its window keep-awake flag between stages.
        if (mode == "notification") openDestination("lessoften-test://ready/next-stage")
        manager.cancel(42)
    }
    private fun displayRoundTrip() {
        requireLocked()
        // Ordinary app transitions exercise the production journal; never mutate secure values in the test.
        val before = listOf("accessibility_display_daltonizer", "accessibility_display_daltonizer_enabled").associateWith {
            shell("settings get secure $it").trim()
        }
        val component = shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p com.sleeperbot")
            .lineSequence().map { it.trim() }.lastOrNull { it.startsWith("com.sleeperbot/") } ?: error("Sleeper launcher entry is missing")
        val launch = shell("am start -W -n $component")
        check(!launch.contains("Error:")) { "Sleeper test launch failed: $launch" }
        waitUntil("Sleeper was not gated") { isGate() }
        check(shell("settings get secure accessibility_display_daltonizer").trim() == "0")
        check(shell("settings get secure accessibility_display_daltonizer_enabled").trim() == "1")
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Home did not restore baseline") { before.all { (key, value) -> shell("settings get secure $key").trim() == value } }
        report("PASS: Sleeper external gate; grayscale settings applied; Home restored exact observed baseline")
    }
    private fun colorTransitions() {
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Home not available for baseline") { nodes(launcher).any { it.text?.toString() == "Phone" } }
        SystemClock.sleep(600)
        val keys = listOf("accessibility_display_daltonizer", "accessibility_display_daltonizer_enabled")
        val baseline = keys.associateWith { android.provider.Settings.Secure.getString(targetContext.contentResolver, it) }
        if (accessRemaining() in 1..30_000) SystemClock.sleep(accessRemaining() + 100)
        val locked = accessRemaining() == 0L
        openDestination("lessoften-test://color/42")
        if (locked) { waitUntil("Locked probe was not gated") { isGate() }; finishWait() }
        waitUntil("Probe was not actually unlocked at its requested destination") {
            !isGate() && nodes(probe).any { it.text?.toString() == "Destination: lessoften-test://color/42" }
        }
        check(accessRemaining() > 30_000) { "A valid session was not committed for the transition test" }
        waitUntil("Grayscale did not activate") { android.provider.Settings.Secure.getString(targetContext.contentResolver, keys[1]) == "1" }
        val worker = HandlerThread("ColorTransitionObserver").apply { start() }
        val monitoring = java.util.concurrent.atomic.AtomicBoolean(false)
        val changes = java.util.concurrent.atomic.AtomicInteger(0)
        val colorSamples = java.util.concurrent.atomic.AtomicInteger(0)
        val observer = object : android.database.ContentObserver(Handler(worker.looper)) {
            override fun onChange(selfChange: Boolean) {
                if (monitoring.get()) {
                    changes.incrementAndGet()
                    if (android.provider.Settings.Secure.getString(targetContext.contentResolver, keys[1]) != "1") colorSamples.incrementAndGet()
                }
            }
        }
        targetContext.contentResolver.registerContentObserver(android.provider.Settings.Secure.getUriFor(keys[1]), false, observer)
        try {
            SystemClock.sleep(300)
            monitoring.set(true)
            shell("am start -W -n $probe/.ProbePageActivity --ei page 1")
            waitUntil("First distinct activity did not open") { nodes(probe).any { it.text?.toString() == "Activity page: 1" } }
            for (page in 2..16) {
                check(!isGate()) { "Probe session expired or locked before activity $page; retry with a fresh session" }
                check(nodes(probe).first { it.text?.toString()?.equals("Next activity", ignoreCase = true) == true }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitUntil("Activity $page did not open") { nodes(probe).any { it.text?.toString() == "Activity page: $page" } }
                SystemClock.sleep(70)
            }
            repeat(16) { key(KeyEvent.KEYCODE_BACK); SystemClock.sleep(70) }
            waitUntil("Back stack did not preserve the original destination") { nodes(probe).any { it.text?.toString() == "Destination: lessoften-test://color/42" } }
            SystemClock.sleep(300)
            monitoring.set(false)
            check(changes.get() == 0) { "Grayscale setting changed ${changes.get()} times during 32 same-package activity transitions; ${colorSamples.get()} callbacks observed color restored" }
            report("PASS: 32 actual activity transitions with zero grayscale-setting writes and original destination preserved")
        } finally {
            monitoring.set(false)
            targetContext.contentResolver.unregisterContentObserver(observer)
            worker.quitSafely()
            key(KeyEvent.KEYCODE_HOME)
        }
        waitUntil("Home did not restore the original display state") { baseline.all { (key, value) -> android.provider.Settings.Secure.getString(targetContext.contentResolver, key) == value } }
        report("PASS: Home restored both exact baseline settings after transition test")
    }
    private fun smoke() {
        requireLocked()
        val usedBefore = restrictedMillis()
        val started = SystemClock.elapsedRealtime()
        openDestination("lessoften-test://deep-link/42")
        waitUntil("Unknown launchable app was not gated") { isGate() }
        report("Gate observed within ${SystemClock.elapsedRealtime() - started} ms of test launch request (includes app startup)")
        val first = quote()
        SystemClock.sleep(6_000)
        check(startButton() == null) { "Session could start immediately" }
        val before = waitSeconds() ?: error("Countdown missing")
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Home left an actionable gate") { !isGate() }
        waitUntil("Home does not offer to resume the wait") { nodes(launcher).any { it.text?.toString() == "to wait. Tap to resume" } }
        val paused = waitSeconds() ?: error("Home does not show the paused wait")
        check(paused in before - 3..before) { "Pausing changed the wait from $before to $paused" }
        SystemClock.sleep(5_000)
        check(waitSeconds() == paused) { "The wait advanced away from the countdown" }
        openDestination("lessoften-test://deep-link/42")
        waitUntil("Canceled attempt did not gate again") { isGate() }
        check((waitSeconds() ?: -1) in paused - 3..paused) { "The wait did not resume where it paused" }
        check(quote() != first) { "Canceled quote repeated" }
        report("PASS: wait pauses on Home, holds while away, resumes, and shows another quote")
        check(automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS))
        waitUntil("Notification shade did not pause the countdown") { !isGate() }
        check(automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE))
        waitUntil("Countdown did not return after the shade closed") { isGate() }
        finishWait()
        waitUntil("External destination was discarded") { nodes(probe).any { it.text?.toString() == "Destination: lessoften-test://deep-link/42" } }
        waitUntil("Session timer missing over the Restricted app") { pillFrame() != null }
        val pill = pillFrame()!!
        shell("input tap ${pill.centerX()} ${pill.centerY()}")
        waitUntil("The session timer blocked a touch") { nodes(probe).any { it.text?.toString()?.equals("Underlying touches: 1", ignoreCase = true) == true } }
        report("PASS: timer shown at $pill; touches reach the app beneath it")
        key(KeyEvent.KEYCODE_HOME)
        waitUntil("Session timer stayed over Home") { pillFrame() == null }
        waitUntil("Home does not show the active session") { nodes(launcher).any { it.text?.toString() == "left. Tap for Restricted apps" } }
        shell("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n com.android.chrome/com.google.android.apps.chrome.Main")
        waitUntil("Chrome did not open in the shared session") { automation.windows.any { it.root?.packageName?.toString() == "com.android.chrome" } }
        SystemClock.sleep(1_500); check(!isGate()) { "A second Restricted app needed its own session" }
        waitUntil("Session timer missing over Chrome") { pillFrame() != null }
        openDestination("lessoften-test://second/43")
        waitUntil("Unlocked app did not reopen at second destination") { nodes(probe).any { it.text?.toString() == "Destination: lessoften-test://second/43" } }
        check(!isGate())
        report("PASS: unknown app default, wait completion, deep-link destination, one session across two Restricted apps")
        if (mode == "expiry") {
            while (SystemClock.elapsedRealtime() - grantObservedAt < 302_000) {
                if (isGate()) break
                SystemClock.sleep(200)
            }
            check(isGate()) { "Foreground did not gate at real 300-second expiry" }
            val observed = SystemClock.elapsedRealtime()
            check(observed - grantRequestedAt >= 300_000) { "Gate appeared early" }
            check(observed - grantObservedAt <= 302_000) { "Expiry was late or reopening extended the session" }
            check((waitSeconds() ?: 0) in 55..60) { "The next wait is not one minute" }
            waitUntil("Session timer outlived the session") { pillFrame() == null }
            val used = restrictedMillis() - usedBefore
            check(used in 280_000..301_000) { "Recorded $used ms of Restricted time for a session spent almost entirely in Restricted apps" }
            report("PASS: recorded $used ms of Restricted time")
            report("PASS: real foreground expiry ${observed - grantRequestedAt} ms after the start click; next wait ${waitSeconds()}s")
        }
        key(KeyEvent.KEYCODE_HOME)
    }
}
