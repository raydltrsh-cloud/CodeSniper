  package com.sniper.codes

import android.annotation.SuppressLint
import android.app.*
import android.content.*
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

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val codePattern = Pattern.compile("\\b(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[0-9])[A-Z0-9]{12}\\b")
    private val capturedCodes = LinkedHashSet<String>()
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var shouldCaptureNow = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val channelId = "CodeSniperChannel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channelId, "CodeSniper", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif = Notification.Builder(this, channelId)
            .setContentTitle("CodeSniper جاهز")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .build()
        startForeground(1, notif)
        setupBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra("DATA", Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra("DATA")
        }
        if (code == Activity.RESULT_OK && data != null) {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mgr.getMediaProjection(code, data)
            setupPersistentDisplay()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupBubble() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        bubbleLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        bubbleBtn = TextView(this).apply {
            text = "🎯"; textSize = 22f; setTextColor(Color.WHITE); setPadding(32, 24, 32, 24)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#D32F2F")); setStroke(4, Color.WHITE) }
        }

        listBtn = TextView(this).apply {
            text = ""; textSize = 14f; setTypeface(null, Typeface.BOLD); setTextColor(Color.BLACK); setPadding(24, 14, 24, 14); visibility = View.GONE
            background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 40f; setColor(Color.parseColor("#FFD600")); setStroke(3, Color.BLACK) }
            setOnClickListener { showCodesPopup() }
        }

        closeBtn = TextView(this).apply {
            text = "✕"; textSize = 13f; setTextColor(Color.WHITE); setPadding(18, 10, 18, 10)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#424242")) }
            setOnClickListener { stopSelf() }
        }

        bubbleLayout.addView(bubbleBtn); bubbleLayout.addView(listBtn); bubbleLayout.addView(closeBtn)

        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, flag, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = 60; y = 900
        }

        var ix = 0; var iy = 0; var tx = 0f; var ty = 0f; var click = false
        bubbleBtn.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { ix = params.x; iy = params.y; tx = e.rawX; ty = e.rawY; click = true; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) { click = false; params.x = ix + dx; params.y = iy + dy; windowManager.updateViewLayout(bubbleLayout, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (click) {
                        (bubbleBtn.background as GradientDrawable).setColor(Color.parseColor("#2E7D32"))
                        bubbleBtn.text = "⚡"
                        shouldCaptureNow = true
                        handler.postDelayed({ resetBubbleColor() }, 1500)
                    }
                    true
                }
                else -> false
            }
        }
        windowManager.addView(bubbleLayout, params)
    }

    private fun enhanceImageForOcr(source: Bitmap): Bitmap {
        // 1. قص منطقة البث (من 30% إلى 90% من ارتفاع الشاشة) لتجاهل الموقع العلوي والتركيز على الفيديو
        val cropTop = (source.height * 0.30).toInt()
        val cropHeight = (source.height * 0.60).toInt()
        val cropped = Bitmap.createBitmap(source, 0, cropTop, source.width, cropHeight)

        // 2. تكبير الصورة 2.2x لزيادة وضوح الحروف الصغيرة والتمييز بين Z و 2 و B و 8
        val scaledW = (cropped.width * 2.2).toInt()
        val scaledH = (cropped.height * 2.2).toInt()
        val scaled = Bitmap.createScaledBitmap(cropped, scaledW, scaledH, true)

        // 3. زيادة التباين وعزل النص الأبيض عن خلفية اللعبة
        val contrastBitmap = Bitmap.createBitmap(scaledW, scaledH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(contrastBitmap)
        val paint = Paint()
        val cm = ColorMatrix(floatArrayOf(
            1.6f, 0f, 0f, 0f, -40f,
            0f, 1.6f, 0f, 0f, -40f,
            0f, 0f, 1.6f, 0f, -40f,
            0f, 0f, 0f, 1f, 0f
        ))
        paint.colorFilter = ColorMatrixColorFilter(cm)
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        return contrastBitmap
    }

    private fun setupPersistentDisplay() {
        val m = resources.displayMetrics
        val w = m.widthPixels; val h = m.heightPixels
        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)

        imageReader?.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            if (!shouldCaptureNow) {
                img.close()
                return@setOnImageAvailableListener
            }
            shouldCaptureNow = false

            val p = img.planes[0]
            val rawBmp = Bitmap.createBitmap(w + (p.rowStride - p.pixelStride * w) / p.pixelStride, h, Bitmap.Config.ARGB_8888)
            rawBmp.copyPixelsFromBuffer(p.buffer)
            img.close()

            val cleanBmp = Bitmap.createBitmap(rawBmp, 0, 0, w, h)
            val enhancedBmp = enhanceImageForOcr(cleanBmp)

            recognizer.process(InputImage.fromBitmap(enhancedBmp, 0))
                .addOnSuccessListener { res ->
                    val fullText = res.text.uppercase().replace(" ", "")
                    val matcher = codePattern.matcher(fullText)
                    val foundNow = ArrayList<String>()
                    while (matcher.find()) {
                        val c = matcher.group()
                        if (capturedCodes.add(c)) foundNow.add(c)
                    }

                    resetBubbleColor()
                    if (foundNow.isNotEmpty()) {
                        val latestCode = foundNow[0]
                        copyCode(latestCode)
                        vibrate()
                        listBtn.visibility = View.VISIBLE
                        listBtn.text = latestCode
                    } else {
                        Toast.makeText(this, "لم يظهر كود جديد", Toast.LENGTH_SHORT).show()
                    }
                }
                .addOnFailureListener { resetBubbleColor() }
        }, handler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "CodeSniperStream", w, h, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, handler
        )
    }

    private fun resetBubbleColor() {
        handler.post {
            (bubbleBtn.background as GradientDrawable).setColor(Color.parseColor("#D32F2F"))
            bubbleBtn.text = "🎯"
        }
    }

    private fun copyCode(c: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Code", c))
        handler.post { Toast.makeText(this, "تم نسخ: $c", Toast.LENGTH_SHORT).show() }
    }

    private fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }
} 
