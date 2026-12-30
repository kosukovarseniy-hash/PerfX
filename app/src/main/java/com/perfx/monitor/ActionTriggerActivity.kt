package com.perfx.monitor

import android.app.Activity
import android.os.Bundle
import com.perfx.monitor.overlay.OverlayService

class ActionTriggerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            "com.perfx.monitor.ACTION_ENABLE" ->
                OverlayService.sendAction(this, OverlayService.ACTION_SHOW)
            "com.perfx.monitor.ACTION_DISABLE" ->
                OverlayService.sendAction(this, OverlayService.ACTION_HIDE)
            "com.perfx.monitor.ACTION_TOGGLE" ->
                OverlayService.sendAction(this, OverlayService.ACTION_TOGGLE)
        }
        finish()
    }
}