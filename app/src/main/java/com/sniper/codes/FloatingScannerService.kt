package com.sniper.codes

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.regex.Pattern

class FloatingScannerService : Service() {

    companion object {
        private const val CHANNEL_ID = "CodeSniperChannel"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_RESULT_CODE = "RESULT_CODE"
        private const val EXTRA_DATA = "DATA"
    }

    private lateinit var windowManager: WindowManager
    private var bubbleLayout: LinearLayout? = null
    private var bubbleBtn: TextView? = null
    private var codeBtn: TextView? = null
    private var closeBtn: TextView? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val codePattern = Pattern.compile(
        "\\b(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[0-9])[A-Z0-9]{12}\\b"
    )

    private val capturedCodes = LinkedHashSet<String>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var isProcessing = false
    private var captureTimeoutRunnable: Runnable? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post { releaseProjectionResources() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForegroundWithNotification()
        try {
            setupBubble()
        } catch (e: Exception) {
            Toast.makeText(this, "خطأ في عرض الفقاعة: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "CodeSniper",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun startForegroundWithNotification() {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("CodeSniper جاهز")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        releaseProjectionResources()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mgr.getMediaProjection(resultCode, data)
            mediaProjection?.registerCallback(projectionCallback, mainHandler)
            setupPersistentDisplay()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupBubble() {
        bubbleLayout?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val close = TextView(this).apply {
            text = "✕"
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(18, 10, 18, 10)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#424242"))
            }
            setOnClickListener { stopSelf() }
        }

        // الشريط الأصفر: يعرض عدد الأكواد ويفتح القائمة عند الضغط
        val resultBtn = TextView(this).apply {
            text = "🗑️ (0)"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
            setPadding(24, 14, 24, 14)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 40f
                setColor(Color.parseColor("#FFD600"))
                setStroke(3, Color.BLACK)
            }
            setOnClickListener {
                showCodesListDialog()
            }
        }

        val targetBtn = TextView(this).apply {
            text = "🎯"
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(32, 24, 32, 24)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#D32F2F"))
                setStroke(4, Color.WHITE)
            }
        }

        layout.addView(close)
        layout.addView(resultBtn)
        layout.addView(targetBtn)

        bubbleLayout = layout
        bubbleBtn = targetBtn
        codeBtn = resultBtn
        closeBtn = close

        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 300
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var isClick = false

        targetBtn.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    isClick = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) {
                        isClick = false
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(layout, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isClick) {
                        handleBubbleClick(layout, targetBtn)
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(layout, params)
    }

    /**
     * قائمة الأكواد: كل كود في زر مستقل، مع مسح الكل وإغلاق
     */
    private fun showCodesListDialog() {
        if (capturedCodes.isEmpty()) {
            Toast.makeText(this, "لا توجد أكواد محفوظة بعد", Toast.LENGTH_SHORT).show()
            return
        }

        val scrollView = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 30, 40, 30)
        }

