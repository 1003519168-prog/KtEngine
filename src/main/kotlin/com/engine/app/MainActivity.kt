package com.engine.app

import android.app.Activity
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceView
import engine.gui.GuiButton
import engine.gui.Rect

class MainActivity : Activity() {
    private val playButton = GuiButton(
        bounds = Rect(100f, 100f, 300f, 120f),
        onClick = { println("Android button tapped!") }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val surfaceView = SurfaceView(this)
        setContentView(surfaceView)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return playButton.onPointerDown(event.x, event.y)
            MotionEvent.ACTION_UP -> {
                playButton.onPointerUp(event.x, event.y)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
