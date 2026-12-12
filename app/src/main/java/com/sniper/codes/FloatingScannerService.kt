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
    private lateinit var listBtn: TextView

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
        val cid = "CodeSniperChannel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(cid, "CodeSniper", NotificationManager.IMPORTANCE_LOW)
            )
        }
        startForeground(1, Notification.Builder(this, cid).setContentTitle("CodeSniper يعمل في الخلفية").setSmallIcon(android.R.drawable.ic_menu_search).build())
        setupBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent?.getParcelableExtra("DATA", Intent::class.java) else @Suppress("DEPRECATION") intent?.getParcelableExtra("DATA")
        if (code == Activity.RESULT_OK && data != null) {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mgr.getMediaProjection(code, data)
            mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    virtualDisplay?.release()
                    virtualDisplay = null
                }
            }, handler)
            setupDisplay()
        }
        return START_STICKY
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
            background = GradientDrawable().apply { shape = GradientDrawable.ROUNDED_RECTANGLE; cornerRadius = 40f; setColor(Color.parseColor("#FFD600")); setStroke(3, Color.BLACK) }
            setOnClickListener { showDialog() }
        }

        val closeBtn = TextView(this).apply {
            text = "✕"; textSize = 13f; setTextColor(Color.WHITE); setPadding(18, 10, 18, 10)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#424242")) }
            setOnClickListener { stopSelf() }
        }

        bubbleLayout.addView(closeBtn); bubbleLayout.addView(listBtn); bubbleLayout.addView(bubbleBtn)

        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, flag, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = 50; y = 900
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
                        if (virtualDisplay == null) {
                            Toast.makeText(this, "يرجى إعادة تنشيط الشاشة من التطبيق", Toast.LENGTH_SHORT).show()
                            val i = Intent(this, MainActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            startActivity(i)
                        } else {
                            (bubbleBtn.background as GradientDrawable).setColor(Color.parseColor("#2E7D32"))
                            bubbleBtn.text = "⚡"
                            shouldCaptureNow = true
                            handler.postDelayed({ resetBubble() }, 800)
                        }
                    }
                    true
                }
                else -> false
            }
        }
        windowManager.addView(bubbleLayout, params)
    }

    private fun setupDisplay() {
        val m = resources.displayMetrics
        val w = m.widthPixels; val h = m.heightPixels
        imageReader?.close()
        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)

        imageReader?.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            if (!shouldCaptureNow) { img.close(); return@setOnImageAvailableListener }
            shouldCaptureNow = false

            val p = img.planes[0]
            val bmp = Bitmap.createBitmap(w + (p.rowStride - p.pixelStride * w) / p.pixelStride, h, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(p.buffer); img.close()

            recognizer.process(InputImage.fromBitmap(Bitmap.createBitmap(bmp, 0, 0, w, h), 0))
                .addOnSuccessListener { res ->
                    val matcher = codePattern.matcher(res.text.uppercase())
                    val found = ArrayList<String>()
                    while (matcher.find()) {
                        val c = matcher.group()
                        capturedCodes.add(c)
                        found.add(c)
                    }
                    resetBubble()
                    if (found.isNotEmpty()) {
                        copyCode(found[0]); vibrate()
                        listBtn.visibility = View.VISIBLE; listBtn.text = found[0]
                    } else {
                        Toast.makeText(this, "لم يظهر كود على الشاشة", Toast.LENGTH_SHORT).show()
                    }
                }
                .addOnFailureListener { resetBubble() }
        }, handler)

        virtualDisplay = mediaProjection?.createVirtualDisplay("CodeSniper", w, h, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, handler)
    }

    private fun resetBubble() {
        handler.post { (bubbleBtn.background as GradientDrawable).setColor(Color.parseColor("#D32F2F")); bubbleBtn.text = "🎯" }
    }

    private fun copyCode(c: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Code", c))
        handler.post { Toast.makeText(this, "تم نسخ: $c", Toast.LENGTH_SHORT).show() }
    }

    private fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) v.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE)) else @Suppress("DEPRECATION") v.vibrate(120)
    }

    private fun showDialog() {
        val list = capturedCodes.toList().reversed()
        if (list.isEmpty()) return
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40); setBackgroundColor(Color.parseColor("#212121")) }
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setView(layout).setNegativeButton("إغلاق", null)
            .setNeutralButton("مسح") { _, _ -> capturedCodes.clear(); listBtn.visibility = View.GONE }.create()
        dlg.window?.setType(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE)
        for (c in list) { layout.addView(Button(this).apply { text = c; textSize = 16f; setOnClickListener { copyCode(c); dlg.dismiss() } }) }
        dlg.show()
    }

    override fun onDestroy() {
        super.onDestroy(); virtualDisplay?.release(); imageReader?.close(); mediaProjection?.stop()
                          
