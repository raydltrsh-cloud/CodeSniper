
package com.sniper.codes

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.*
import android.widget.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.regex.Pattern

class FloatingScannerService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleLayout: LinearLayout
    private lateinit var bubbleBtn: TextView
    private lateinit var listBtn: TextView
    private lateinit var closeBtn: TextView

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val recognizer =
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    // استخراج كود مكوّن من 12 محرفاً
    // يجب أن يحتوي على حرف واحد ورقم واحد على الأقل
    private val codePattern = Pattern.compile(
        "(?<![A-Z0-9])(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[0-9])[A-Z0-9]{12}(?![A-Z0-9])"
    )

    private val capturedCodes = LinkedHashSet<String>()

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var shouldCaptureNow = false

    private var isProcessing = false

    private val projectionCallback =
        object : MediaProjection.Callback() {

            override fun onStop() {
                handler.post {
                    virtualDisplay?.release()
                    virtualDisplay = null

                    imageReader?.close()
                    imageReader = null

                    mediaProjection = null
                    shouldCaptureNow = false
                    isProcessing = false

                    if (::bubbleBtn.isInitialized) {
                        resetBubbleColor()
                    }
                }
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()

        val channelId = "CodeSniperChannel"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "CodeSniper",
                NotificationManager.IMPORTANCE_LOW
            )

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }

        val notif = Notification.Builder(this, channelId)
            .setContentTitle("CodeSniper جاهز")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                1,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(1, notif)
        }

        try {
            setupBubble()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "خطأ في عرض الفقاعة: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        stopCurrentProjection()

        val code = intent?.getIntExtra(
            "RESULT_CODE",
            Activity.RESULT_CANCELED
        ) ?: Activity.RESULT_CANCELED

        val data: Intent? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(
                    "DATA",
                    Intent::class.java
                )
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra("DATA")
            }

        if (code == Activity.RESULT_OK && data != null) {

            try {
                val mgr = getSystemService(
                    Context.MEDIA_PROJECTION_SERVICE
                ) as MediaProjectionManager

                mediaProjection = mgr.getMediaProjection(code, data)

                mediaProjection?.registerCallback(
                    projectionCallback,
                    handler
                )

                setupPersistentDisplay()

            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "خطأ في تشغيل التقاط الشاشة: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }

        } else {
            Toast.makeText(
                this,
                "لم يتم منح إذن التقاط الشاشة",
                Toast.LENGTH_SHORT
            ).show()
        }

        return START_NOT_STICKY
    }

    private fun stopCurrentProjection() {

        virtualDisplay?.release()
        virtualDisplay = null

        imageReader?.close()
        imageReader = null

        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null

        shouldCaptureNow = false
        isProcessing = false
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupBubble() {

        windowManager =
            getSystemService(WINDOW_SERVICE) as WindowManager

        if (::bubbleLayout.isInitialized) {
            try {
                windowManager.removeView(bubbleLayout)
            } catch (_: Exception) {
            }
        }

        bubbleLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        bubbleBtn = TextView(this).apply {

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

        listBtn = TextView(this).apply {

            text = ""
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
            setPadding(24, 14, 24, 14)
            visibility = View.GONE

            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 40f
                setColor(Color.parseColor("#FFD600"))
                setStroke(3, Color.BLACK)
            }

            setOnClickListener {
                showCodesPopup()
            }
        }

        closeBtn = TextView(this).apply {

            text = "✕"
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(18, 10, 18, 10)

            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#424242"))
            }

            setOnClickListener {
                stopSelf()
            }
        }

        bubbleLayout.addView(closeBtn)
        bubbleLayout.addView(listBtn)
        bubbleLayout.addView(bubbleBtn)

        val flag =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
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

        var ix = 0
        var iy = 0
        var tx = 0f
        var ty = 0f
        var click = false

        bubbleBtn.setOnTouchListener { _, e ->

            when (e.action) {

                MotionEvent.ACTION_DOWN -> {

                    ix = params.x
                    iy = params.y

                    tx = e.rawX
                    ty = e.rawY

                    click = true

                    true
                }

                MotionEvent.ACTION_MOVE -> {

                    val dx = (e.rawX - tx).toInt()
                    val dy = (e.rawY - ty).toInt()

                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) {

                        click = false

                        params.x = ix + dx
                        params.y = iy + dy

                        windowManager.updateViewLayout(
                            bubbleLayout,
                            params
                        )
                    }

                    true
                }

                MotionEvent.ACTION_UP -> {

                    if (click) {

                        if (mediaProjection == null) {
                            Toast.makeText(
                                this,
                                "التقط الشاشة أولاً وامنح الإذن",
                                Toast.LENGTH_SHORT
                            ).show()

                            return@setOnTouchListener true
                        }

                        if (!isProcessing) {

                            (bubbleBtn.background as GradientDrawable)
                                .setColor(Color.parseColor("#2E7D32"))

                            bubbleBtn.text = "⚡"

                            shouldCaptureNow = true
                        }
                    }

                    true
                }

                else -> false
            }
        }

        windowManager.addView(bubbleLayout, params)
    }

    private fun setupPersistentDisplay() {

        val m = resources.displayMetrics

        val w = m.widthPixels
        val h = m.heightPixels

        imageReader = ImageReader.newInstance(
            w,
            h,
            PixelFormat.RGBA_8888,
            2
        )

        imageReader?.setOnImageAvailableListener({ reader ->

            val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener

            if (!shouldCaptureNow || isProcessing) {
                img.close()
                return@setOnImageAvailableListener
            }

            shouldCaptureNow = false
            isProcessing = true

            var bitmap: Bitmap? = null

            try {

                val plane = img.planes[0]

                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride

                val bitmapWidth =
                    rowStride / pixelStride

                val rawBitmap = Bitmap.createBitmap(
                    bitmapWidth,
                    h,
                    Bitmap.Config.ARGB_8888
                )

                rawBitmap.copyPixelsFromBuffer(
                    plane.buffer
                )

                bitmap = Bitmap.createBitmap(
                    rawBitmap,
                    0,
                    0,
                    w,
                    h
                )

                rawBitmap.recycle()

            } catch (e: Exception) {

                img.close()
                isProcessing = false
                resetBubbleColor()

                Toast.makeText(
                    this,
                    "تعذر معالجة صورة الشاشة",
                    Toast.LENGTH_SHORT
                ).show()

                return@setOnImageAvailableListener

            } finally {
                if (!img.planes.isEmpty()) {
                    img.close()
                }
            }

            val capturedBitmap = bitmap ?: run {
                isProcessing = false
                resetBubbleColor()
                return@setOnImageAvailableListener
            }

            recognizer.process(
                InputImage.fromBitmap(capturedBitmap, 0)
            )
                .addOnSuccessListener { result ->

                    val fullText = result.text.uppercase()

                    if (
                        fullText.contains("استبدال") ||
                        fullText.contains("REDEMPTION")
                    ) {
                        resetBubbleColor()
                        return@addOnSuccessListener
                    }

                    val foundNow = extractCodes(fullText)

                    resetBubbleColor()

                    if (foundNow.isNotEmpty()) {

                        val latestCode = foundNow[0]

                        // النسخ التلقائي
                        copyCode(latestCode)

                        // اللصق والتأكيد التلقائي
                        AutoPasteService.instance
                            ?.pasteCodeAndConfirm(latestCode)

                        vibrate()

                        listBtn.visibility = View.VISIBLE
                        listBtn.text = latestCode

                    } else {

                        Toast.makeText(
                            this,
                            "لم يظهر كود جديد على الشاشة",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .addOnFailureListener {

                    resetBubbleColor()

                    Toast.makeText(
                        this,
                        "حدث خطأ أثناء قراءة الشاشة",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                .addOnCompleteListener {

                    if (!capturedBitmap.isRecycled) {
                        capturedBitmap.recycle()
                    }

                    isProcessing = false
                }

        }, handler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "CodeSniperStream",
            w,
            h,
            m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            handler
        )
    }

    private fun extractCodes(text: String): List<String> {

        val results = ArrayList<String>()

        val matcher = codePattern.matcher(text)

        while (matcher.find()) {

            val code = matcher.group() ?: continue

            if (code.length != 12) {
                continue
            }

            if (capturedCodes.add(code)) {
                results.add(code)
            }
        }

        return results
    }

    private fun resetBubbleColor() {

        handler.post {

            if (::bubbleBtn.isInitialized) {

                (bubbleBtn.background as GradientDrawable)
                    .setColor(Color.parseColor("#D32F2F"))

                bubbleBtn.text = "🎯"
            }
        }
    }

    private fun copyCode(c: String) {

        val clipboard =
            getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        clipboard.setPrimaryClip(
            ClipData.newPlainText("Code", c)
        )

        handler.post {

            Toast.makeText(
                this,
                "تم نسخ: $c",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun vibrate() {

        val v =
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            v.vibrate(
                VibrationEffect.createOneShot(
                    120,
                    VibrationEffect.DEFAULT_AMPLITUDE
                )
            )

        } else {

            @Suppress("DEPRECATION")
            v.vibrate(120)
        }
    }

    private fun showCodesPopup() {

        val codesList = capturedCodes.toList().reversed()

        if (codesList.isEmpty()) {
            return
        }

        val layout = LinearLayout(this).apply {

            orientation = LinearLayout.VERTICAL

            setPadding(40, 40, 40, 40)

            setBackgroundColor(
                Color.parseColor("#212121")
            )
        }

        val dlg = AlertDialog.Builder(
            this,
            android.R.style.Theme_DeviceDefault_Dialog_Alert
        )
            .setView(layout)
            .setNegativeButton("إغلاق", null)
            .setNeutralButton("مسح الكل") { _, _ ->

                capturedCodes.clear()

                listBtn.visibility = View.GONE
            }
            .create()

        dlg.window?.setType(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
        )

        for (c in codesList) {

            layout.addView(
                Button(this).apply {

                    text = c
                    textSize = 16f

                    setOnClickListener {

                        copyCode(c)

                        dlg.dismiss()
                    }
                }
            )
        }

        dlg.show()
    }

    override fun onDestroy() {

        super.onDestroy()

        stopCurrentProjection()

        recognizer.close()

        if (::bubbleLayout.isInitialized) {

            try {
                windowManager.removeView(bubbleLayout)
            } catch (_: Exception) {
            }
        }
    }
}




