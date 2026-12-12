                    package com.sniper.codes

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.*
import android.media.ImageReader
import android.media.projection.*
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
    private lateinit var codeBadge: TextView

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val codePattern = Pattern.compile("\\b(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[0-9])[A-Z0-9]{12}\\b")
    
    private val candidateVotes = HashMap<String, Int>()
    private var lastVerifiedCode: String? = null

    private var isScanning = false
    private var lastFrameTime = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val stopScanRunnable = Runnable { stopScanning() }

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
            .setContentTitle("CodeSniper نشط")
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
            setupDisplay()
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

        codeBadge = TextView(this).apply {
            text = ""; textSize = 13f; setTextColor(Color.BLACK); setPadding(24, 12, 24, 12); visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = 30f; setColor(Color.parseColor("#FFD600")) }
            setOnClickListener { lastVerifiedCode?.let { copyCode(it) } }
        }

        val closeBtn = TextView(this).apply {
            text = "✖"; textSize = 12f; setTextColor(Color.WHITE); setPadding(18, 10, 18, 10)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#424242")) }
            setOnClickListener { stopSelf() }
        }

        bubbleLayout.addView(bubbleBtn); bubbleLayout.addView(codeBadge); bubbleLayout.addView(closeBtn)

        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, flag, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = 100; y = 300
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
                MotionEvent.ACTION_UP -> { if (click) { if (isScanning) stopScanning() else startScanning() }; true }
                else -> false
            }
        }
        windowManager.addView(bubbleLayout, params)
    }

    private fun setupDisplay() {
        val m = resources.displayMetrics
        val w = m.widthPixels; val h = m.heightPixels
        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay("Sniper", w, h, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, null)

        imageReader?.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = System.currentTimeMillis()
            if (!isScanning || now - lastFrameTime < 150) { img.close(); return@setOnImageAvailableListener }
            lastFrameTime = now

            val p = img.planes[0]
            val bmp = Bitmap.createBitmap(w + (p.rowStride - p.pixelStride * w) / p.pixelStride, h, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(p.buffer); img.close()

            recognizer.process(InputImage.fromBitmap(Bitmap.createBitmap(bmp, 0, 0, w, h), 0))
                .addOnSuccessListener { res ->
                    if (!isScanning) return@addOnSuccessListener
                    val matcher = codePattern.matcher(res.text.uppercase())
                    while (matcher.find()) {
                        val candidate = matcher.group()
                        val count = (candidateVotes[candidate] ?: 0) + 1
                        candidateVotes[candidate] = count

                        if (count >= 2) {
                            lastVerifiedCode = candidate
                            copyCode(candidate)
                            vibrate()
                            handler.post {
                                codeBadge.text = candidate
                                codeBadge.visibility = View.VISIBLE
                                stopScanning()
                            }
                            break
                        }
                    }
                }
        }, handler)
    }

    private fun startScanning() {
        candidateVotes.clear()
        isScanning = true
        (bubbleBtn.background as GradientDrawable).setColor(Color.parseColor("#2E7D32"))
        bubbleBtn.text = "⚡"
        handler.removeCallbacks(stopScanRunnable)
        handler.postDelayed(stopScanRunnable, 10_000L)
    }

    private fun stopScanning() {
        isScanning = false
        (bubbleBtn.background as GradientDrawable).setColor(Color.parseColor("#D32F2F"))
        bubbleBtn.text = "🎯"
    }

    private fun copyCode(c: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Code", c))
        handler.post { Toast.makeText(this, "تم نسخ الكود: $c", Toast.LENGTH_SHORT).show() }
    }

    private fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) v.vibrate(VibrationEffect.createOneShot(150, VibrationEffect.DEFAULT_AMPLITUDE)) else @Suppress("DEPRECATION") v.vibrate(150)
    }

    override fun onDestroy() {
        super.onDestroy(); stopScanning(); virtualDisplay?.release(); mediaProjection?.stop()
        if (::bubbleLayout.isInitialized) windowManager.removeView(bubbleLayout)
    }
}
        
