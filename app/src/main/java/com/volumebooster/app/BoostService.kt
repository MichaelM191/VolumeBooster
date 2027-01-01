package com.volumebooster.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/** Holds the boost on the phone's main audio mix, so it applies to other apps too. */
class BoostService : Service() {
    private lateinit var am: AudioManager
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private var enhancer: LoudnessEnhancer? = null
    private var shown: String? = null

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = routeChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = routeChanged()
    }
    private val reapply = Runnable { apply(rebuild = true) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        am = getSystemService(AudioManager::class.java)
        prefs = Prefs(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Volume boost", NotificationManager.IMPORTANCE_LOW)
        )
        am.registerAudioDeviceCallback(devices, handler)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_OFF) prefs.enabled = false
        val text = statusText()
        shown = text
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification(text))
        }
        if (!prefs.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        apply(rebuild = false)
        return START_STICKY
    }

    private fun routeChanged() {
        // Drop the old gain at once so a loud speaker level never lands in headphones,
        // then apply the new output's own level after Android finishes switching.
        try { enhancer?.setTargetGain(0) } catch (e: RuntimeException) { Log.w(TAG, "reset failed", e) }
        handler.removeCallbacks(reapply)
        handler.postDelayed(reapply, 600)
    }

    private fun apply(rebuild: Boolean) {
        if (!prefs.enabled) return
        val gain = percentToMillibels(prefs.percent(Output.current(am)))
        if (rebuild) releaseEnhancer()
        try {
            val fx = enhancer ?: LoudnessEnhancer(0).also { enhancer = it }
            fx.setTargetGain(gain)
            fx.setEnabled(true)
            error = if (fx.enabled) null else "Another app is controlling audio effects."
        } catch (e: RuntimeException) {
            Log.e(TAG, "Boost unavailable", e)
            releaseEnhancer()
            error = "This phone is blocking system-wide boost."
        }
        val text = statusText()
        if (text != shown) {
            shown = text
            getSystemService(NotificationManager::class.java).notify(1, notification(text))
        }
        listener?.invoke()
    }

    private fun statusText(): String {
        val o = Output.current(am)
        return error ?: "${o.label}: ${prefs.percent(o)}%"
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val off = PendingIntent.getService(
            this, 1, Intent(this, BoostService::class.java).setAction(ACTION_OFF), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_speaker)
            .setContentTitle("Volume boost is on")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Turn off", off).build())
            .build()
    }

    private fun releaseEnhancer() {
        enhancer?.release()
        enhancer = null
    }

    override fun onDestroy() {
        am.unregisterAudioDeviceCallback(devices)
        handler.removeCallbacksAndMessages(null)
        releaseEnhancer()
        error = null
        listener?.invoke()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "VolumeBooster"
        private const val CHANNEL = "boost"
        private const val ACTION_OFF = "off"

        /** Main thread only: why boost isn't working, and the open screen's refresh hook. */
        var error: String? = null
            private set
        var listener: (() -> Unit)? = null

        fun sync(context: Context) {
            val i = Intent(context, BoostService::class.java)
            if (Prefs(context).enabled) context.startForegroundService(i) else context.stopService(i)
        }
    }
}
