package com.motionvault.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Locale

class MotionRenderService : Service() {

    companion object {
        const val CHANNEL_SESSION = "motion_vault_session"
        const val CHANNEL_PROGRESS = "motion_vault_progress"
        const val NOTIF_SESSION_ID = 1001
        const val NOTIF_PROGRESS_ID = 1002

        const val ACTION_START_SESSION = "com.motionvault.action.START_SESSION"
        const val ACTION_PROCESS_QUEUE = "com.motionvault.action.PROCESS_QUEUE"
        const val ACTION_CANCEL_ACTIVE = "com.motionvault.action.CANCEL_ACTIVE"
        const val ACTION_EXIT_APP = "com.motionvault.action.EXIT_APP"

        @Volatile
        var onQueueChangedListener: ((String) -> Unit)? = null

        @Volatile
        var onExitRequestedListener: (() -> Unit)? = null

        @Volatile
        var isRunningWorker: Boolean = false
            private set

        fun startSession(context: Context) {
            val intent = Intent(context, MotionRenderService::class.java).apply {
                action = ACTION_START_SESSION
            }
            context.startForegroundService(intent)
        }

        fun triggerQueue(context: Context) {
            val intent = Intent(context, MotionRenderService::class.java).apply {
                action = ACTION_PROCESS_QUEUE
            }
            context.startForegroundService(intent)
        }

        fun cancelActive(context: Context) {
            FFmpegExportEngine.cancelActive()
            val intent = Intent(context, MotionRenderService::class.java).apply {
                action = ACTION_CANCEL_ACTIVE
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var notifManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notifManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForegroundSession()

        when (intent?.action) {
            ACTION_EXIT_APP -> {
                FFmpegExportEngine.cancelActive()
                notifManager.cancel(NOTIF_PROGRESS_ID)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                onExitRequestedListener?.invoke()
                return START_NOT_STICKY
            }
            ACTION_CANCEL_ACTIVE -> {
                FFmpegExportEngine.cancelActive()
            }
            ACTION_PROCESS_QUEUE -> {
                processQueueIfIdle()
            }
        }
        return START_STICKY
    }

    private fun createChannels() {
        val sessionCh = NotificationChannel(
            CHANNEL_SESSION,
            "Active Session",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps Motion Vault active in the background"
            setShowBadge(false)
        }
        val progCh = NotificationChannel(
            CHANNEL_PROGRESS,
            "Render Progress",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Live render progress, FPS, and ETA"
            setShowBadge(false)
        }
        notifManager.createNotificationChannel(sessionCh)
        notifManager.createNotificationChannel(progCh)
    }

    private fun ensureForegroundSession() {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val exitIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MotionRenderService::class.java).apply { action = ACTION_EXIT_APP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_SESSION)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Motion Vault")
            .setContentText("Active session ready")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Exit", exitIntent)
            .build()

        startForeground(
            NOTIF_SESSION_ID,
            notif,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private fun showProgressNotification(title: String, detail: String, pct: Int) {
        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, MotionRenderService::class.java).apply { action = ACTION_CANCEL_ACTIVE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(detail)
            .setProgress(100, pct.coerceIn(0, 100), pct <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Cancel", cancelIntent)
            .build()

        notifManager.notify(NOTIF_PROGRESS_ID, notif)
    }

    private fun processQueueIfIdle() {
        if (isRunningWorker) return
        isRunningWorker = true

        serviceScope.launch {
            try {
                while (true) {
                    val queue = MotionStorage.readQueue(applicationContext)
                    val nextJob = findNextQueuedJob(queue) ?: break
                    val jobId = nextJob.optString("id")
                    val toolLabel = when (nextJob.optString("tool")) {
                        "cutout" -> "Cutout"
                        "stabilizer" -> "Stabilizer"
                        "motionblur" -> "Motion Blur"
                        else -> "Render"
                    }

                    val startedQueue = MotionStorage.updateJob(applicationContext, jobId) { j ->
                        j.put("status", "running")
                        j.put("progress", 0)
                        j.put("phase", "Starting")
                    }
                    notifyUi(startedQueue)
                    showProgressNotification("Motion Vault · $toolLabel", "Starting...", 0)

                    var lastNotifMs = 0L
                    val result = FFmpegExportEngine.executeJob(applicationContext, nextJob) { pct, fps, speed, etaSec, phase ->
                        val now = System.currentTimeMillis()
                        if (now - lastNotifMs >= 450L || pct >= 100) {
                            lastNotifMs = now
                            val detail = String.format(
                                Locale.US,
                                "%d%% · %.1f fps · %.2fx · ETA %ds",
                                pct, fps, speed, etaSec
                            )
                            showProgressNotification("Motion Vault · $toolLabel ($phase)", detail, pct)
                            val updated = MotionStorage.updateJob(applicationContext, jobId) { j ->
                                j.put("progress", pct)
                                j.put("fps", String.format(Locale.US, "%.1f", fps))
                                j.put("speed", String.format(Locale.US, "%.2fx", speed))
                                j.put("etaSec", etaSec)
                                j.put("phase", phase)
                            }
                            notifyUi(updated)
                        }
                    }

                    val finishedQueue = MotionStorage.updateJob(applicationContext, jobId) { j ->
                        j.put("status", when {
                            result.success -> "completed"
                            result.cancelled -> "cancelled"
                            else -> "failed"
                        })
                        j.put("progress", if (result.success) 100 else j.optInt("progress", 0))
                        j.put("outputPath", result.outputPath)
                        j.put("message", result.message)
                        j.put("completedAt", System.currentTimeMillis())
                    }
                    notifyUi(finishedQueue)
                }
            } finally {
                isRunningWorker = false
                notifManager.cancel(NOTIF_PROGRESS_ID)
            }
        }
    }

    private fun findNextQueuedJob(queue: JSONArray): org.json.JSONObject? {
        // Process oldest queued job first (FIFO)
        for (i in queue.length() - 1 downTo 0) {
            val obj = queue.optJSONObject(i) ?: continue
            if (obj.optString("status") == "queued") return obj
        }
        return null
    }

    private fun notifyUi(queue: JSONArray) {
        onQueueChangedListener?.invoke(queue.toString())
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
