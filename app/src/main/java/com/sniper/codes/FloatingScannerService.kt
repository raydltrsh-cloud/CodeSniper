  package com.sniper.codes
import android.graphics.drawable.GradientDrawable
import android.app.*
import android.content.*
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.*
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.regex.Pattern

class FloatingScannerService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleView: TextView
    
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    
    // فلتر الأكواد: يبحث فقط عن 12 حرفاً كبيراً أو رقماً
    private val codePattern = Pattern.compile("\\b[A-Z0-9]{12}\\b")
    private val capturedCodes = mutableSetOf<String>()
    
    private var isScanning = false
    private val handler = Handler(Looper.getMainLooper())
    private val scanDuration = 10000L // 10 ثواني

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data = intent?.getParcelableExtra<Intent>("data")

        if (resultCode == Activity.RESULT_OK && data != null) {
            startForegroundService()
            setupMediaProjection(resultCode, data)
            createFloatingBubble()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundService() {
        val channelId = "sniper_channel"
        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Code Sniper", NotificationManager.IMPORTANCE_LOW)
            notificationManager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Code Sniper يعمل")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        startForeground(1, notification)
    }

    private fun setupMediaProjection(resultCode: Int, data: Intent) {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = manager.getMediaProjection(resultCode, data)
        
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        // إعداد قارئ الصور
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenCapture", width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )

        // عندما تتوفر صورة جديدة على الشاشة
        imageReader?.setOnImageAvailableListener({ reader ->
            if (!isScanning) {
                reader.acquireLatestImage()?.close() // تجاهل الصور إذا لم نكن نمسح
                return@setOnImageAvailableListener
            }
            
            val image = reader.acquireLatestImage()
            if (image != null) {
                processImage(image)
            }
        }, handler)
    }

    private fun processImage(image: android.media.Image) {
        try {
            val planes = image.planes
            val buffer = planes[0].buffer
            val pixelStride = planes[0].pixelStride
            val rowStride = planes[0].rowStride
            val rowPadding = rowStride - pixelStride * image.width

            // تحويل الصورة إلى Bitmap
            val bitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height, Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(buffer)
            image.close()

            // هنا يمكنك قص جزء محدد من الشاشة لتسريع العملية (مثلاً الثلث العلوي)
            // val croppedBitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height / 3)

            val inputImage = InputImage.fromBitmap(bitmap, 0)
            
            // قراءة النصوص
            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val fullText = visionText.text
                    val matcher = codePattern.matcher(fullText)
                    
                    while (matcher.find()) {
                        val code = matcher.group()
                        if (!capturedCodes.contains(code)) {
                            capturedCodes.add(code)
                            copyToClipboard(code)
                            vibratePhone()
                        }
                    }
                }
                .addOnFailureListener { e ->
                    // فشل في قراءة النص
                }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun copyToClipboard(code: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Code", code)
        clipboard.setPrimaryClip(clip)
        
        handler.post {
            Toast.makeText(this, "تم نسخ الكود: $code", Toast.LENGTH_SHORT).show()
        }
    }

    private fun vibratePhone() {
        val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            v.vibrate(100)
        }
    }

    private fun createFloatingBubble() {
        bubbleView = TextView(this).apply {
            text = "🎯"
            textSize = 24f
            setBackgroundColor(Color.RED) // اللون الافتراضي أحمر (خامل)
            setPadding(20, 20, 20, 20)
            
            // تصميم دائري
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.RED)
            }
            
            setOnClickListener {
                startScanning()
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 100
        params.y = 300

        // تفعيل السحب
        bubbleView.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) isDragging = true
                        
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(bubbleView, params)
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!isDragging) {
                            v.performClick()
                        }
                        return true
                    }
                }
                return false
            }
        })

        windowManager.addView(bubbleView, params)
    }

    private fun startScanning() {
        if (isScanning) return
        
        isScanning = true
        capturedCodes.clear() // تفريغ الأكواد القديمة
        
        // تغيير لون الفقاعة للأخضر
        (bubbleView.background as GradientDrawable).setColor(Color.GREEN)
        bubbleView.text = "🔍"
        Toast.makeText(this, "جاري المسح لمدة 10 ثواني...", Toast.LENGTH_SHORT).show()

        // إيقاف المسح بعد 10 ثواني
        handler.postDelayed({
            isScanning = false
            (bubbleView.background as GradientDrawable).setColor(Color.RED)
            bubbleView.text = "🎯"
            Toast.makeText(this, "انتهى المسح!", Toast.LENGTH_SHORT).show()
        }, scanDuration)
    }

    override fun onDestroy() {
        super.onDestroy()
        virtualDisplay?.release()
        mediaProjection?.stop()
        imageReader?.close()
        if (::bubbleView.isInitialized) windowManager.removeView(bubbleView)
    }
}
