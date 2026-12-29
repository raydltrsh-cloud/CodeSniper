package com.sniper.codes

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AutoPasteService : AccessibilityService() {

    companion object {
        var instance: AutoPasteService? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        serviceInfo = serviceInfo?.apply {
            eventTypes = AccessibilityEvent.TYPES_ALL_MASK
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REQUEST_ENHANCED_WEB_ACCESSIBILITY
            notificationTimeout = 100
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    /**
     * الدالة الرئيسية: تنسخ الكود الكامل، تضغط على الخانة الأولى، وتلصق الكود.
     */
    fun pasteCodeAndConfirm(code: String) {
        if (code.length != 12) return

        // 1. نسخ الكود الكامل إلى الحافظة
        copyToClipboard(code)

        mainHandler.postDelayed({
            // 2. محاولة الوصول إلى الخانة الأولى عبر Accessibility
            val root = rootInActiveWindow
            val editTexts = mutableListOf<AccessibilityNodeInfo>()
            if (root != null) {
                findEditTexts(root, editTexts)
            }

            if (editTexts.isNotEmpty()) {
                // إذا وجدنا حقل إدخال، نركز عليه ونلصق الكود كاملاً
                val firstField = editTexts[0]
                firstField.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                firstField.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                mainHandler.postDelayed({
                    firstField.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                }, 200)
            } else {
                // إذا لم نجد الحقل (متصفح)، نستخدم الإيماءات للضغط على الخانة الأولى ولصق الكود
                val dm = resources.displayMetrics
                val screenWidth = dm.widthPixels
                val screenHeight = dm.heightPixels

                // إحداثيات الخانة الأولى (أعلى يسار الشاشة) - يمكن تعديلها حسب شاشتك
                val x = (screenWidth * 0.17f).toInt()
                val y = (screenHeight * 0.15f).toInt()

                dispatchTap(x, y) {
                    // بعد النقر على الخانة الأولى، نلصق الكود الكامل
                    pasteViaKeyboardShortcutOrAction()
                }
            }
        }, 400)
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Code", text))
    }

    private fun findEditTexts(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        if (node.className == "android.widget.EditText") {
            list.add(node)
        }
        for (i in 0 until node.childCount) {
            findEditTexts(node.getChild(i), list)
        }
    }

    private fun dispatchTap(x: Int, y: Int, onDone: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val path = Path()
            path.moveTo(x.toFloat(), y.toFloat())
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
                .build()
            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    mainHandler.postDelayed({ onDone() }, 200)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onDone()
                }
            }, null)
        } else {
            onDone()
        }
    }

    private fun pasteViaKeyboardShortcutOrAction() {
        val root = rootInActiveWindow
        val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

        if (focused != null) {
            // إذا كان هناك حقل إدخال في التركيز، نلصق فيه
            focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } else {
            // إذا لم يكن هناك حقل إدخال، نعطي بعض الوقت ثم نحاول مرة أخرى
            mainHandler.postDelayed({
                val newRoot = rootInActiveWindow
                val newFocused = newRoot?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                newFocused?.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }, 300)
        }
    }
}


