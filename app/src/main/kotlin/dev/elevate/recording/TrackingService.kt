package dev.elevate.recording

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.elevate.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class TrackingService : Service() {
    private val recorder get() = (application as ElevateApp).recorder
    private val job = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wake: PowerManager.WakeLock? = null
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "save") {
            recorder.save()
            stopSelf()
            return START_NOT_STICKY
        }
        val channel = "field_tracks"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"Active surveys",NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val save = PendingIntent.getService(this,1,Intent(this,TrackingService::class.java).setAction("save"),
            PendingIntent.FLAG_IMMUTABLE)
        val note = NotificationCompat.Builder(this,channel).setContentTitle("Recording elevation")
            .setSmallIcon(R.drawable.ic_notif).setOngoing(true).setContentIntent(open)
            .setContentText("Tap to review the live track.").addAction(R.drawable.ic_notif,"Save & stop",save).build()
        val type = when {
            recorder.live.value.settings.gps && recorder.canLocate() -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else -> 0
        }
        try {
            ServiceCompat.startForeground(this,104,note,type)
            if (wake == null) {
                wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Elevate:survey")
                job.launch {
                    while (isActive) {
                        wake?.apply { setReferenceCounted(false); acquire(20*60_000L) }
                        delay(15*60_000L)
                    }
                }
                job.launch {
                    recorder.live.first { !it.tracking || it.paused }
                    stopSelf()
                }
            }
        } catch (e: RuntimeException) {
            recorder.pause()
            recorder.message("Android blocked background recording. Check permissions and resume.")
            stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        job.cancel()
        wake?.takeIf { it.isHeld }?.release()
        if (recorder.live.value.tracking && !recorder.live.value.paused) recorder.pause()
        super.onDestroy()
    }
}
