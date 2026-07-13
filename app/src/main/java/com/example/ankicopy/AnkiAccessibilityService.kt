package com.example.ankicopy

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast

/**
 * Runs entirely on its own: intercepts gamepad button presses directly
 * (no MacroDroid/Tasker/AutoInput involved), and drives AnkiDroid + your
 * chosen AI app from a single event-driven service.
 *
 * Default button mapping (change to taste in onKeyEvent below):
 *   BUTTON_A      -> Copy current card, switch to AI app, paste, send
 *   BUTTON_B      -> Controlled smooth scroll down (card content)
 *   BUTTON_X      -> Cycle AI target: ChatGPT -> Claude -> Gemini -> ...
 *   BUTTON_Y      -> Open AnkiDroid + AI app in split screen
 *   BUTTON_START  -> Close/hide (goes Home; service itself keeps running idle)
 *   BUTTON_SELECT -> Toggle a small on-screen status overlay (which AI is active)
 *
 * RAM footprint: this is a single bound AccessibilityService with no polling
 * loop, no persistent foreground notification, no background thread. It sits
 * fully idle until a key event or accessibility event arrives; Android's own
 * accessibility framework handles the event dispatch, so cost at rest is
 * effectively the same as having any other accessibility service enabled
 * (a few MB resident, not actively scheduled).
 */
class AnkiAccessibilityService : AccessibilityService() {

    companion object {
        const val ANKI_PACKAGE = "com.ichi2.anki"
        private const val APP_SWITCH_TIMEOUT_MS = 4000L
        private const val POLL_INTERVAL_MS = 120L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var statusOverlayView: TextView? = null
    private var overlayShown = false

    // ---------- lifecycle ----------

    override fun onServiceConnected() {
        super.onServiceConnected()
        toast("AnkiCopy active (${Prefs.getTarget(this).label})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Event-driven only; no polling. Left empty on purpose - all action
        // happens in onKeyEvent, and window-switch waits use short-lived
        // handler polling only while actively executing a triggered action.
    }

    override fun onInterrupt() {}

    // ---------- gamepad button interception ----------

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return super.onKeyEvent(event)

        return when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> { copyCardAndSend(); true }
            KeyEvent.KEYCODE_BUTTON_B -> { controlledScroll(down = true); true }
            KeyEvent.KEYCODE_BUTTON_X -> { cycleAiTarget(); true }
            KeyEvent.KEYCODE_BUTTON_Y -> { openSplitScreen(); true }
            KeyEvent.KEYCODE_BUTTON_START -> { closeToHome(); true }
            KeyEvent.KEYCODE_BUTTON_SELECT -> { toggleStatusOverlay(); true }
            else -> super.onKeyEvent(event)
        }
    }

    // ---------- Button A: copy card, switch app, paste, send ----------

    private fun copyCardAndSend() {
        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != ANKI_PACKAGE) {
            toast("Open AnkiDroid first")
            return
        }

        val webViewNode = findNodeByClass(root, "android.webkit.WebView")
        if (webViewNode == null) {
            toast("Card content not found - try again")
            return
        }

        val sb = StringBuilder()
        collectText(webViewNode, sb)
        val cleaned = cleanText(sb.toString())

        if (cleaned.isBlank()) {
            toast("Nothing to copy")
            return
        }

