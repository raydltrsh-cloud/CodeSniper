 package com.sniper.codes

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

class AutoPasteService : AccessibilityService() {

    companion object {
        var instance: AutoPasteService? = null
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Toast.makeText(this, "خدمة اللصق التلقائي متصلة وجاهزة", Toast.LENGTH_SHORT).show()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    fun pasteCodeAndConfirm(code: String) {
        if (code.length != 12) return

        val allEditBoxes = ArrayList<AccessibilityNodeInfo>()
        val targetRoots = ArrayList<AccessibilityNodeInfo>()

        // جمع جميع النوافذ المفتوحة (مهم جداً لوضع تقسيم الشاشة)
        windows?.forEach { window ->
            window.root?.let { targetRoots.add(it) }
        }
        rootInActiveWindow?.let { targetRoots.add(it) }

        for (root in targetRoots) {
            findEditTexts(root, allEditBoxes)
            if (allEditBoxes.size >= 3) {
                setTextToNode(allEditBoxes[0], code.substring(0, 4))
                setTextToNode(allEditBoxes[1], code.substring(4, 8))
                setTextToNode(allEditBoxes[2], code.substring(8, 12))
                handler.postDelayed({ clickConfirmButton(root) }, 150)
                return
            } else if (allEditBoxes.size == 1) {
                setTextToNode(allEditBoxes[0], code)
                handler.postDelayed({ clickConfirmButton(root) }, 150)
                return
            }
            allEditBoxes.clear()
        }

        handler.post {
            Toast.makeText(this, "تأكد من تفعيل CodeSniper Auto-Paste من إعدادات الوصول", Toast.LENGTH_SHORT).show()
        }
    }

    private fun findEditTexts(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        val className = node.className?.toString() ?: ""
        if (node.isEditable || className.contains("EditText", ignoreCase = true)) {
            list.add(node)
        }
        for (i in 0 until node.childCount) {
            findEditTexts(node.getChild(i), list)
        }
    }

    private fun setTextToNode(node: AccessibilityNodeInfo, text: String) {
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun clickConfirmButton(node: AccessibilityNodeInfo?) {
        if (node == null) return
        val text = node.text?.toString()?.trim() ?: ""
        val desc = node.contentDescription?.toString()?.trim() ?: ""

        if (text.contains("يتأكد") || text.equals("CONFIRM", ignoreCase = true) ||
            desc.contains("يتأكد") || desc.equals("CONFIRM", ignoreCase = true)) {
            if (node.isClickable) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } else {
                node.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            return
        }
        for (i in 0 until node.childCount) {
            clickConfirmButton(node.getChild(i))
        }
    }
}

