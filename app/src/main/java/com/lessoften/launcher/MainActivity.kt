package com.lessoften.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat as JavaDateFormat
import java.util.Date

private val background = Color(0xFF171917)
private val surface = Color(0xFF232A22)
private val primary = Color(0xFFE6E8DF)
private val secondary = Color(0xFFA7AFA1)
private val accent = Color(0xFFA6B79A)
private enum class Screen { Home, Secondary, Restricted, Usage, Manage }

class MainActivity : ComponentActivity() {
    companion object { /** Set by setup in this process; external callers cannot choose a screen. */ internal var manageRequested = false }
    private var screen by mutableStateOf(Screen.Home)
    private var revision by mutableIntStateOf(0)
    private var setupShown = false
    private var screenVisible by mutableStateOf(false)
    private val catalogChanged: () -> Unit = { revision++ }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        state.catalog.listen(catalogChanged)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = background, surface = surface, primary = accent, onPrimary = background, onBackground = primary, onSurface = primary)) {
                BackHandler(screen != Screen.Home) { screen = if (screen == Screen.Manage) Screen.Secondary else Screen.Home }
                revision
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(screenVisible) { if (screenVisible) while (true) { now = System.currentTimeMillis(); delay(1_000) } }
                when (screen) {
                    Screen.Home -> Home(now)
                    Screen.Secondary -> Drawer(Bucket.Secondary, now)
                    Screen.Restricted -> Drawer(Bucket.Restricted, now)
                    Screen.Usage -> Usage(now)
                    Screen.Manage -> Manage(now)
                }
            }
        }
    }
    private fun usedTime(millis: Long) = when {
        millis in 1..59_999 -> "<1m"
        millis < 3_600_000 -> "${millis / 60_000}m"
        else -> "${millis / 3_600_000}h ${millis / 60_000 % 60}m"
    }
    private fun dayLabel(date: java.time.LocalDate): String = date.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
    private val tabular = TextStyle(fontFeatureSettings = "tnum")
    private val card = RoundedCornerShape(14.dp)
    @Composable private fun Home(now: Long) {
        Column(Modifier.fillMaxSize().background(background).windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 20.dp)) {
            Text("Less Often", color = accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(JavaDateFormat.getDateInstance(JavaDateFormat.FULL).format(Date(now)), color = secondary, fontSize = 12.sp)
            Spacer(Modifier.height(18.dp))
            Text(DateFormat.getTimeFormat(this@MainActivity).format(Date(now)), color = primary, fontSize = 56.sp, lineHeight = 62.sp, style = tabular)
            Spacer(Modifier.height(14.dp))
            val today = java.time.LocalDate.now()
            val sessions = remember(now) { state.usage.sessions(today) }; val used = remember(now) { state.usage.millis(today) }
            Row(Modifier.fillMaxWidth().clickable { screen = Screen.Usage }.padding(vertical = 8.dp)
                .semantics(mergeDescendants = true) { onClick("See the last seven days", null) }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                listOf("Sessions today" to sessions.toString(), "Restricted time" to usedTime(used)).forEach { (label, value) ->
                    Column(Modifier.weight(1f)) { Text(value, color = primary, fontSize = 22.sp, style = tabular); Text(label, color = secondary, fontSize = 12.sp) }
                }
            }
            Spacer(Modifier.height(12.dp))
            state.policy.entries.filter { it.bucket == Bucket.Primary }.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { config ->
                        val entry = state.catalog.entries.filter { it.packageName == config.packageName }.minByOrNull { it.component.flattenToString() }
                        Tile(config.name, entry != null, Modifier.weight(1f)) { entry?.let(::launch) }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Tile("Secondary", true, Modifier.fillMaxWidth()) { screen = Screen.Secondary }
            Spacer(Modifier.height(12.dp))
            SessionCard(now)
        }
    }
    @Composable private fun Tile(name: String, available: Boolean, modifier: Modifier, open: () -> Unit) {
        Column(modifier.heightIn(min = 90.dp).background(surface, card).clickable(enabled = available, onClick = open)
            .semantics { if (!available) { disabled(); contentDescription = "$name, unavailable" } }
            .padding(16.dp), verticalArrangement = Arrangement.Center) {
            Symbol(name, if (available) accent else secondary)
            Spacer(Modifier.height(7.dp))
            Text(name, color = if (available) primary else secondary, fontSize = 17.sp)
        }
    }
    private fun minutes(millis: Long) = "${millis / 60_000} min"
    @Composable private fun SessionCard(now: Long) {
        val status = remember(now) { state.sessions.status() }
        val session = minutes(state.policy.rules.sessionMillis)
        val (value, detail) = when {
            status.sessionRemaining > 0 -> clockText(status.sessionRemaining) to "left. Tap for Restricted apps"
            status.waitStarted && status.waitRemaining == 0L -> "Ready" to "Tap to start your $session session"
            // Under a second of progress is not worth calling a paused wait.
            status.waitRemaining <= state.policy.rules.waitMillis - 1_000 -> clockText(status.waitRemaining) to "to wait. Tap to resume"
            else -> "Start" to "${minutes(status.waitRemaining)} wait, then $session"
        }
        Column(Modifier.fillMaxWidth().background(surface, card)
            .clickable { if (status.sessionRemaining > 0) screen = Screen.Restricted else startSession() }
            .semantics(mergeDescendants = true) {}.padding(16.dp)) {
            Text("Restricted session", color = secondary, fontSize = 12.sp)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(value, color = if (status.sessionRemaining > 0) accent else primary, fontSize = 22.sp, style = tabular)
                Text(detail, Modifier.padding(start = 10.dp), color = secondary, fontSize = 13.sp)
            }
        }
    }
    @Composable private fun Symbol(name: String, color: Color) {
        val icon = when (name) {
            "Phone" -> R.drawable.symbol_phone
            "Messages" -> R.drawable.symbol_messages
            "Camera" -> R.drawable.symbol_camera
            "Maps" -> R.drawable.symbol_maps
            "Clock" -> R.drawable.symbol_clock
            "Secondary" -> R.drawable.symbol_apps
            else -> R.drawable.symbol_settings
        }
        Image(androidx.compose.ui.res.painterResource(icon), contentDescription = null,
            modifier = Modifier.size(25.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(color))
    }
    @Composable private fun Back(label: String, target: Screen) =
        Text("←  $label", Modifier.clickable { screen = target }.padding(vertical = 18.dp), color = secondary)
    @Composable private fun Drawer(which: Bucket, now: Long) {
        val apps = state.catalog.list(which)
        LazyColumn(Modifier.fillMaxSize().background(background).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 28.dp)) {
            item {
                Back("Home", Screen.Home)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(which.name, fontSize = 26.sp, color = primary)
                    if (which == Bucket.Secondary) Text("Manage apps", Modifier.clickable { screen = Screen.Manage }.padding(vertical = 14.dp), color = accent, fontSize = 15.sp)
                }
                if (which == Bucket.Restricted) {
                    val remaining = remember(now) { state.sessions.remaining() }
                    Text(if (remaining > 0) "All open · ${clockText(remaining)} left" else "Session over", color = secondary, fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
            }
            val groups = apps.groupBy { it.label.trim().firstOrNull()?.let { c -> if (c.isLetter()) c.uppercaseChar().toString() else "#" } ?: "#" }
            groups.forEach { (heading, entries) ->
                item(key = "section:$heading") { Text(heading, color = accent, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)) }
                items(entries, key = { it.component.flattenToString() }) { app ->
                    Row(Modifier.fillMaxWidth().clickable { launch(app) }.heightIn(min = 60.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(app, which == Bucket.Restricted)
                        Text(app.label, color = primary, fontSize = 17.sp, modifier = Modifier.padding(start = 16.dp))
                    }
                }
            }
        }
    }
    @Composable private fun Manage(now: Long) {
        val apps = state.catalog.manageable()
        LazyColumn(Modifier.fillMaxSize().background(background).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 28.dp)) {
            item {
                Back("Secondary", Screen.Secondary)
                Text("Manage apps", fontSize = 26.sp, color = primary)
                Text("Switch an app on to restrict it right away. Switching one off takes a ${minutes(state.policy.rules.waitMillis)} wait.",
                    color = secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
            }
            items(apps, key = { it.packageName }) { app ->
                val restricted = app.bucket == Bucket.Restricted
                val wait = remember(now, app.packageName, restricted) { if (restricted) state.sessions.status(app.packageName) else null }
                Row(Modifier.fillMaxWidth().toggleable(restricted, role = Role.Switch) { setRestricted(app, it) }.heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(app, restricted)
                    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                        Text(app.label, color = primary, fontSize = 17.sp)
                        Text(if (!restricted) "Secondary" else if (wait?.waitStarted == true) "Restricted · ${clockText(wait.waitRemaining)} left to wait" else "Restricted", color = secondary, fontSize = 12.sp)
                    }
                    Switch(restricted, null)
                }
            }
        }
    }
    private fun setRestricted(app: AppEntry, restrict: Boolean) {
        if (restrict) try { state.policy.restrict(app.packageName); state.catalog.refresh() }
            catch (e: Exception) { state.failure = e.message; openSetup() }
        else GateService.current?.requestUnrestrict(app) ?: openSetup()
    }
    @Composable private fun AppIcon(app: AppEntry, gray: Boolean) {
        val bitmap by produceState<Bitmap?>(null, app.component, gray, revision) { value = withContext(Dispatchers.IO) { state.catalog.icon(app, gray) } }
        val icon = bitmap
        if (icon != null) Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(36.dp))
        else Box(Modifier.size(36.dp).background(surface, RoundedCornerShape(8.dp)))
    }
    @Composable private fun Usage(now: Long) {
        val today = java.time.LocalDate.now()
        val days = remember(now / 5_000) { (0L..6L).map { today.minusDays(it) }.map { Triple(it, state.usage.sessions(it), state.usage.millis(it)) } }
        Column(Modifier.fillMaxSize().background(background).windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp)) {
            Back("Home", Screen.Home)
            Text("Last seven days", fontSize = 26.sp, color = primary)
            Text("Sessions, and time with a Restricted app on screen", color = secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
            days.forEach { (date, sessions, used) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp).semantics(mergeDescendants = true) {}) {
                    Text(if (date == today) "Today" else dayLabel(date), Modifier.weight(1f), color = primary)
                    Text("$sessions ${if (sessions == 1) "session" else "sessions"}", Modifier.weight(0.7f), color = secondary)
                    Text(usedTime(used), color = secondary, style = LocalTextStyle.current.merge(tabular))
                }
            }
            Text("Setup", Modifier.clickable { openSetup() }.padding(vertical = 18.dp), color = accent, fontSize = 15.sp)
        }
    }
    private fun openSetup() = startActivity(Intent(this, SetupActivity::class.java))
    private fun startSession() {
        GateService.current?.requestSession { screen = Screen.Restricted } ?: openSetup()
    }
    private fun launch(entry: AppEntry) {
        if (entry.bucket == Bucket.Restricted) {
            val service = GateService.current
            if (service == null) startActivity(Intent(this, SetupActivity::class.java)) else service.requestLaunch(entry)
        } else try { state.catalog.launch(entry) } catch (e: Exception) { state.failure = e.message; startActivity(Intent(this, SetupActivity::class.java)) }
    }
    override fun onResume() {
        super.onResume(); screenVisible = true
        if (manageRequested) { manageRequested = false; screen = Screen.Manage }
         state.catalog.refresh()
        if (GateService.current == null) state.repairDisplay()
        if (!setupShown) android.os.Handler(mainLooper).postDelayed({
            if (screenVisible && !isFinishing && !setupShown && state.capabilityProblem() != null) {
                setupShown = true; startActivity(Intent(this, SetupActivity::class.java))
            }
        }, 1_500)
    }
    override fun onPause() { screenVisible = false; super.onPause() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); screen = Screen.Home; GateService.current?.onHomeRequested() }
    override fun onDestroy() { state.catalog.unlisten(catalogChanged); super.onDestroy() }
}
