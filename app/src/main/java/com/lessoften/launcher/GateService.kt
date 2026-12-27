package com.lessoften.launcher

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.*
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.os.*
import android.provider.Settings
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/** All transitions, commits, display writes and overlay callbacks are serialized on the main looper. */
class GateService : AccessibilityService() {
    companion object {
        var current: GateService? = null; private set
        private val iconLoader = java.util.concurrent.Executors.newSingleThreadExecutor()
    }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var gate: GateView? = null
    private var pill: SessionPill? = null
    private var attempt: Attempt? = null
    private var observed: String? = null
    private var interrupted = true
    private var windowsUnavailable = false
    private var unavailableSince: Long? = null
    private var deviceAvailable = false
    private var displayUncertain = true
    private lateinit var displayContinuity: DisplayContinuity
    /** From Home: [entry] to open afterwards, or neither for a session alone. External: only [pkg], already underneath. */
    private data class Attempt(val pkg: String?, val entry: AppEntry?, val onStarted: () -> Unit = {})
    private data class Window(val type: Int, val pkg: String?, val layer: Int, val focused: Boolean, val active: Boolean)
    private val deadline = Runnable { reconcile() }
    private val colorDeadline = Runnable { reconcile() }
    private val countdown = object : Runnable {
        override fun run() {
            val view = gate ?: return
            view.showWait(state.sessions.status().waitRemaining)
            handler.postDelayed(this, 200)
        }
    }
    private val poll = object : Runnable {
        override fun run() { reconcile(); handler.postDelayed(this, 500) }
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                cancel(); hidePill(); observed = null; displayContinuity.reset(); handler.removeCallbacks(colorDeadline); restore()
            }
            else handler.post { reconcile() }
        }
    }
    private val colorObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { handler.post { reconcile() } }
    }
    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WindowManager::class.java)
        displayContinuity = DisplayContinuity(initiallyRestricted = state.display.active())
        current = this
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }, RECEIVER_NOT_EXPORTED)
        DisplayJournal.transform.keys.forEach { contentResolver.registerContentObserver(Settings.Secure.getUriFor(it), false, colorObserver) }
        handler.post(poll)
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { reconcile() }
    private fun snapshot(): List<Window> = windows.map { window ->
        // Read only the root's package metadata. Never traverse nodes or request screen text.
        val root = window.root
        val pkg = root?.packageName?.toString()
        @Suppress("DEPRECATION") root?.recycle()
        Window(window.type, pkg, window.layer, window.isFocused, window.isActive)
    }
    private fun isRestricted(pkg: String): Boolean = pkg != packageName &&
        state.policy.bucket(pkg) == Bucket.Restricted &&
        (state.policy.configured(pkg) != null || state.catalog.isLaunchable(pkg))

    private fun readForeground(): String? {
        val keyguard = getSystemService(KeyguardManager::class.java)
        deviceAvailable = getSystemService(PowerManager::class.java).isInteractive && !keyguard.isKeyguardLocked
        if (!deviceAvailable) {
            windowsUnavailable = false
            interrupted = true; return null
        }
        val all = snapshot()
        val application = all.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedWith(compareByDescending<Window> { it.focused || it.active }.thenByDescending { it.layer })
            .firstOrNull()
        // IME and our accessibility overlay do not replace the underlying application.
        val systemInterruption = all.any {
            (it.focused || it.active) && it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
                it.type != AccessibilityWindowInfo.TYPE_APPLICATION
        }
        val pkg = application?.pkg
        windowsUnavailable = pkg == null && !systemInterruption
        val infrastructure = pkg != null && pkg != packageName && state.policy.configured(pkg) == null && !state.catalog.isLaunchable(pkg)
        // An inactive Home/background window exposed between two activities is not a confirmed exit.
        // Restricted windows still take precedence in reconcile, including under our gate or the IME.
        displayUncertain = pkg == null || infrastructure || (!application.focused && !application.active)
        interrupted = systemInterruption || infrastructure || pkg == null
        return pkg
    }
    private fun reconcile() {
        if (current !== this) return
        var restrictedDisplay = false
        try {
            observed = readForeground()
            if (windowsUnavailable) {
                if (unavailableSince == null) unavailableSince = SystemClock.elapsedRealtime()
                if (SystemClock.elapsedRealtime() - requireNotNull(unavailableSince) >= 2000)
                    state.failure = "Foreground windows are unavailable. Enforcement is not healthy; reconnect accessibility in setup."
            } else {
                unavailableSince = null
                if (state.failure?.startsWith("Foreground windows") == true) state.failure = null
            }
            handler.removeCallbacks(deadline)
            val pkg = observed
            val restricted = pkg != null && isRestricted(pkg)
            val displayContext = when {
                !deviceAvailable -> DisplayContext.Inactive
                restricted -> DisplayContext.Restricted
                displayUncertain -> DisplayContext.Uncertain
                else -> DisplayContext.Permitted
            }
            val now = SystemClock.elapsedRealtime()
            handler.removeCallbacks(colorDeadline)
            val grayscale = displayContinuity.useGrayscale(displayContext, now)
            restrictedDisplay = grayscale
            displayContinuity.recheckDelay(now)?.let { handler.postDelayed(colorDeadline, it) }
            if (grayscale) {
                if (state.securePermission()) {
                    state.display.apply()
                    if (state.display.problem == null && (state.failure?.startsWith("Secure-settings") == true ||
                            state.failure?.startsWith("Enforcement") == true)) state.failure = null
                }
                else state.failure = "Secure-settings permission was revoked. Grayscale is inactive; use setup to recover."
            } else restore()
            if (interrupted) { cancel(); return }
            val active = attempt
            if (active != null) {
                if (pkg != foregroundFor(active)) cancel()
                else return
            }
            if (restricted) {
                val remaining = state.sessions.remaining()
                if (remaining == 0L) show(Attempt(pkg, null))
                else handler.postDelayed(deadline, remaining)
            }
        } catch (e: Exception) {
            state.failure = "Enforcement needs attention: ${e.message}"
            cancel()
            performGlobalAction(GLOBAL_ACTION_HOME)
            // Keep Phone, Home, Settings and safety UI reachable on platform failure.
        } finally {
            // Metadata gaps between activities keep the pill for as long as they keep grayscale.
            updatePill(restrictedDisplay && !(interrupted && observed != null))
            observeCoverage()
        }
    }
    private fun foregroundFor(target: Attempt) = if (target.entry != null || target.pkg == null) packageName else target.pkg
    /** Opens the countdown without a target app. [onStarted] runs once the session is saved. */
    fun requestSession(onStarted: () -> Unit) {
        try {
            if (state.capabilityProblem() != null) { openSetup(); return }
            if (state.sessions.remaining() > 0) onStarted() else { cancel(); show(Attempt(null, null, onStarted)) }
        } catch (e: Exception) { state.failure = e.message; openSetup() }
    }
    fun requestLaunch(entry: AppEntry) {
        try {
            if (state.capabilityProblem() != null) { openSetup(); return }
            if (entry.bucket != Bucket.Restricted || state.sessions.remaining() > 0) state.catalog.launch(entry)
            else { cancel(); show(Attempt(entry.packageName, entry)) }
        } catch (e: Exception) { state.failure = e.message; openSetup() }
    }
    fun onHomeRequested() {
        cancel(); hidePill(); displayContinuity.reset(); handler.removeCallbacks(colorDeadline); restore()
    }
    fun reconcileNow() { reconcile() }
    private fun show(target: Attempt) {
        if (attempt != null) return
        val quote = state.quotes.next() // Persist selection even if attachment fails or is canceled.
        val label = if (target.pkg == null) "Restricted session" else target.entry?.label ?: state.catalog.entries.firstOrNull { it.packageName == target.pkg }?.label ?: target.pkg
        val sessionCount = runCatching { if (state.sessions.countReliableToday()) state.sessions.openedToday() else null }.getOrNull()
        val view = GateView(this, label, quote, sessionCount, state.policy.rules.sessionMillis, { complete() }, { goHome() })
        val iconEntry = target.entry ?: state.catalog.entries.firstOrNull { it.packageName == target.pkg }
        if (iconEntry != null) iconLoader.execute {
            val icon = state.catalog.icon(iconEntry, true)
            handler.post { if (gate === view) view.setAppIcon(icon) }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.OPAQUE
        ).apply {
            title = "Less Often countdown"
            setFitInsetsTypes(0) // Cover app pixels behind transparent bars; system bars stay above us.
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            gravity = Gravity.TOP or Gravity.START
        }
        attempt = target; gate = view
        observeCoverage()
        try {
            wm.addView(view, params)
            view.findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goHome() }
            view.requestFocus()
            state.sessions.openCountdown()
            countdown.run()
        } catch (e: Exception) { cancel(); throw e }
    }
    private fun complete() {
        val target = attempt ?: return
        val view = gate ?: return
        try {
            val pkg = readForeground()
            if (interrupted || pkg != foregroundFor(target)) { cancel(); return }
            state.sessions.start() // Durable commit precedes overlay removal and target launch.
            cancel()
            if (target.entry != null) state.catalog.launch(target.entry)
            target.onStarted()
            // For external entry, only remove the overlay: preserve the existing task and exact destination.
            handler.post { reconcile() }
        } catch (e: Exception) { view.showError("Access remains locked: ${e.message}"); state.failure = e.message }
    }
    private fun goHome() { cancel(); performGlobalAction(GLOBAL_ACTION_HOME) }
    private fun cancel() {
        val old = gate
        gate = null; attempt = null
        handler.removeCallbacks(countdown)
        if (old != null) {
            // A failed save loses this visit's progress; it can never shorten the wait.
            runCatching { state.sessions.pauseCountdown() }
            runCatching { wm.removeViewImmediate(old) }
        }
        observeCoverage()
    }
    private fun updatePill(allowed: Boolean) {
        // The timer is informational: a failure here must not affect gating or display recovery.
        runCatching {
            val remaining = if (allowed && gate == null) state.sessions.remaining() else 0
            if (remaining == 0L) { hidePill(); return }
            pill?.let { it.showTime(remaining); return }
            val view = SessionPill(this).apply { showTime(remaining) }
            wm.addView(view, WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT
            ).apply {
                title = "Less Often session timer"
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setFitInsetsTypes(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
                isFitInsetsIgnoringVisibility = true // Stay clear of the camera when an app hides the status bar.
            })
            pill = view
        }
    }
    private fun hidePill() {
        val old = pill ?: return
        pill = null
        runCatching { wm.removeViewImmediate(old) }
    }
    private fun observeCoverage() {
        // Statistics must never influence gate or display decisions.
        runCatching { state.gateCoverage.observe(current === this && deviceAvailable && !interrupted && gate == null) }
    }
    private fun restore() {
        if (state.display.active()) {
            val previousFailure = state.failure
            state.repairDisplay()
            if (state.failure == null) state.failure = previousFailure
        }
    }
    private fun openSetup() { startActivity(Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    // This callback interrupts accessibility feedback, not service binding or the foreground app.
    override fun onInterrupt() { reconcile() }
    override fun onUnbind(intent: Intent?): Boolean { shutdown(); return super.onUnbind(intent) }
    override fun onDestroy() { shutdown(); super.onDestroy() }
    private fun shutdown() {
        if (current !== this) return
        current = null; handler.removeCallbacksAndMessages(null); cancel(); hidePill(); restore()
        runCatching { unregisterReceiver(screenReceiver) }
        contentResolver.unregisterContentObserver(colorObserver)
    }
}
