package com.camtest

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.hardware.camera2.CaptureResult
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.AlphaAnimation
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class QRes(val label: String, val long: Int, val short: Int) {
    UHD("4K", 3840, 2160),
    QHD("2K", 2560, 1440),
    FHD("FHD", 1920, 1080)
}

private data class Lens(
    val id: String,
    val focal: Float,
    val area: Long,
    val maxOut: Int,
    val zMin: Float,
    val zMax: Float
)

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val accent = Color.rgb(244, 180, 62)
    private val red = Color.rgb(230, 69, 58)

    private lateinit var root: FrameLayout
    private lateinit var preview: TextureView
    private lateinit var focusRing: View
    private lateinit var topBar: FrameLayout
    private lateinit var flashBtn: ImageView
    private lateinit var qualWrap: LinearLayout
    private lateinit var resTv: TextView
    private lateinit var fpsTv: TextView
    private lateinit var footerBlack: View
    private lateinit var footerRow: FrameLayout
    private lateinit var thumb: ImageView
    private lateinit var shutter: ShutterView
    private lateinit var switchBtn: ImageView
    private lateinit var pill: ZoomPillView
    private lateinit var timerTv: TextView
    private lateinit var eisBtn: TextView
    private lateinit var pauseBtn: TextView
    private lateinit var codecBtn: TextView
    private lateinit var timerBtn: TextView

    private var qres: QRes = QRes.QHD
    private var fps = 60
    private var flashOn = false
    private var stabilize = false
    private var eisInit = false
    private var eisEchoLogged = false
    private var eisOffCount = 0
    private var eisDropped = false
    private var recRetry = false
    private var oisOn = false
    private var focusFx = -1f
    private var focusFy = -1f
    private var afTrigger = false
    private lateinit var evSeek: SeekBar
    private var evComp = 0
    private var evZeroIndex = 0
    private val evHide = Runnable { if (::evSeek.isInitialized) evSeek.visibility = View.GONE }
    private val evApply = Runnable { applyRepeating() }
    private var evLo = -12
    private var evHi = 12
    private var facingBack = true

    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var recordSurface: Surface? = null
    private var recorder: MediaRecorder? = null
    private var mediaUri: Uri? = null
    private var recording = false
    private var starting = false
    private var recordStart = 0L
    private var paused = false
    private var pauseStart = 0L
    private var pausedTotal = 0L
    private var hevc = false
    private var timerSecs = 0
    private var countLeft = 0
    private var counting = false
    private var aeLocked = false
    private var maxAf = 0
    private var maxAe = 0
    private var antiBandingAuto = false
    private var faceDetectOk = false
    private var focusSetAt = 0L
    private var lastFaceMs = 0L
    private var recovery = 0
    private var opening = false

    private var zoomMin = 1f
    private var zoomMax = 8f
    private var zoom = 1f
    private var zoomLevel = 1f

    private var bufW = 720
    private var bufH = 1280
    private var sensorOrientation = 90

    private var mainLens: Lens? = null
    private var ultraLens: Lens? = null
    private val verifiedUltra = mutableSetOf<String>()
    private var lensesVerified = false
    private var mainLens0: Lens? = null
    private var currentLens: Lens? = null
    private lateinit var logFile: File

    private fun log(m: String) {
        try { logFile.appendText(m + "\n") } catch (_: Exception) {}
    }

    private val dp: Float get() = resources.displayMetrics.density
    private fun d(v: Float) = (v * dp).toInt()

    private fun isPortrait() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dir = getExternalFilesDir(null) ?: filesDir
        dir.mkdirs()
        logFile = File(dir, "result.txt")
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            try { File(dir, "crash.txt").writeText(e.stackTraceToString()) } catch (_: Exception) {}
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        buildUi()
        hideSystemBars()
        scanLenses()
        verifyUltraWide()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 42)
        }
    }

    private fun hideSystemBars() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false)
                window.decorView.windowInsetsController?.let {
                    it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)
            }
        } catch (_: Exception) {}
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onRequestPermissionsResult(rq: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(rq, perms, res)
        if (rq == 42 && res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) verifyUltraWide()
    }

    override fun onResume() {
        super.onResume()
        if (preview.isAvailable && camera == null) openCamera()
        loadThumb()
    }

    override fun onPause() {
        teardown()
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        relayout()
        if (!recording) {
            setupPreviewBuffer()
            rebuildSession()
        }
    }

    override fun onDestroy() {
        try { toneGen?.release() } catch (_: Exception) {}
        teardown()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- UI

    private fun iv(icon: Int, sizeDp: Float): ImageView = ImageView(this).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setColorFilter(Color.WHITE)
    }

    private fun circleBg(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun buildUi() {
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        setContentView(root)

        preview = TextureView(this)
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                setupPreviewBuffer()
                previewSurface = Surface(st)
                openCamera()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = updateTransform()
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                teardown()
                previewSurface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }


        focusRing = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(d(2f), accent)
                setColor(Color.TRANSPARENT)
            }
            visibility = View.GONE
        }
        root.addView(focusRing, FrameLayout.LayoutParams(d(72f), d(72f)))

        var downX = 0f; var downY = 0f; var downAt = 0L; var single = true
        var startSpan = 0f; var startLevel = 1f
        fun spanOf(ev: android.view.MotionEvent): Float =
            Math.hypot((ev.getX(0) - ev.getX(1)).toDouble(), (ev.getY(0) - ev.getY(1)).toDouble()).toFloat()
        preview.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y
                    downAt = android.os.SystemClock.uptimeMillis(); single = true
                    true
                }
                android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                    if (ev.pointerCount == 2) {
                        single = false
                        startSpan = spanOf(ev); startLevel = currentDisplayLevel()
                    }
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (ev.pointerCount == 2 && startSpan > 0f) {
                        applyPinchLevel(startLevel * spanOf(ev) / startSpan)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val quick = android.os.SystemClock.uptimeMillis() - downAt < 300
                    val still = Math.hypot((ev.x - downX).toDouble(), (ev.y - downY).toDouble()) < d(24f)
                    if (single && quick && still) {
                        if (aeLocked) { aeLocked = false; log("AE/AF unlock by tap"); applyRepeating() }
                        else tapFocus(ev.x, ev.y)
                    }
                    single = false; startSpan = 0f
                    true
                }
                else -> true
            }
        }
        preview.setOnLongClickListener {
            aeLocked = !aeLocked
            log("AE/AF lock -> $aeLocked")
            toast(if (aeLocked) "AE/AF locked" else "AE/AF unlocked")
            applyRepeating()
            true
        }

        val topScrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#99000000"), Color.TRANSPARENT))
        }
        root.addView(topScrim, FrameLayout.LayoutParams(-1, d(150f)))

        topBar = FrameLayout(this)
        root.addView(topBar, FrameLayout.LayoutParams(-1, d(124f)))

        flashBtn = iv(R.drawable.ic_honor_flash_off, 26f)
        flashBtn.setOnClickListener {
            flashOn = !flashOn
            sfx(ToneGenerator.TONE_PROP_ACK, 60)
            flashBtn.setColorFilter(if (flashOn) accent else Color.WHITE)
            applyRepeating()
        }
        topBar.addView(flashBtn, FrameLayout.LayoutParams(d(26f), d(26f)))

        qualWrap = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        resTv = qualText().apply { setOnClickListener { cycleRes() } }
        fpsTv = qualText().apply { setOnClickListener { cycleFps() } }
        val dot = View(this).apply { setBackgroundColor(Color.WHITE) }
        qualWrap.addView(resTv, LinearLayout.LayoutParams(d(40f), d(40f)))
        qualWrap.addView(dot, LinearLayout.LayoutParams(d(3f), d(3f)).apply { marginStart = d(1f); marginEnd = d(1f) })
        qualWrap.addView(fpsTv, LinearLayout.LayoutParams(d(40f), d(40f)))
        topBar.addView(qualWrap, FrameLayout.LayoutParams(d(86f), d(40f)))


        timerTv = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            visibility = View.GONE
        }
        topBar.addView(timerTv, FrameLayout.LayoutParams(-2, -2))

        eisBtn = TextView(this).apply {
            text = "EIS"
            textSize = 11f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(accent)
            background = GradientDrawable().apply {
                cornerRadius = d(11f).toFloat()
                setColor(Color.parseColor("#55000000"))
            }
            setPadding(d(8f), d(3f), d(8f), d(3f))
            setOnClickListener {
                stabilize = !stabilize
                sfx(ToneGenerator.TONE_PROP_ACK, 60)
                eisBtn.setTextColor(if (stabilize) accent else Color.WHITE)
                log("stabilize toggle -> $stabilize")
                applyRepeating()
            }
        }
        root.addView(eisBtn, FrameLayout.LayoutParams(-2, -2))

        codecBtn = TextView(this).apply {
            text = "H.264"
            textSize = 11f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = d(11f).toFloat()
                setColor(Color.parseColor("#55000000"))
            }
            setPadding(d(8f), d(3f), d(8f), d(3f))
            setOnClickListener {
                hevc = !hevc
                sfx(ToneGenerator.TONE_PROP_ACK, 60)
                codecBtn.text = if (hevc) "HEVC" else "H.264"
                codecBtn.setTextColor(if (hevc) accent else Color.WHITE)
                log("encoder -> ${if (hevc) "HEVC" else "H264"}")
                if (recording) toast("Codec applies to next recording")
            }
        }
        root.addView(codecBtn, FrameLayout.LayoutParams(-2, -2))

        timerBtn = TextView(this).apply {
            text = "TIMER"
            textSize = 11f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = d(11f).toFloat()
                setColor(Color.parseColor("#55000000"))
            }
            setPadding(d(8f), d(3f), d(8f), d(3f))
            setOnClickListener {
                timerSecs = when (timerSecs) { 0 -> 3; 3 -> 10; else -> 0 }
                sfx(ToneGenerator.TONE_PROP_ACK, 60)
                timerBtn.text = if (timerSecs == 0) "TIMER" else "${timerSecs}s"
                timerBtn.setTextColor(if (timerSecs == 0) Color.WHITE else accent)
                log("timer -> ${timerSecs}s")
            }
        }
        root.addView(timerBtn, FrameLayout.LayoutParams(-2, -2))

        pauseBtn = TextView(this).apply {
            text = "\u275A\u275A"
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = circleBg(Color.parseColor("#55000000"))
            visibility = View.GONE
            setOnClickListener { togglePause() }
        }
        root.addView(pauseBtn, FrameLayout.LayoutParams(d(30f), d(30f)))

        footerBlack = View(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(footerBlack, FrameLayout.LayoutParams(-1, d(260f)))

        footerRow = FrameLayout(this)
        root.addView(footerRow, FrameLayout.LayoutParams(-1, d(110f)))

        thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageResource(R.drawable.ic_gallery_glyph)
            setPadding(d(13f), d(13f), d(13f), d(13f))
            background = circleBg(Color.parseColor("#26FFFFFF"))
            clipToOutline = true
        }
        thumb.setOnClickListener { openGallery() }
        footerRow.addView(thumb, FrameLayout.LayoutParams(d(48f), d(48f)))

        shutter = ShutterView(this)
        shutter.setOnClickListener { if (recording) stopRecording() else startRecording() }
        shutter.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
        footerRow.addView(shutter, FrameLayout.LayoutParams(d(76f), d(76f)))

        switchBtn = iv(R.drawable.ic_honor_switch, 24f)
        switchBtn.background = circleBg(Color.parseColor("#26FFFFFF"))
        switchBtn.setPadding(d(12f), d(12f), d(12f), d(12f))
        switchBtn.setOnClickListener { switchCamera() }
        footerRow.addView(switchBtn, FrameLayout.LayoutParams(d(48f), d(48f)))


        evSeek = SeekBar(this).apply {
            max = 48
            visibility = View.GONE
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    if (fromUser) {
                        evComp = prog - evZeroIndex
                        handler.removeCallbacks(evHide)
                        handler.postDelayed(evHide, 3000)
                        handler.removeCallbacks(evApply)
                        handler.post(evApply)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { handler.removeCallbacks(evHide) }
                override fun onStopTrackingTouch(sb: SeekBar?) { handler.postDelayed(evHide, 3000) }
            })
        }
        root.addView(evSeek, FrameLayout.LayoutParams(d(220f), d(40f)))

        pill = ZoomPillView(this)
        root.addView(pill, FrameLayout.LayoutParams(d(120f), d(26f)))

        updateQualityText()
        relayout()
    }

    private fun qualText() = TextView(this).apply {
        setTextColor(Color.WHITE)
        textSize = 14f
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        gravity = Gravity.CENTER
        isSingleLine = true
    }

    private fun relayout() {
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val portrait = h >= w
        val footerH = if (portrait) d(160f) else d(110f)
        val footerTop = h - footerH
        val topBarH = if (portrait) d(124f) else d(56f)

        (topBar.layoutParams as FrameLayout.LayoutParams).height = topBarH

        (preview.layoutParams as FrameLayout.LayoutParams).apply {
            // Cover-fit at BUFFER aspect: view aspect == buffer aspect means the
            // identity transform cannot stretch; overflow is cropped by the
            // screen edges (top/sides) and the black footer (bottom).
            val areaW = w
            val areaH = footerTop
            val ba = bufW.toFloat() / bufH
            var pvW = areaW
            var pvH = (areaW / ba).toInt()
            if (pvH < areaH) { pvH = areaH; pvW = (areaH * ba).toInt() }
            width = pvW
            height = pvH
            leftMargin = (areaW - pvW) / 2
            topMargin = (areaH - pvH) / 2
        }

        (footerBlack.layoutParams as FrameLayout.LayoutParams).apply {
            width = w; height = footerH; topMargin = footerTop
        }
        (footerRow.layoutParams as FrameLayout.LayoutParams).apply {
            width = w; height = d(110f); topMargin = footerTop + (footerH - d(110f)) / 2
        }
        (footerRow.getChildAt(0).layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = d(60f); topMargin = d(31f)
        }
        (shutter.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = w / 2 - d(38f); topMargin = d(17f)
        }
        (footerRow.getChildAt(2).layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = w - d(60f) - d(48f); topMargin = d(31f)
        }

        (flashBtn.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = d(28f); topMargin = topBarH - d(48f) + d(11f)
        }
        (qualWrap.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = w - d(17f) - d(48f) - d(86f); topMargin = topBarH - d(48f) + d(4f)
        }
        (timerTv.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = w / 2 - d(28f); topMargin = topBarH - d(38f)
        }
        (pauseBtn.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = d(24f); topMargin = topBarH - d(38f) - d(3f)
        }
        (eisBtn.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = d(19f); topMargin = topBarH - d(48f) + d(52f)
        }
        (codecBtn.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = d(19f); topMargin = topBarH - d(48f) + d(80f)
        }
        (timerBtn.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = d(19f); topMargin = topBarH - d(48f) + d(108f)
        }

        (pill.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = w / 2 - d(60f); topMargin = footerTop - d(46f)
        }
        (evSeek.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = w / 2 - d(110f); topMargin = footerTop - d(94f)
        }

        root.post { updateTransform() }
    }

    // ---------------------------------------------------------------- preview

    private fun setupPreviewBuffer() {
        val chars = currentChars ?: return
        val sizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(SurfaceTexture::class.java) ?: return
        val vw = preview.width; val vh = preview.height
        val targetAspect = if (vw > 0 && vh > 0) vw.toDouble() / vh else {
            val dm = resources.displayMetrics
            if (isPortrait()) dm.widthPixels.toDouble() / (dm.heightPixels * 0.71)
            else dm.widthPixels.toDouble() / dm.heightPixels
        }
        var best: Size? = null
        var bestDiff = Double.MAX_VALUE
        var bestArea = -1L
        for (s in sizes) {
            if (s.width > 1920 || s.height > 1920) continue
            val diff = abs(s.width.toDouble() / s.height - targetAspect)
            val area = s.width.toLong() * s.height
            if (diff < bestDiff - 0.03 || (abs(diff - bestDiff) <= 0.03 && area > bestArea)) {
                bestDiff = diff; bestArea = area; best = s
            }
        }
        log("previewBuf pick ${best?.width}x${best?.height} viewAspect=$targetAspect diff=$bestDiff")
        val chosen = best ?: return
        bufW = chosen.width; bufH = chosen.height
        try { preview.surfaceTexture?.setDefaultBufferSize(bufW, bufH) } catch (_: Exception) {}
        relayout()
    }

    private fun updateTransform() {
        preview.setTransform(Matrix())
        preview.scaleX = if (facingBack) 1f else -1f
    }

    // ---------------------------------------------------------------- lenses

    private var currentChars: CameraCharacteristics? = null

    private fun scanLenses() {
        try {
            val cm = getSystemService(CameraManager::class.java)
            val candidates = (cm.cameraIdList.toList() + listOf("2", "3", "4", "5")).distinct()
            val all = candidates.mapNotNull { id ->
                val c = try { cm.getCameraCharacteristics(id) } catch (e: Exception) { return@mapNotNull null }
                val px = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val maxOut = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.getOutputSizes(android.media.MediaRecorder::class.java)?.maxOfOrNull { maxOf(it.width, it.height) } ?: 0
                var zMin = 1f
                var zMax = 8f
                if (Build.VERSION.SDK_INT >= 30) {
                    c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { zMin = it.lower; zMax = it.upper }
                } else {
                    zMax = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 8f
                }
                log("cand $id z$zMin-$zMax maxOut$maxOut")
                Lens(id, 0f, px?.let { it.width.toLong() * it.height } ?: 0L, maxOut, zMin, zMax)
            }
            mainLens0 = all.firstOrNull { it.id == "0" } ?: all.firstOrNull()
            // Physical ultra-wide: streams real frames but is NOT in cameraIdList on Honor.
            // Logical multi-cams (4/5) report zoom<1x yet deliver no frames -> excluded by probe.
            ultraLens = all.filter { it.id in verifiedUltra && it.id != mainLens0?.id && it.id != "1" && it.maxOut >= 1920 }
                .maxByOrNull { it.maxOut }
            mainLens = mainLens0
            if (currentLens?.id != ultraLens?.id) currentLens = mainLens0
            log("MAIN=${mainLens?.id} ULTRA=${ultraLens?.id} verified=$verifiedUltra")
            pill.setLevels(levels())
            setPillActive()
        } catch (e: Exception) {
            log("scanLenses fail ${e.message}")
        }
    }

    private fun levels(): List<Float> {
        val out = mutableListOf<Float>()
        if (facingBack && ultraLens != null) out.add(0.7f)
        out.add(1f)
        val main = mainLens0 ?: currentLens
        if ((main?.zMax ?: 8f) >= 2f) out.add(2f)
        return out
    }

    private fun openCamera() {
        if (!lensesVerified) return
        if (opening) return
        opening = true
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        recovery = 0
        val lens = currentLens ?: mainLens ?: run { toast("No camera"); return }
        val chars = try {
            getSystemService(CameraManager::class.java).getCameraCharacteristics(lens.id)
        } catch (e: Exception) {
            toast("Camera unavailable"); return
        }
        currentChars = chars
        val eisAvail = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
        if (!eisInit) { stabilize = eisAvail; eisInit = true }
        else if (!eisAvail) stabilize = false
        eisEchoLogged = false
        oisOn = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
        log("stabilize=$stabilize ois=$oisOn")
        maxAf = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
        maxAe = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
        antiBandingAuto = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)
            ?.contains(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO) == true
        faceDetectOk = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
            ?.contains(CaptureResult.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true
        log("ae caps: maxAf=$maxAf maxAe=$maxAe antiband=$antiBandingAuto face=$faceDetectOk")
        chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.let { evLo = it.lower; evHi = it.upper }
        eisBtn.setTextColor(if (stabilize) accent else Color.WHITE)
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        if (Build.VERSION.SDK_INT >= 30) {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let {
                zoomMin = it.lower; zoomMax = it.upper
            }
        } else {
            zoomMax = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 8f
        }
        setupPreviewBuffer()
        try {
            @Suppress("MissingPermission")
            getSystemService(CameraManager::class.java).openCamera(lens.id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    opening = false
                    camera = device
                    if (recording) createRecordSession() else createPreviewSession()
                }
                override fun onDisconnected(device: CameraDevice) {
                    opening = false
                    device.close(); camera = null
                    fallbackLens(lens.id)
                }
                override fun onError(device: CameraDevice, error: Int) {
                    opening = false
                    log("camera error $error on ${lens.id}")
                    device.close(); camera = null
                    fallbackLens(lens.id)
                }
            }, handler)
        } catch (e: Exception) {
            opening = false
            log("openCamera fail ${e.message}")
        }
        handler.postDelayed({ opening = false }, 4000)
    }

    private fun fallbackLens(failedId: String) {
        if (failedId == "0") { toast("Camera failed"); return }
        log("fallback 0 from $failedId")
        verifiedUltra.remove(failedId)
        if (ultraLens?.id == failedId) ultraLens = null
        mainLens = mainLens0
        currentLens = mainLens0
        zoom = 1f; zoomLevel = 1f
        pill.setLevels(levels())
        setPillActive()
        openCamera()
    }

    /**
     * A camera id can be "readable" and even "openable" yet deliver no frames
     * (Honor's logical multi-cam does exactly that to third-party apps).
     * So we only ever use a lens after it has proven it streams real frames.
     */
    private fun probeLens(id: String, done: (Boolean) -> Unit) {
        var finished = false
        var reader: android.media.ImageReader? = null
        fun finish(ok: Boolean, dev: CameraDevice?) {
            if (finished) return
            finished = true
            try { dev?.close() } catch (_: Exception) {}
            try { reader?.close() } catch (_: Exception) {}
            log("probeFrames $id -> $ok")
            if (ok) verifiedUltra.add(id)
            getSharedPreferences("cam", 0).edit().putBoolean("ok_$id", ok).apply()
            handler.post { done(ok) }
        }
        try {
            @Suppress("MissingPermission")
            getSystemService(CameraManager::class.java).openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    try {
                        val r = android.media.ImageReader.newInstance(640, 480, android.graphics.ImageFormat.YUV_420_888, 2)
                        reader = r
                        var frames = 0
                        r.setOnImageAvailableListener({ rd ->
                            val img = try { rd.acquireLatestImage() } catch (e: Exception) { null }
                            if (img != null) {
                                img.close()
                                frames++
                                if (frames >= 3) finish(true, device)
                            }
                        }, handler)
                        device.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(sess: CameraCaptureSession) {
                                try {
                                    val b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    b.addTarget(r.surface)
                                    sess.setRepeatingRequest(b.build(), capCallback, handler)
                                } catch (e: Exception) { finish(false, device) }
                            }
                            override fun onConfigureFailed(sess: CameraCaptureSession) { finish(false, device) }
                        }, handler)
                        handler.postDelayed({ finish(false, device) }, 1500)
                    } catch (e: Exception) { finish(false, device) }
                }
                override fun onDisconnected(device: CameraDevice) { finish(false, device) }
                override fun onError(device: CameraDevice, error: Int) { finish(false, device) }
            }, handler)
        } catch (e: Exception) {
            log("probeFrames $id openfail ${e.javaClass.simpleName}")
            finish(false, null)
        }
    }

    /** Runs once per id, then rebuilds the lens choice. */
    private fun verifyUltraWide() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("cam", 0)
        val toTest = listOf("2", "3", "4", "5").filter { id ->
            if (prefs.contains("ok_$id")) {
                if (prefs.getBoolean("ok_$id", false)) verifiedUltra.add(id)
                false
            } else true
        }
        fun step(rest: List<String>) {
            if (rest.isEmpty()) {
                lensesVerified = true
                scanLenses()
                closeCameraOnly()
                openCamera()
                return
            }
            probeLens(rest.first()) { step(rest.drop(1)) }
        }
        step(toTest)
    }

    private fun closeCameraOnly() {
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { camera?.close() } catch (_: Exception) {}
        camera = null
    }

    private fun rebuildSession() {
        if (camera != null && previewSurface != null) createPreviewSession()
    }

    /**
     * Rebuilds a (preview + recorder) session on the current lens WITHOUT
     * touching the running MediaRecorder. Used after a mid-recording lens swap:
     * frames pause for the gap, then flow again into the same file.
     */
    private fun createRecordSession() {
        val device = camera ?: return
        val psurf = previewSurface ?: return
        val rsurf = recordSurface ?: return
        try { session?.close() } catch (_: Exception) {}
        session = null
        try {
        device.createCaptureSession(listOf(psurf, rsurf), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(sess: CameraCaptureSession) {
                session = sess
                try {
                    sess.setRepeatingRequest(buildRequest(device, CameraDevice.TEMPLATE_RECORD).build(), capCallback, handler)
                    log("record session ok ${currentLens?.id} (recorder kept running)")
                } catch (e: Exception) {
                    log("record session repeating fail ${e.message}")
                }
            }
            override fun onConfigureFailed(sess: CameraCaptureSession) {
                log("record session CONFIG FAILED ${currentLens?.id}")
                toast("Lens not supported for recording here")
                stopRecording()
            }
        }, handler)
        } catch (e: Exception) {
            log("record session create fail ${e.javaClass.simpleName} ${e.message}")
        }
    }

    private fun createPreviewSession() {
        val device = camera ?: return
        val psurf = previewSurface ?: return
        try { session?.close() } catch (_: Exception) {}
        session = null
        try {
        device.createCaptureSession(listOf(psurf), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(sess: CameraCaptureSession) {
                session = sess
                try {
                    sess.setRepeatingRequest(buildRequest(device, CameraDevice.TEMPLATE_PREVIEW).build(), capCallback, handler)
                    log("preview ok ${currentLens?.id} buf ${bufW}x$bufH ${qres.label}@$fps")
                } catch (e: Exception) {
                    log("repeating fail ${e.message}")
                }
            }
            override fun onConfigureFailed(sess: CameraCaptureSession) {
                log("preview configure FAILED ${currentLens?.id} ${qres.label}@$fps")
                downgrade()
            }
        }, handler)
        } catch (e: Exception) {
            log("preview session create fail ${e.javaClass.simpleName} ${e.message}")
        }
    }

    private fun downgrade() {
        if (recovery >= 2) { toast("Camera mode unsupported"); return }
        recovery++
        if (fps == 60) { fps = 30; toast("60 fps unsupported here — using 30") }
        else if (qres != QRes.FHD) { qres = QRes.FHD; toast("Resolution unsupported here — using FHD") }
        updateQualityText()
        createPreviewSession()
    }

    private fun buildRequest(device: CameraDevice, template: Int): CaptureRequest.Builder {
        val b = device.createCaptureRequest(template)
        previewSurface?.let { b.addTarget(it) }
        recordSurface?.let { b.addTarget(it) }  // key on the surface, not the flag: at rec-start the flag is still false
        b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
        b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(fps, fps))
        if (evComp != 0) {
            try { b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evComp.coerceIn(evLo, evHi)) } catch (_: Exception) {}
        }
        try {
            if (antiBandingAuto) b.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO)
            b.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            if (faceDetectOk) b.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CaptureResult.STATISTICS_FACE_DETECT_MODE_SIMPLE)
        } catch (_: Exception) {}
        if (aeLocked) {
            try {
                b.set(CaptureRequest.CONTROL_AE_LOCK, true)
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            } catch (_: Exception) {}
        }
        // tap-to-focus: AF region only (this HAL reports maxRegions AF=1, AE=0)
        if (focusFx >= 0f) {
            try {
                currentChars?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { rect ->
                    val w = rect.width() / 6
                    val h = rect.height() / 6
                    val cx = (focusFx * rect.width()).toInt().coerceIn(w / 2, rect.width() - w / 2)
                    val cy = (focusFy * rect.height()).toInt().coerceIn(h / 2, rect.height() - h / 2)
                    val mr = MeteringRectangle(
                        android.graphics.Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), 1000)
                    if (maxAf > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(mr))
                    if (maxAe > 0) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(mr))
                    b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    if (afTrigger) {
                        b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                        afTrigger = false
                    } else {
                        b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                    }
                }
            } catch (_: Exception) {}
        }
        try {
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (stabilize) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            if (oisOn) {
                b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
            }
        } catch (_: Exception) {}
        if (flashOn) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        } else {
            currentChars?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { rect ->
                val factor = 1f / zoom
                val cw = rect.width() * factor
                val ch = rect.height() * factor
                val cx = rect.centerX(); val cy = rect.centerY()
                b.set(CaptureRequest.SCALER_CROP_REGION,
                    android.graphics.Rect((cx - cw / 2).toInt(), (cy - ch / 2).toInt(), (cx + cw / 2).toInt(), (cy + ch / 2).toInt()))
            }
        }
        return b
    }

    private fun currentDisplayLevel(): Float =
        if (facingBack && ultraLens != null && currentLens?.id == ultraLens?.id) 0.7f * zoom else zoom

    private fun applyPinchLevel(level: Float) {
        if (!facingBack) {
            val lens = currentLens ?: return
            zoom = level.coerceIn(maxOf(lens.zMin, 0.5f), lens.zMax)
            zoomLevel = zoom
            applyRepeating(); setPillActive()
            return
        }
        val ultra = ultraLens
        val main = mainLens0
        val minL = if (ultra != null) 0.7f else 1f
        val maxL = main?.zMax ?: 8f
        val l = level.coerceIn(minL, maxL)
        zoomLevel = l
        if (l < 0.95f && ultra != null) {
            zoom = (l / 0.7f).coerceIn(1f, 1.45f)
            if (currentLens?.id != ultra.id) { currentLens = ultra; closeCameraOnly(); openCamera() }
            else applyRepeating()
        } else if (main != null) {
            zoom = l.coerceIn(1f, main.zMax)
            if (currentLens?.id != main.id) { currentLens = main; closeCameraOnly(); openCamera() }
            else applyRepeating()
        }
        setPillActive()
    }

    private fun showEvSlider() {
        try {
            val chars = currentChars ?: return
            val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: return
            val stepR = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP) ?: return
            if (stepR.denominator == 0) return
            val step = stepR.numerator.toFloat() / stepR.denominator
            if (step == 0f) return
            val totalSteps = ((range.upper - range.lower).toFloat() / step).toInt()
            if (totalSteps <= 0) return
            evZeroIndex = ((-range.lower).toFloat() / step).toInt()
            evSeek.max = totalSteps
            evSeek.progress = (evComp + evZeroIndex).coerceIn(0, totalSteps)
            evSeek.visibility = View.VISIBLE
            handler.removeCallbacks(evHide)
            handler.postDelayed(evHide, 3500)
            log("ev slider range=${range.lower}..${range.upper} step=$step zero=$evZeroIndex comp=$evComp")
        } catch (_: Exception) {}
    }

    private fun tapFocus(x: Float, y: Float) {
        try {
            val m = Matrix()
            preview.getTransform(m)
            val inv = Matrix()
            if (m.invert(inv)) {
                val pts = floatArrayOf(x, y)
                inv.mapPoints(pts)
                focusFx = (pts[0] / preview.width).coerceIn(0f, 1f)
                focusFy = (pts[1] / preview.height).coerceIn(0f, 1f)
            } else {
                focusFx = (x / preview.width).coerceIn(0f, 1f)
                focusFy = (y / preview.height).coerceIn(0f, 1f)
            }
        } catch (_: Exception) {
            focusFx = (x / preview.width).coerceIn(0f, 1f)
            focusFy = (y / preview.height).coerceIn(0f, 1f)
        }
        if (!facingBack) focusFx = 1f - focusFx
        afTrigger = true
        afBeepPending = true
        focusSetAt = System.currentTimeMillis()
        log("tapFocus fx=$focusFx fy=$focusFy")
        // ring feedback at the tapped point (root coords)
        val half = d(36f)
        (focusRing.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = preview.left + x.toInt() - half
            topMargin = preview.top + y.toInt() - half
        }
        focusRing.visibility = View.VISIBLE
        focusRing.alpha = 1f
        val fade = AlphaAnimation(1f, 0f).apply {
            startOffset = 900
            duration = 500
            setAnimationListener(object : android.view.animation.Animation.AnimationListener {
                override fun onAnimationEnd(a: android.view.animation.Animation) { focusRing.visibility = View.GONE }
                override fun onAnimationRepeat(a: android.view.animation.Animation) {}
                override fun onAnimationStart(a: android.view.animation.Animation) {}
            })
        }
        focusRing.startAnimation(fade)
        applyRepeating()
        showEvSlider()
    }

    private var toneGen: ToneGenerator? = null
    private var afBeepPending = false

    private fun sfx(tone: Int, ms: Int) {
        try {
            if (toneGen == null) toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 55)
            toneGen?.startTone(tone, ms)
        } catch (_: Exception) {}
    }

    private val capCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(sess: CameraCaptureSession, req: CaptureRequest, res: android.hardware.camera2.TotalCaptureResult) {
            try {
                val echo = res.get(CaptureResult.CONTROL_VIDEO_STABILIZATION_MODE)
                if (echo != null) {
                    if (!eisEchoLogged) {
                        eisEchoLogged = true
                        log("EIS echo=$echo req=${if (stabilize) 1 else 0} fps=$fps")
                    }
                    if (echo != 0) eisOffCount = 0
                    // HAL silently ignores EIS at 60fps on this device (echo stays OFF):
                    // drop to 30fps so stabilization actually engages. Never mid-recording
                    // (the recorder timestamp base is fixed at prepare time).
                    if (stabilize && echo == 0 && fps == 60 && !eisDropped && !recording) {
                        if (++eisOffCount >= 10) {
                            eisDropped = true
                            fps = 30
                            updateQualityText()
                            toast("EIS needs 30fps here — switched")
                            log("EIS auto-drop 60->30 (HAL ignored EIS at 60)")
                            applyRepeating()
                        }
                    }
                }
            } catch (_: Exception) {}
            if (afBeepPending) {
                val st = res.get(CaptureResult.CONTROL_AF_STATE)
                if (st == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED || st == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED) {
                    afBeepPending = false
                    sfx(ToneGenerator.TONE_PROP_BEEP, 80)
                }
            }
            if (faceDetectOk && !aeLocked) {
                val now = System.currentTimeMillis()
                val manualFresh = focusSetAt > 0 && now - focusSetAt < 4000
                if (!manualFresh && now - lastFaceMs >= 500) {
                    lastFaceMs = now
                    try {
                        val faces = res.get(CaptureResult.STATISTICS_FACES)
                        val rect = currentChars?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                        if (!faces.isNullOrEmpty() && rect != null) {
                            val f = faces.maxByOrNull { val bb = it.bounds; (bb.right - bb.left).toLong() * (bb.bottom - bb.top) }
                            if (f != null) {
                                val fx = ((f.bounds.left + f.bounds.right) / 2f - rect.left) / rect.width()
                                val fy = ((f.bounds.top + f.bounds.bottom) / 2f - rect.top) / rect.height()
                                if (abs(fx - focusFx) > 0.03f || abs(fy - focusFy) > 0.03f) {
                                    focusFx = fx.coerceIn(0f, 1f); focusFy = fy.coerceIn(0f, 1f)
                                    log("face AF -> $focusFx,$focusFy")
                                    applyRepeating()
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private fun applyRepeating() {
        val device = camera ?: return
        val sess = session ?: return
        try {
            sess.setRepeatingRequest(buildRequest(device, if (recording) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW).build(), capCallback, handler)
        } catch (e: Exception) {
            log("applyRepeating fail ${e.message}")
        }
    }

    // ---------------------------------------------------------------- zoom

    private fun setZoomLevel(level: Float) {
        // stock Honor behavior: zoom / lens changes are allowed mid-recording
        if (!facingBack) {
            val lens = currentLens ?: return
            zoom = level.coerceIn(maxOf(lens.zMin, 0.5f), lens.zMax)
            zoomLevel = level
            applyRepeating()
            setPillActive()
            return
        }
        zoomLevel = level
        if (level < 0.95f && ultraLens != null) {
            // 0.7x = the physical ultra-wide lens itself at its own 1x
            zoom = 1f
            if (currentLens?.id != ultraLens!!.id) {
                currentLens = ultraLens
                closeCameraOnly()
                openCamera()
            } else applyRepeating()
        } else {
            val main = mainLens0 ?: mainLens ?: return
            zoom = level.coerceIn(maxOf(main.zMin, 0.5f), main.zMax)
            if (currentLens?.id != main.id) {
                currentLens = main
                closeCameraOnly()
                openCamera()
            } else applyRepeating()
        }
        setPillActive()
    }

    private fun setPillActive() {
        pill.setActive(zoomLevel)
    }

    private fun switchCamera() {
        // Flip needs a new orientation hint, which a running recorder cannot take;
        // zoom lens swaps (same facing) remain allowed mid-recording.
        if (recording) { toast("Stop recording to flip camera"); return }
        sfx(ToneGenerator.TONE_PROP_ACK, 60)
        facingBack = !facingBack
        if (facingBack) {
            currentLens = mainLens0 ?: mainLens
        } else {
            val cm = getSystemService(CameraManager::class.java)
            val front = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            }
            if (front == null) { facingBack = true; toast("No front camera"); return }
            currentLens = Lens(front, 0f, 0L, 0, 1f, 8f)
        }
        zoom = 1f; zoomLevel = 1f
        closeCameraOnly()
        openCamera()
        pill.setLevels(levels())
        setPillActive()
    }

    // ---------------------------------------------------------------- quality

    private fun cycleRes() {
        if (recording) { toast("Stop recording to change resolution"); return }
        recovery = 0
        val order = listOf(QRes.UHD, QRes.QHD, QRes.FHD)
        var i = order.indexOf(qres)
        repeat(3) {
            i = (i + 1) % order.size
            val candidate = order[i]
            if (candidate == QRes.UHD && fps == 60) return@repeat
            if (candidate.long > (currentLens?.maxOut ?: 3840) && (currentLens?.maxOut ?: 0) > 0) {
                toast("${candidate.label} not supported by this lens")
                return@repeat
            }
            qres = candidate
            updateQualityText()
            rebuildSession()
            return
        }
    }

    private fun cycleFps() {
        if (recording) { toast("Stop recording to change frame rate"); return }
        recovery = 0
        eisDropped = false; eisOffCount = 0; recRetry = false
        fps = if (fps == 60) 30 else 60
        if (fps == 60 && qres == QRes.UHD) {
            qres = QRes.QHD
            toast("4K 60 unavailable — 2K 60 selected")
        }
        updateQualityText()
        rebuildSession()
    }

    private fun updateQualityText() {
        resTv.text = qres.label
        fpsTv.text = fps.toString()
    }

    // ---------------------------------------------------------------- recording

    private fun hevcSupported(w: Int, h: Int): Boolean {
        return try {
            val fmt = android.media.MediaFormat.createVideoFormat(android.media.MediaFormat.MIMETYPE_VIDEO_HEVC, w, h)
            fmt.setInteger(android.media.MediaFormat.KEY_BIT_RATE, 10_000_000)
            fmt.setInteger(android.media.MediaFormat.KEY_FRAME_RATE, fps)
            android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).findEncoderForFormat(fmt) != null
        } catch (_: Exception) { false }
    }

    private fun startRecording() {
        if (counting) {
            counting = false
            handler.removeCallbacks(countdownTick)
            timerTv.visibility = View.GONE
            log("countdown cancelled")
            return
        }
        if (timerSecs > 0) {
            counting = true
            countLeft = timerSecs
            timerTv.visibility = View.VISIBLE
            timerTv.text = countLeft.toString()
            handler.postDelayed(countdownTick, 1000)
            log("countdown start ${timerSecs}s")
            return
        }
        startNow()
    }

    private fun startNow() {
        if (starting || recording) return
        starting = true
        val device = camera ?: run { starting = false; return }
        val psurf = previewSurface ?: run { starting = false; return }
        // Always encode landscape; rotation is carried by the orientation hint.
        // Portrait-encoded frames PLUS a 90-degree hint display sideways in players.
        var w = qres.long
        var h = qres.short
        // snap to a size this lens actually supports for recording
        try {
            val sizes = currentChars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(MediaRecorder::class.java)
            if (!sizes.isNullOrEmpty()) {
                val target = sizes.filter { maxOf(it.width, it.height) <= maxOf(w, h) }
                    .maxByOrNull { it.width.toLong() * it.height }
                if (target != null && target.width != w) { w = target.width; h = target.height }
                log("recSize ${w}x$h")
            }
        } catch (_: Exception) {}
        val baseBitrate = when (qres) { QRes.UHD -> 40_000_000; QRes.QHD -> 20_000_000; QRes.FHD -> 16_000_000 }
        val useHevc = hevc && hevcSupported(w, h)
        if (hevc && !useHevc) { log("HEVC unsupported at ${w}x$h@$fps - H264 fallback"); toast("HEVC unavailable here - H.264") }
        val bitrate = if (useHevc) (baseBitrate * 0.6).toInt() else baseBitrate
        try {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "VID_$ts.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/Camera")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: run {
                starting = false; toast("MediaStore insert failed"); return
            }
            mediaUri = uri
            val pfd = contentResolver.openFileDescriptor(uri, "w") ?: run { starting = false; toast("Open file failed"); return }
            val rec = MediaRecorder()
            recorder = rec
            var hasAudio = true
            try {
                rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            } catch (e: Exception) {
                log("audio unavailable ${e.message}")
                hasAudio = false
                try { rec.reset() } catch (_: Exception) {}
            }
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setOutputFile(pfd.fileDescriptor)
            rec.setVideoEncoder(if (useHevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            if (hasAudio) {
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                rec.setAudioEncodingBitRate(128000)
                rec.setAudioSamplingRate(44100)
            }
            rec.setVideoSize(w, h)
            rec.setVideoFrameRate(fps)
            rec.setVideoEncodingBitRate(bitrate)
            rec.setOrientationHint(orientationHint())
            rec.prepare()
            recordSurface = rec.surface
            try { pfd.close() } catch (_: Exception) {}

            try { session?.close() } catch (_: Exception) {}
            session = null

            device.createCaptureSession(listOf(psurf, recordSurface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(sess: CameraCaptureSession) {
                    session = sess
                    try {
                        sess.setRepeatingRequest(buildRequest(device, CameraDevice.TEMPLATE_RECORD).build(), capCallback, handler)
                        rec.start()
                        recording = true
                        starting = false
                        recRetry = false
                        recordStart = System.currentTimeMillis()
                        shutter.recording = true
                        shutter.invalidate()
                        timerTv.visibility = View.VISIBLE
                        paused = false; pausedTotal = 0L
                        pauseBtn.text = "\u275A\u275A"
                        pauseBtn.visibility = View.VISIBLE
                        handler.post(timerTick)
                        log("REC ${w}x$h@$fps ${qres.label} lens=${currentLens?.id}")
                        sfx(ToneGenerator.TONE_PROP_BEEP, 150)
                    } catch (e: Exception) {
                        log("rec start fail ${e.message}")
                        sfx(ToneGenerator.TONE_PROP_NACK, 200)
                        toast("Record failed")
                        starting = false
                        abandonPending()
                        cleanupRecorder()
                        createPreviewSession()
                    }
                }
                override fun onConfigureFailed(sess: CameraCaptureSession) {
                    log("REC CONFIG FAILED ${w}x$h@$fps")
                    starting = false
                    abandonPending()
                    cleanupRecorder()
                    if (fps == 60 && !recRetry) {
                        recRetry = true
                        fps = 30
                        updateQualityText()
                        toast("60fps record unsupported — retrying 30fps")
                        log("rec auto-retry at 30fps")
                        startNow()
                    } else {
                        toast("${qres.label} ${fps}fps record unsupported")
                        downgrade()
                    }
                }
            }, handler)
        } catch (e: Exception) {
            log("startRecording fail ${e.javaClass.simpleName} ${e.message}")
            toast("Record failed: ${e.message}")
            starting = false
            abandonPending()
            cleanupRecorder()
        }
    }

    private val countdownTick = object : Runnable {
        override fun run() {
            if (!counting) return
            countLeft--
            if (countLeft <= 0) {
                counting = false
                timerTv.visibility = View.GONE
                startNow()
            } else {
                timerTv.text = countLeft.toString()
                sfx(ToneGenerator.TONE_PROP_BEEP, 90)
                handler.postDelayed(this, 1000)
            }
        }
    }

    private val timerTick = object : Runnable {
        override fun run() {
            if (!recording) return
            val pausedMs = pausedTotal + if (paused) System.currentTimeMillis() - pauseStart else 0L
            val s = ((System.currentTimeMillis() - recordStart - pausedMs) / 1000).coerceAtLeast(0)
            timerTv.text = String.format(Locale.US, "● %02d:%02d", s / 60, s % 60)
            handler.postDelayed(this, 500)
        }
    }

    private fun togglePause() {
        val rec = recorder ?: return
        if (!recording) return
        try {
            if (paused) {
                rec.resume()
                pausedTotal += System.currentTimeMillis() - pauseStart
                paused = false
                pauseBtn.text = "\u275A\u275A"
            } else {
                rec.pause()
                pauseStart = System.currentTimeMillis()
                paused = true
                pauseBtn.text = "\u25B6"
            }
            log("pause=$paused")
        } catch (e: Exception) {
            log("pause toggle fail ${e.message}")
            toast("Pause failed")
        }
    }

    private fun stopRecording() {
        try { recorder?.stop(); log("STOP ok $mediaUri") } catch (e: Exception) {
            log("stop fail ${e.message}")
            try { mediaUri?.let { contentResolver.delete(it, null, null) } } catch (_: Exception) {}
        }
        try {
            val v = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            mediaUri?.let { contentResolver.update(it, v, null, null) }
        } catch (_: Exception) {}
        sfx(ToneGenerator.TONE_PROP_BEEP2, 150)
        cleanupRecorder()
        createPreviewSession()
        loadThumb()
    }

    /** Deletes the still-pending MediaStore entry of an abandoned recording. */
    private fun abandonPending() {
        try { mediaUri?.let { contentResolver.delete(it, null, null) } } catch (_: Exception) {}
    }

    private fun cleanupRecorder() {
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        recordSurface = null
        mediaUri = null
        recording = false
        shutter.recording = false
        shutter.invalidate()
        timerTv.visibility = View.GONE
        pauseBtn.visibility = View.GONE
        paused = false
    }

    private fun orientationHint(): Int {
        val rot = displayRotationDegrees()
        return if (facingBack) (sensorOrientation - rot + 360) % 360
        else (sensorOrientation + rot) % 360
    }

    @Suppress("DEPRECATION")
    private fun displayRotationDegrees(): Int = when (windowManager.defaultDisplay.rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    private fun openGallery() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "images/*")
            })
        } catch (_: Exception) { toast("No gallery app") }
    }

    private fun loadThumb() {
        try {
            val cursor = contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE),
                "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("%DCIM/Camera%"),
                "${MediaStore.Files.FileColumns.DATE_ADDED} DESC LIMIT 1"
            ) ?: return
            var id = -1L
            var type = 0
            if (cursor.moveToFirst()) { id = cursor.getLong(0); type = cursor.getInt(1) }
            cursor.close()
            if (id < 0) return
            val base = if (type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val bmp = contentResolver.loadThumbnail(base.buildUpon().appendPath(id.toString()).build(), Size(d(96f), d(96f)), null)
            thumb.setImageBitmap(bmp)
            thumb.clearColorFilter()
        } catch (_: Exception) {}
    }

    private fun teardown() {
        if (recording) {
            // finalize properly: release()-without-stop corrupts the file and
            // leaves a stuck IS_PENDING row, both invisible-but-wrong forever
            try { recorder?.stop(); log("STOP ok (teardown) $mediaUri") } catch (e: Exception) {
                log("teardown stop fail ${e.message}")
                abandonPending()
            }
            try {
                val v = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                mediaUri?.let { contentResolver.update(it, v, null, null) }
            } catch (_: Exception) {}
            cleanupRecorder()
        } else if (starting) {
            starting = false
            abandonPending()
            cleanupRecorder()
        }
        closeCameraOnly()
    }

    // ---------------------------------------------------------------- misc UI

    private fun toast(msg: String) {
        val tv = TextView(this).apply {
            text = msg
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(d(18f), d(10f), d(18f), d(10f))
            background = GradientDrawable().apply {
                cornerRadius = d(22f).toFloat()
                setColor(Color.parseColor("#CC000000"))
            }
        }
        root.addView(tv, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = d(150f)
        })
        val fade = AlphaAnimation(1f, 0f).apply {
            startOffset = 1600
            duration = 500
            setAnimationListener(object : android.view.animation.Animation.AnimationListener {
                override fun onAnimationEnd(a: android.view.animation.Animation) { root.removeView(tv) }
                override fun onAnimationRepeat(a: android.view.animation.Animation) {}
                override fun onAnimationStart(a: android.view.animation.Animation) {}
            })
        }
        tv.startAnimation(fade)
    }

    // ---------------------------------------------------------------- custom views

    inner class ZoomPillView(ctx: android.content.Context) : View(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33000000") }
        private val itemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#7F000000") }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11f * resources.displayMetrics.density
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        private var levels: List<Float> = listOf(1f, 2f)
        private var active = 1f
        private val r = RectF()

        fun setLevels(l: List<Float>) {
            levels = l
            if (levels.none { abs(it - active) < 0.01f }) active = 1f
            requestLayout()
            invalidate()
        }

        fun setActive(z: Float) {
            active = z
            invalidate()
        }

        private fun label(v: Float): String =
            if (v < 0.95f) String.format(Locale.US, "%.1f", v) else if (v % 1f == 0f) "${v.toInt()}x" else String.format(Locale.US, "%.1f", v)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = d(40f) * levels.size + d(12f)
            setMeasuredDimension(w, MeasureSpec.getSize(heightMeasureSpec))
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val h = height.toFloat()
            r.set(0f, 0f, width.toFloat(), h)
            canvas.drawRoundRect(r, h / 2, h / 2, bgPaint)
            if (levels.isEmpty()) return
            val itemW = width.toFloat() / levels.size
            val i = if (levels.isEmpty()) -1 else levels.indices.minByOrNull { abs(levels[it] - active) } ?: -1
            if (i >= 0) {
                val pad = d(3f).toFloat()
                r.set(i * itemW + pad, pad, (i + 1) * itemW - pad, h - pad)
                canvas.drawRoundRect(r, (h - 2 * pad) / 2, (h - 2 * pad) / 2, itemPaint)
            }
            val fm = textPaint.fontMetrics
            val ty = h / 2 - (fm.ascent + fm.descent) / 2
            levels.forEachIndexed { idx, lv ->
                textPaint.color = if (idx == i) accent else Color.WHITE
                canvas.drawText(label(lv), idx * itemW + itemW / 2, ty, textPaint)
            }
        }

        override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
            if (ev.action == android.view.MotionEvent.ACTION_UP && levels.isNotEmpty()) {
                val i = (ev.x / (width.toFloat() / levels.size)).toInt().coerceIn(0, levels.size - 1)
                setZoomLevel(levels[i])
                sfx(ToneGenerator.TONE_PROP_ACK, 60)
            }
            return true
        }
    }

    inner class ShutterView(ctx: android.content.Context) : View(ctx) {
        var recording = false
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = d(3f).toFloat(); color = Color.WHITE
        }
        private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = red }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f; val cy = height / 2f
            val R = minOf(cx, cy) - d(2f)
            canvas.drawCircle(cx, cy, R - d(1f), ring)
            if (recording) {
                val s = R * 0.52f
                canvas.drawRoundRect(RectF(cx - s, cy - s, cx + s, cy + s), d(6f).toFloat(), d(6f).toFloat(), inner)
            } else {
                canvas.drawCircle(cx, cy, R * 0.62f, inner)
            }
        }
    }

}
