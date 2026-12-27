package com.cmfbuds2a.companion.automation

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.cmfbuds2a.companion.CmfCompanionApp

/**
 * Optional AccessibilityService that ONLY watches simultaneous Volume Up + Down presses
 * while enabled, allowing screen-off ANC cycling on the CMF Buds 2a.
 */
class VolumeChordAccessibilityService : AccessibilityService() {
    private var volUpDown = false
    private var volDownDown = false
    private var chordHandled = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val app = application as? CmfCompanionApp ?: return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> volUpDown = event.action == KeyEvent.ACTION_DOWN
            KeyEvent.KEYCODE_VOLUME_DOWN -> volDownDown = event.action == KeyEvent.ACTION_DOWN
            else -> return false
        }
        if (volUpDown && volDownDown) {
            if (!chordHandled) {
                chordHandled = true
                app.cycleAncFromSystemAction()
            }
            return true
        }
        if (!volUpDown && !volDownDown) {
            chordHandled = false
        }
        return false
    }
}
