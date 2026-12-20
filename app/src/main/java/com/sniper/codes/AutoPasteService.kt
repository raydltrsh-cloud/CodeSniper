package com.sniper.codes

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AutoPasteService : AccessibilityService() {

    companion object {
        var instance: AutoPasteService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    fun pasteCodeAndConfirm(code: String) {
        if (code.length != 12) return
        val root = rootInActiveWindow ?: return

        val editBoxes = ArrayList<AccessibilityNodeInfo>()
        findEditTexts(root, editBoxes)

        if (editBoxes.size >= 3) {
            setTextToNode(editBoxes[0], code.substring(0, 4))
            setTextToNode(editBoxes[1], code.substring(4, 8))
            setTextToNode(editBoxes[2], code.substring(8, 12))
            clickConfirmButton(root)
        } else if (editBoxes.size == 1) {
            setTextToNode(editBoxes[0], code)
            clickConfirmButton(root)
        }
    }

    private fun findEditTexts(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        if (node.isEditable || node.className?.toString()?.contains("EditText") == true) {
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
