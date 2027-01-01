package com.volumebooster.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private class Card(val root: LinearLayout, val title: TextView, val value: TextView, val bar: SeekBar)

    private lateinit var am: AudioManager
    private lateinit var prefs: Prefs
    private lateinit var power: Switch
    private lateinit var status: TextView
    private lateinit var volume: SeekBar
    private val cards = mutableMapOf<Output, Card>()
    private val handler = Handler(Looper.getMainLooper())
    private var refreshing = false

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = refreshSoon()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = refreshSoon()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        am = getSystemService(AudioManager::class.java)
        prefs = Prefs(this)
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContentView(buildUi())
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onStart() {
        super.onStart()
        am.registerAudioDeviceCallback(devices, handler)
        BoostService.listener = { refresh() }
        if (prefs.enabled) BoostService.sync(this)
        refresh()
    }

    override fun onStop() {
        am.unregisterAudioDeviceCallback(devices)
        BoostService.listener = null
        handler.removeCallbacksAndMessages(null)
        super.onStop()
    }

    // The hardware volume keys change the level while this screen is open.
    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        refreshSoon()
        return super.onKeyUp(keyCode, event)
    }

    private fun refreshSoon() {
        handler.postDelayed({ refresh() }, 300)
    }

    private fun refresh() {
        refreshing = true
        val current = Output.current(am)
        power.isChecked = prefs.enabled
        volume.max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volume.progress = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        for ((o, c) in cards) {
            val active = o == current
            val p = prefs.percent(o)
            c.title.text = if (active) "${o.label}  •  In use" else o.label
            c.title.setTextColor(if (active) ACCENT else TEXT)
            c.value.text = "$p%"
            c.bar.progress = (p - MIN_PERCENT) / STEP
            c.root.background = panel(active)
        }
        val error = BoostService.error
        status.text = when {
            !prefs.enabled -> "Boost is off"
            error != null -> error
            else -> "Boosting ${current.label.lowercase()} to ${prefs.percent(current)}%"
        }
        status.setTextColor(if (prefs.enabled && error != null) WARN else MUTED)
        refreshing = false
    }

    private fun setBoost(o: Output, percent: Int) {
        prefs.setPercent(o, percent)
        if (prefs.enabled) BoostService.sync(this)
        refresh()
    }

    private fun buildUi(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }

        power = Switch(this).apply {
            text = "Volume Booster"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT)
            minHeight = dp(56)
            setOnCheckedChangeListener { _, on ->
                if (!refreshing) {
                    prefs.enabled = on
                    BoostService.sync(this@MainActivity)
                    refresh()
                }
            }
        }
        col.addView(power)
        status = label("", 15f, MUTED)
        col.addView(status)

        val volCard = panelLayout()
        volCard.addView(label("Phone media volume", 16f, TEXT))
        volume = bar("Phone media volume") {
            try {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0)
            } catch (e: SecurityException) {
                refresh() // Do Not Disturb can block volume changes
            }
        }
        volCard.addView(volume)
        col.addView(volCard)

        for (o in Output.entries) col.addView(boostCard(o))

        col.addView(label(
            "Turn the phone volume up first, then boost. Above 300% expect distortion. High boost can damage " +
                "small speakers or your hearing. Go up slowly, especially with headphones.",
            13f, MUTED
        ).apply { setPadding(0, dp(18), 0, 0) })

        return ScrollView(this).apply {
            isFillViewport = true
            addView(col)
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                    WindowInsets.CONSUMED
                } else v.onApplyWindowInsets(insets)
            }
        }
    }

    private fun boostCard(o: Output): View {
        val root = panelLayout()
        val title = label(o.label, 16f, TEXT)
        val value = label("100%", 22f, TEXT).apply { typeface = Typeface.DEFAULT_BOLD }
        root.addView(LinearLayout(this).apply {
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(value)
        })
        val seek = bar("${o.label} boost") { setBoost(o, MIN_PERCENT + it * STEP) }
        seek.max = (MAX_PERCENT - MIN_PERCENT) / STEP
        root.addView(seek)
        root.addView(LinearLayout(this).apply {
            for (p in listOf(100, 200, 500, 1000)) {
                addView(Button(this@MainActivity, null, android.R.attr.borderlessButtonStyle).apply {
                    text = "$p%"
                    setTextColor(ACCENT)
                    minWidth = 0
                    minimumWidth = 0
                    contentDescription = "Boost ${o.label} to $p%"
                    setOnClickListener { setBoost(o, p) }
                }, LinearLayout.LayoutParams(0, dp(48), 1f))
            }
        })
        cards[o] = Card(root, title, value, seek)
        return root
    }

    private fun bar(name: String, onUser: (Int) -> Unit) = SeekBar(this).apply {
        contentDescription = name
        progressTintList = ColorStateList.valueOf(ACCENT)
        thumbTintList = ColorStateList.valueOf(ACCENT)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser && !refreshing) onUser(value)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }

    private fun label(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
    }

    private fun panelLayout() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = panel(false)
        setPadding(dp(16), dp(14), dp(16), dp(8))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
    }

    private fun panel(active: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        setColor(PANEL)
        if (active) setStroke(dp(2), ACCENT)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val STEP = 10
        val ACCENT = Color.parseColor("#FFB454")
        val TEXT = Color.parseColor("#F2F4F8")
        val MUTED = Color.parseColor("#A3ABBA")
        val PANEL = Color.parseColor("#1D222D")
        val WARN = Color.parseColor("#FF8A80")
    }
}
