package com.lessoften.probe

import android.app.*
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.os.Bundle
import android.widget.*

/** Disposable, synthetic content for on-phone entry/destination/notification acceptance tests. */
class ProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        render()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); render() }
    private fun render() {
        val destination = intent.dataString ?: "generic-home"
        if (intent.getBooleanExtra("postChromeTrayTest", false)) ProbeNotifications.postChromeTrayTest(this)
        if (intent.getBooleanExtra("cancelChromeTrayTest", false)) getSystemService(NotificationManager::class.java).cancel(52)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(32, 100, 32, 32)
            addView(TextView(this@ProbeActivity).apply { text = "Destination: $destination"; textSize = 24f })
            addView(Button(this@ProbeActivity).apply {
                text = "Post native test notification"
                setOnClickListener { ProbeNotifications.post(this@ProbeActivity) }
            })
            val counter = Button(this@ProbeActivity).apply { text = "Underlying touches: 0" }
            var touches = 0
            val count = android.view.View.OnClickListener { touches++; counter.text = "Underlying touches: $touches" }
            counter.setOnClickListener(count)
            setOnClickListener(count) // Includes the area beneath the session timer.
            addView(counter)
        })
    }
}

object ProbeNotifications {
    fun postChromeTrayTest(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("probe", "Less Often acceptance test", NotificationManager.IMPORTANCE_DEFAULT))
        val target = Intent(Intent.ACTION_MAIN).setClassName("com.android.chrome", "com.google.android.apps.chrome.Main")
        val pending = PendingIntent.getActivity(context, 52, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(52, Notification.Builder(context, "probe").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Less Often tray test").setContentText("Open the test target").setContentIntent(pending).setAutoCancel(false).build())
    }
    fun post(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("probe", "Less Often acceptance test", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(context, ProbeActivity::class.java).setAction(Intent.ACTION_VIEW)
            .setData(android.net.Uri.parse("lessoften-test://notification/42"))
        val pending = PendingIntent.getActivity(context, 42, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val reply = PendingIntent.getBroadcast(context, 43, Intent(context, ReplyReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        manager.notify(42, Notification.Builder(context, "probe")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Less Often synthetic notification")
            .setContentText("Destination 42; no personal data").setContentIntent(pending)
            .addAction(Notification.Action.Builder(null, "Reply test", reply)
                .addRemoteInput(RemoteInput.Builder("reply").setLabel("Synthetic test reply").build()).build())
            .setAutoCancel(false).build())
    }
}

class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (RemoteInput.getResultsFromIntent(intent)?.getCharSequence("reply") == null) return
        context.getSystemService(NotificationManager::class.java).notify(42, Notification.Builder(context, "probe")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Less Often synthetic notification")
            .setContentText("Inline reply received without opening the app").build())
    }
}

/** Explicit ADB-only test target for a high-importance synthetic wake notification. */
class WakeTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (intent.action == "com.lessoften.probe.CANCEL_WAKE_TEST") { manager.cancel(53); return }
        manager.createNotificationChannel(NotificationChannel("wake-test", "Less Often wake test", NotificationManager.IMPORTANCE_HIGH))
        manager.notify(53, Notification.Builder(context, "wake-test")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Less Often wake test")
            .setContentText("Synthetic device test").setCategory(Notification.CATEGORY_MESSAGE)
            .setPriority(Notification.PRIORITY_HIGH).setVisibility(Notification.VISIBILITY_PUBLIC).build())
    }
}

/** Real separate activity windows for detecting grayscale restoration during navigation. */
class ProbePageActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val page = intent.getIntExtra("page", 1)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(32, 160, 32, 32)
            addView(TextView(this@ProbePageActivity).apply { text = "Activity page: $page"; textSize = 24f })
            addView(Button(this@ProbePageActivity).apply {
                text = "Next activity"
                setOnClickListener { startActivity(Intent(this@ProbePageActivity, ProbePageActivity::class.java).putExtra("page", page + 1)) }
            })
            for (color in listOf(android.graphics.Color.RED, android.graphics.Color.GREEN, android.graphics.Color.BLUE)) {
                addView(android.view.View(this@ProbePageActivity).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(-1, 120))
            }
        })
    }
}
