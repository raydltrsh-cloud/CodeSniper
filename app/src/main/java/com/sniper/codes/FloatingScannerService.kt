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

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val codePattern = Pattern.compile("\\b[A-Z0-9]{12}\\b")
    private val capturedCodes = LinkedHashSet<String>()

    private var isScanning = false
    private var lastFrameTime = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val stopScanRunnable = Runnable { stopScanning() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        setupFloatingBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra("DATA", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra("DATA")
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = manager.getMediaProjection(resultCode, data)
            setupVirtualDisplay()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "CodeSniperChannel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "CodeSniper Active", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("CodeSniper يعمل في الخلفية")
            .setContentText("اضغط على الفقاعة العائمة لمسح الأكواد لمدة 10 ثوانٍ")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .build()
        startForeground(1, notification)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingBubble() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        bubbleLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        bubbleBtn = TextView(this).apply {
            text = "🎯"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(32, 24, 32, 24)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#D32F2F"))
                setStroke(4, Color.WHITE)
            }
        }

        listBtn = TextView(this).apply {
            text = "0"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setPadding(22, 12, 22, 12)
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FFD600"))
            }
            setOnClickListener { showCapturedCodesDialog() }
        }

        bubbleLayout.addView(bubbleBtn)
        bubbleLayout.addView(listBtn)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 300
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isClick = false

        bubbleBtn.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isClick = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) {
                        isClick = false
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(bubbleLayout, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isClick) {
                        if (isScanning) stopScanning() else startScanningFor10Seconds()
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(bubbleLayout, params)
    }

    private fun setupVirtualDisplay() {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "CodeSniperDisplay", width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )

        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = System.currentTimeMillis()
            if (!isScanning || now - lastFrameTime < 220) {
                image.close()
                return@setOnImageAvailableListener
            }
            lastFrameTime = now

            val planes = image.planes
            val buffer = planes[0].buffer
            val pixelStride = planes[0].pixelStride
            val rowStride = planes[0].rowStride
            val rowPadding = rowStride - pixelStride * width

            val bitmap = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(buffer)
            image.close()

            val croppedBitmap = Bitmap.createBitmap(bitmap, 0, 0, width, height)
            val inputImage = InputImage.fromBitmap(croppedBitmap, 0)

            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val matcher = codePattern.matcher(visionText.text.uppercase())
                    while (matcher.find()) {
                        val code = matcher.group()
                        processDetectedCode(code)
                    }
                }
        }, handler)
    }

    private fun processDetectedCode(rawCode: String) {
        if (capturedCodes.add(rawCode)) {
            copyToClipboard(rawCode)
            vibrateSuccess()

            val alt1 = swapConfusingChars(rawCode, swapB8 = true, swapUV = false)
            if (alt1 != rawCode) capturedCodes.add(alt1)

            val alt2 = swapConfusingChars(rawCode, swapB8 = false, swapUV = true)
            if (alt2 != rawCode) capturedCodes.add(alt2)

            val altAll = swapConfusingChars(rawCode, swapB8 = true, swapUV = true)
            if (altAll != rawCode) capturedCodes.add(altAll)

            updateCounterBadge()
        }
    }

    private fun swapConfusingChars(code: String, swapB8: Boolean, swapUV: Boolean): String {
        val sb = StringBuilder()
        for (ch in code) {
            val mapped = when {
                swapB8 && ch == 'B' -> '8'
                swapB8 && ch == '8' -> 'B'
                swapUV && ch == 'U' -> 'V'
                swapUV && ch == 'V' -> 'U'
                ch == 'O' -> '0'
                ch == '0' -> 'O'
                ch == 'I' -> '1'
                ch == '1' -> 'I'
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun startScanningFor10Seconds() {
        isScanning = true
        (bubbleBtn.background as GradientDrawable).setColor(Color.parseColor("#2E7D32"))
        bubbleBtn.text = "⚡"
        handler.removeCallbacks(stopScanRunnable)
        handler.postDelayed(stopScanRunnable, 10_000L)
    }
    private fun startScanningFor10Seconds() {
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

    private fun copyToClipboard(code: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ServerCode", code))
        handler.post {
            Toast.makeText(this, "تم نسخ الكود: $code", Toast.LENGTH_SHORT).show()
        }
    }

    private fun vibrateSuccess() {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(120)
        }
    }

    private fun updateCounterBadge() {
        handler.post {
            listBtn.visibility = View.VISIBLE
            listBtn.text = "${capturedCodes.size}"
        }
    }

    private fun showCapturedCodesDialog() {
        val codesList = capturedCodes.toList().reversed()
        if (codesList.isEmpty()) return

        val dialogLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
            setBackgroundColor(Color.parseColor("#212121"))
        }

        val header = TextView(this).apply {
            text = "الكود الأصلي والبدائل الذكية (اضغط للنسخ)"
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(0, 0, 0, 20)
        }
        dialogLayout.addView(header)

        val alertDialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(dialogLayout)
            .setNegativeButton("إغلاق", null)
            .setNeutralButton("مسح القائمة") { _, _ ->
                capturedCodes.clear()
                listBtn.visibility = View.GONE
            }
            .create()

        alertDialog.window?.setType(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        )

        for (code in codesList) {
            val itemBtn = Button(this).apply {
                text = code
                setOnClickListener {
                    copyToClipboard(code)
                    alertDialog.dismiss()
                }
            }
            dialogLayout.addView(itemBtn)
        }

        alertDialog.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopScanning()
        virtualDisplay?.release()
        mediaProjection?.stop()
        if (::bubbleLayout.isInitialized) windowManager.removeView(bubbleLayout)
    }
}

    
 
