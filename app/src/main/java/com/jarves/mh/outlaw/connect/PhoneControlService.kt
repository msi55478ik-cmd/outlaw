package com.jarves.mh.outlaw.connect

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * OUTLAW 0.2.3 — the accessibility service behind « Contrôle du téléphone » (see [PhoneControl]). It does nothing on its
 * own: it only answers the tools, each of which the person approved first. It listens to no event and keeps nothing.
 */
class PhoneControlService : AccessibilityService() {
    override fun onServiceConnected() { current = WeakReference(this) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() { if (current?.get() === this) current = null; super.onDestroy() }

    companion object {
        @Volatile private var current: WeakReference<PhoneControlService>? = null
        fun instance(): PhoneControlService? = current?.get()

        /** True when the person turned the service on in Android's accessibility settings. */
        fun isOn(context: Context): Boolean = runCatching {
            val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            list.split(':').any { it.equals(context.packageName + "/" + PhoneControlService::class.java.name, true) }
        }.getOrDefault(false)
    }
}

/** The device side of [PhoneScreen]: the nodes of the active window, numbered in reading order. */
class DevicePhoneScreen(private val context: Context) : PhoneScreen {
    private var nodes: List<AccessibilityNodeInfo> = emptyList()

    override fun enabled(): Boolean = PhoneControlService.isOn(context) && PhoneControlService.instance() != null

    override fun read(): PhoneScreen.Snapshot? {
        val svc = PhoneControlService.instance() ?: return null
        val root = svc.rootInActiveWindow ?: return null
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || out.size >= 400) return
            val text = (n.text ?: n.contentDescription)?.toString().orEmpty()
            if (n.isVisibleToUser && (text.isNotBlank() || n.isClickable || n.isEditable || n.isScrollable)) out += n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        nodes = out
        val app = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(root.packageName.toString(), 0)).toString()
        }.getOrDefault(root.packageName?.toString().orEmpty())
        return PhoneScreen.Snapshot(app, out.mapIndexed { i, n ->
            PhoneScreen.Node(i, (n.text ?: n.contentDescription)?.toString().orEmpty(), n.isClickable, n.isEditable, n.isScrollable, n.isPassword)
        })
    }

    override fun tap(id: Int): Boolean {
        val n = nodes.getOrNull(id) ?: return false
        if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        var p = n.parent
        while (p != null) { if (p.isClickable) return p.performAction(AccessibilityNodeInfo.ACTION_CLICK); p = p.parent }
        val svc = PhoneControlService.instance() ?: return false
        val r = Rect().also { n.getBoundsInScreen(it) }
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        return svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null)
    }

    override fun type(id: Int, text: String): Boolean {
        val n = nodes.getOrNull(id)?.takeIf { it.isEditable && !it.isPassword } ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    override fun scroll(direction: PhoneScreen.Direction): Boolean {
        val target = nodes.firstOrNull { it.isScrollable } ?: return false
        return target.performAction(if (direction == PhoneScreen.Direction.DOWN) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    override fun nav(to: PhoneScreen.Nav): Boolean {
        val svc = PhoneControlService.instance() ?: return false
        return svc.performGlobalAction(
            when (to) {
                PhoneScreen.Nav.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
                PhoneScreen.Nav.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
                PhoneScreen.Nav.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
                PhoneScreen.Nav.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            },
        )
    }
}