        val suffix = Prefs.getPromptSuffix(this)
        val finalText = if (suffix.isNotBlank()) "$cleaned\n\n$suffix" else cleaned

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("anki_card", finalText))

        val target = Prefs.getTarget(this)
        launchApp(target.packageName)

        // Wait for the target app's window to come to foreground, then
        // paste into its input field and hit send. Short polling loop that
        // only runs while actively completing this one triggered action -
        // not a background loop.
        val start = System.currentTimeMillis()
        pollUntilForegroundThenSend(target, start)
    }

    private fun pollUntilForegroundThenSend(target: AiTarget, startTime: Long) {
        val root = rootInActiveWindow
        if (root != null && root.packageName?.toString() == target.packageName) {
            pasteAndSend(target)
            return
        }
        if (System.currentTimeMillis() - startTime > APP_SWITCH_TIMEOUT_MS) {
            toast("${target.label} didn't come to foreground in time - card is still on clipboard")
            return
        }
        mainHandler.postDelayed({ pollUntilForegroundThenSend(target, startTime) }, POLL_INTERVAL_MS)
    }

    private fun pasteAndSend(target: AiTarget) {
        val root = rootInActiveWindow ?: return

        val inputNode = findNodeByHints(root, target.inputHints, editableOnly = true)
        if (inputNode == null) {
            toast("Copied to clipboard - couldn't find ${target.label}'s input box, paste manually")
            return
        }

        inputNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        inputNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)

        // Give the UI a brief moment to register the pasted text before
        // looking for the send button (some apps enable Send only once the
        // field is non-empty).
        mainHandler.postDelayed({
            val freshRoot = rootInActiveWindow
            if (freshRoot != null) {
                val sendNode = findNodeByHints(freshRoot, target.sendHints, editableOnly = false)
                if (sendNode != null && sendNode.isClickable) {
                    sendNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    toast("Sent to ${target.label}")
                } else {
                    toast("Pasted - couldn't find ${target.label}'s send button, tap it manually")
                }
            }
        }, 250L)
    }

    // ---------- Button B: controlled smooth scroll ----------

    private fun controlledScroll(down: Boolean) {
        val displayMetrics = resources.displayMetrics
        val width = displayMetrics.widthPixels
        val height = displayMetrics.heightPixels

        val startY = if (down) height * 0.75f else height * 0.25f
        val endY = if (down) height * 0.35f else height * 0.65f
        val x = width * 0.5f

        val path = Path()
        path.moveTo(x, startY)
        path.lineTo(x, endY)

        // Long duration = smooth, interpolated motion instead of an instant
        // jump. Tune 500-700ms to taste; longer feels more like a manual
        // finger drag, shorter feels snappier.
        val duration = 550L
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        dispatchGesture(gesture, null, null)
    }

    // ---------- Button X: cycle AI target ----------

    private fun cycleAiTarget() {
        val current = Prefs.getTarget(this)
        val next = AiTarget.next(current)
        Prefs.setTarget(this, next)
        toast("AI target: ${next.label}")
        updateOverlayText()
    }

    // ---------- Button Y: split screen ----------

    private fun openSplitScreen() {
        val target = Prefs.getTarget(this)

        val ankiIntent = packageManager.getLaunchIntentForPackage(ANKI_PACKAGE)
        val aiIntent = packageManager.getLaunchIntentForPackage(target.packageName)

        if (ankiIntent == null) {
            toast("AnkiDroid not installed")
            return
        }
        if (aiIntent == null) {
            toast("${target.label} not installed")
            return
        }

        ankiIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(ankiIntent)

        mainHandler.postDelayed({
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                aiIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            } else {
                aiIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(aiIntent)
            toast(
                "If split screen didn't appear automatically, drag in from " +
                    "the recents/edge gesture once - device support for " +
                    "auto split screen varies by manufacturer."
            )
        }, 400L)
    }

    // ---------- Button Start: close to home ----------

    private fun closeToHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    // ---------- Button Select: status overlay ----------

    private fun toggleStatusOverlay() {
        if (overlayShown) {
            removeOverlay()
        } else {
            showOverlay()
        }
    }

    private fun showOverlay() {
        if (statusOverlayView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val tv = TextView(this).apply {
            text = "AnkiCopy -> ${Prefs.getTarget(this@AnkiAccessibilityService).label}"
            setBackgroundColor(0xAA000000.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 12f
            setPadding(16, 8, 16, 8)
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        else
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = android.view.Gravity.TOP or android.view.Gravity.END
        params.x = 16
        params.y = 48

        wm.addView(tv, params)
        statusOverlayView = tv
        overlayShown = true
    }

    private fun updateOverlayText() {
        statusOverlayView?.text = "AnkiCopy -> ${Prefs.getTarget(this).label}"
    }

    private fun removeOverlay() {
        val view = statusOverlayView ?: return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm.removeView(view)
        statusOverlayView = null
        overlayShown = false
    }

    override fun onUnbind(intent: Intent?): Boolean {
        removeOverlay()
        return super.onUnbind(intent)
    }

    // ---------- node tree helpers ----------

    private fun findNodeByClass(node: AccessibilityNodeInfo, className: String): AccessibilityNodeInfo? {
        if (node.className == className) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNodeByClass(child, className)
            if (found != null) return found
            child.recycle()
        }
        return null
    }

    /**
     * Looks for a node whose resource id, text, or content description
     * contains one of the given hint substrings (case-insensitive).
     * If editableOnly is true, only considers nodes marked as editable
     * (used for finding the message input box).
     */
    private fun findNodeByHints(
        node: AccessibilityNodeInfo,
        hints: List<String>,
        editableOnly: Boolean
    ): AccessibilityNodeInfo? {
        val idMatch = node.viewIdResourceName?.lowercase()?.let { id -> hints.any { id.contains(it) } } ?: false
        val descMatch = node.contentDescription?.toString()?.lowercase()?.let { d -> hints.any { d.contains(it) } } ?: false
        val textMatch = node.text?.toString()?.lowercase()?.let { t -> hints.any { t.contains(it) } } ?: false

        if ((idMatch || descMatch || textMatch) && (!editableOnly || node.isEditable)) {
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNodeByHints(child, hints, editableOnly)
            if (found != null) return found
            child.recycle()
        }
        return null
    }

    private fun collectText(node: AccessibilityNodeInfo, out: StringBuilder) {
        val nodeText = node.text
        if (!nodeText.isNullOrBlank()) out.append(nodeText).append("\n")
        val desc = node.contentDescription
        if (!desc.isNullOrBlank() && desc.toString() != nodeText?.toString()) out.append(desc).append("\n")
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectText(child, out)
            child.recycle()
        }
    }

    private fun cleanText(raw: String): String {
        val lines = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        val deduped = mutableListOf<String>()
        for (line in lines) {
            if (deduped.isEmpty() || deduped.last() != line) deduped.add(line)
        }
        return deduped.joinToString("\n")
    }

    private fun launchApp(packageName: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            toast("$packageName not installed")
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }

    private fun toast(msg: String) {
        mainHandler.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }
}