        for (code in capturedCodes) {
            val codeView = TextView(this).apply {
                text = code
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.BLACK)
                gravity = Gravity.CENTER
                setPadding(30, 35, 30, 35)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 15f
                    setColor(Color.parseColor("#E0E0E0"))
                }
                setOnClickListener {
                    copyCode(code)
                    AutoPasteService.instance?.pasteCodeAndConfirm(code)
                    Toast.makeText(this@FloatingScannerService, "تم نسخ ولصق: $code", Toast.LENGTH_SHORT).show()
                }
            }
            container.addView(codeView)

            val spacer = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    25
                )
            }
            container.addView(spacer)
        }

        scrollView.addView(container)

        AlertDialog.Builder(this)
            .setView(scrollView)
            .setPositiveButton("مسح الكل") { dialog, _ ->
                capturedCodes.clear()
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("", ""))
                Toast.makeText(this, "تم مسح جميع الأكواد", Toast.LENGTH_SHORT).show()
                updateCodeCount()
                dialog.dismiss()
            }
            .setNegativeButton("إغلاق") { dialog, _ ->
                dialog.dismiss()
            }
            .show()
    }

    private fun handleBubbleClick(layout: LinearLayout, targetBtn: TextView) {
        if (isProcessing) return

        isProcessing = true
        (targetBtn.background as? GradientDrawable)?.setColor(Color.parseColor("#2E7D32"))
        targetBtn.text = "⚡"
        layout.alpha = 0.25f

        captureLatestFrame()

        captureTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        captureTimeoutRunnable = Runnable {
            if (isProcessing) {
                resetBubbleColor()
                Toast.makeText(this, "انتهت المهلة — حاول مرة أخرى", Toast.LENGTH_SHORT).show()
            }
        }
        mainHandler.postDelayed(captureTimeoutRunnable!!, 3000)
    }

    private fun captureLatestFrame() {
        val reader = imageReader ?: return
        val image = reader.acquireLatestImage()
        if (image == null) {
            imageReader?.setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                r.setOnImageAvailableListener(null, null)
                processImage(img)
            }, mainHandler)
        } else {
            processImage(image)
        }
    }

    private fun processImage(image: Image) {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels

        try {
            val plane = image.planes[0]
            val rowPadding = plane.rowStride - plane.pixelStride * width
            val paddedWidth = width + rowPadding / plane.pixelStride

            val rawBitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(plane.buffer)
            image.close()

            // قص 10% من الأعلى و10% من الأسفل ليشمل الأكواد في الوسط والأعلى
            val cropTop = (height * 0.10f).toInt()
            val cropBottom = (height * 0.90f).toInt()
            val cropHeight = (cropBottom - cropTop).coerceAtLeast(1)
            val streamBitmap = Bitmap.createBitmap(rawBitmap, 0, cropTop, width, cropHeight)
            rawBitmap.recycle()

            runFastThreePass(streamBitmap)
        } catch (e: Exception) {
            image.close()
            mainHandler.post {
                resetBubbleColor()
                Toast.makeText(this, "خطأ في الالتقاط", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun runFastThreePass(source: Bitmap) {
        val upscaled = upscaleBitmap(source, 1.5f)
        source.recycle()

        val whiteMaskStrict = isolateWhiteText(upscaled, minBright = 230, maxColorDiff = 24)
        val whiteMaskNormal = isolateWhiteText(upscaled, minBright = 200, maxColorDiff = 38)
        val highContrast = isolateWhiteText(upscaled, minBright = 180, maxColorDiff = 50)

        val passes = listOf(whiteMaskStrict, whiteMaskNormal, highContrast, upscaled)

        val votes = LinkedHashMap<String, Int>()
        var remaining = passes.size

        for (bitmap in passes) {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    bitmap.recycle()
                    val candidates = extractCandidates(result)
                    for (code in candidates) {
                        votes[code] = (votes[code] ?: 0) + 1
                    }
                    remaining--
                    if (remaining == 0) finalizeWinner(votes)
                }
                .addOnFailureListener {
                    bitmap.recycle()
                    remaining--
                    if (remaining == 0) finalizeWinner(votes)
                }
        }
    }

    /**
     * تصحيح الأحرف المتشابهة في الكود
     */
    private fun normalizeCode(code: String): String {
        var result = code.uppercase()
        // استبدال الحروف التي قد تُقرأ كأرقام أو العكس
        // فقط إذا كانت تسبب مشكلة شائعة
        result = result.replace('O', '0')
            .replace('I', '1')
            .replace('S', '5')
            .replace('Z', '2')
            .replace('B', '8')
            .replace('G', '6')
        return result
    }

    private fun finalizeWinner(votes: LinkedHashMap<String, Int>) {
        captureTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }

        // 1. نقبل فقط الأكواد التي تطابقت في صوتين على الأقل (2 من 3 أو 4)
        var winner = votes.entries
            .filter { it.value >= 2 && !capturedCodes.contains(it.key) }
            .maxByOrNull { it.value }
            ?.key

        // 2. إذا لم يوجد صوتان، نجرب الأكواد بصوت واحد بعد تصحيح الأحرف
        if (winner == null) {
            val normalizedVotes = LinkedHashMap<String, Int>()
            for ((code, count) in votes) {
                val normalized = normalizeCode(code)
                normalizedVotes[normalized] = (normalizedVotes[normalized] ?: 0) + count
            }
            winner = normalizedVotes.entries
                .filter { it.value >= 2 && !capturedCodes.contains(it.key) }
                .maxByOrNull { it.value }
                ?.key
        }

        if (winner != null) {
            val finalCode = normalizeCode(winner)
            capturedCodes.add(finalCode)
            resetBubbleColor()
            copyCode(finalCode)
            AutoPasteService.instance?.pasteCodeAndConfirm(finalCode)
            vibrate()
            mainHandler.post {
                bubbleLayout?.alpha = 1f
                bubbleLayout?.visibility = View.VISIBLE
                updateCodeCount()
            }
        } else {
            resetBubbleColor()
            mainHandler.post {
                Toast.makeText(this, "لم يتأكد الكود — أعد المحاولة", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateCodeCount() {
        codeBtn?.text = "🗑️ (${capturedCodes.size})"
    }

    private fun setupPersistentDisplay() {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels

        imageReader?.close()
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "CodeSniperStream",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            mainHandler
        )
    }

    private fun upscaleBitmap(src: Bitmap, scale: Float): Bitmap {
        val maxSide = 2200f
        val safeScale = minOf(scale, maxSide / maxOf(src.width, src.height))
        val targetW = (src.width * safeScale).toInt().coerceAtLeast(1)
        val targetH = (src.height * safeScale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }

    private fun isolateWhiteText(src: Bitmap, minBright: Int, maxColorDiff: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF

            val maxVal = maxOf(r, maxOf(g, b))
            val minVal = minOf(r, minOf(g, b))
            val isWhite = (minVal >= minBright) && ((maxVal - minVal) <= maxColorDiff)

            pixels[i] = if (isWhite) Color.BLACK else Color.WHITE
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun extractCandidates(result: Text): Set<String> {
        val candidates = LinkedHashSet<String>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val rawLine = line.text.uppercase()

                val matcher1 = codePattern.matcher(rawLine)
                while (matcher1.find()) {
                    candidates.add(matcher1.group())
                }

                val cleaned = rawLine.replace(Regex("[\\s\\-_•·]+"), "")
                val matcher2 = codePattern.matcher(cleaned)
                while (matcher2.find()) {
                    candidates.add(matcher2.group())
                }
            }
        }
        return candidates
    }

    private fun resetBubbleColor() {
        mainHandler.post {
            isProcessing = false
            captureTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            bubbleLayout?.alpha = 1f
            bubbleLayout?.visibility = View.VISIBLE
            (bubbleBtn?.background as? GradientDrawable)?.setColor(Color.parseColor("#D32F2F"))
            bubbleBtn?.text = "🎯"
        }
    }

    private fun copyCode(code: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Code", code))
        mainHandler.post {
            Toast.makeText(this, "تم نسخ: $code", Toast.LENGTH_SHORT).show()
        }
    }

    private fun vibrate() {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION") vibrator.vibrate(80)
        }
    }

    private fun releaseProjectionResources() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
    }

    override fun onDestroy() {
        super.onDestroy()
        captureTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        releaseProjectionResources()
        bubbleLayout?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        bubbleLayout = null
        recognizer.close()
        mainHandler.removeCallbacksAndMessages(null)
    }
}



