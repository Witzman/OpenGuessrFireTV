package com.openguessr.firetv

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.WebView
import kotlin.math.abs

class GamepadInputHandler(
    private val webView: WebView,
    private val cursorView: CursorView
) {

    private val DEADZONE = 0.18f
    private val CURSOR_SPEED = 36f
    private val SWIPE_SPEED = 80f
    private val RIGHT_THRESHOLD = 0.3f

    private var cursorX = 640f
    private var cursorY = 360f

    private val handler = Handler(Looper.getMainLooper())
    private var analogRunnable: Runnable? = null

    private var leftX = 0f
    private var leftY = 0f
    private var rightX = 0f
    private var rightY = 0f

    // Zustand für kontinuierlichen Swipe (rechter Stick)
    private var swipeActive = false
    private var swipeTouchX = 0f
    private var swipeTouchY = 0f
    private var swipeDownTime = 0L


    private val swipeProps = arrayOf(MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_FINGER
    })

    // ── Motion Events ─────────────────────────────────────────────────────────

    fun handleMotionEvent(event: MotionEvent) {
        leftX = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_X))
        leftY = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Y))
        rightX = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Z))
        rightY = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_RZ))

        if (abs(rightX) <= RIGHT_THRESHOLD && abs(rightY) <= RIGHT_THRESHOLD) {
            if (swipeActive) endSwipe()
        }

        startAnalogLoop()
    }

    // ── Key Events ────────────────────────────────────────────────────────────

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.source and android.view.InputDevice.SOURCE_GAMEPAD == 0 &&
            event.source and android.view.InputDevice.SOURCE_JOYSTICK == 0) {
            return false
        }

        // D-Pad: wird ignoriert

        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_A -> { fireMouseClick(cursorX, cursorY); return true }
                KeyEvent.KEYCODE_BUTTON_B,
                KeyEvent.KEYCODE_BACK     -> { return true }
                KeyEvent.KEYCODE_BUTTON_X -> { fireMouseClick(cursorX, cursorY); return true }
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER    -> { fireActivateFocused(); fireMouseClick(cursorX, cursorY); return true }
            }
        }
        if (event.action == KeyEvent.ACTION_UP) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_B,
                KeyEvent.KEYCODE_BACK -> return true
            }
        }
        return false
    }

    // ── Analog Loop (60fps) ───────────────────────────────────────────────────

    private fun startAnalogLoop() {
        if (analogRunnable != null) return
        analogRunnable = object : Runnable {
            override fun run() {
                val moving = abs(leftX) > 0 || abs(leftY) > 0 ||
                        abs(rightX) > 0 || abs(rightY) > 0
                if (!moving) {
                    if (swipeActive) endSwipe()
                    analogRunnable = null
                    return
                }

                // Linker Stick → Cursor bewegen
                if (abs(leftX) > 0 || abs(leftY) > 0) {
                    cursorX = (cursorX + leftX * CURSOR_SPEED).coerceIn(0f, cursorView.width.toFloat())
                    cursorY = (cursorY + leftY * CURSOR_SPEED).coerceIn(0f, cursorView.height.toFloat())
                    cursorView.moveTo(cursorX, cursorY)
                    fireMouseMove(cursorX, cursorY)
                }

                // Rechter Stick → kontinuierlicher Swipe
                if (abs(rightX) > RIGHT_THRESHOLD || abs(rightY) > RIGHT_THRESHOLD) {
                    continuousSwipe(rightX, rightY)
                }

                handler.postDelayed(this, 16)
            }
        }
        handler.post(analogRunnable!!)
    }

    // ── Kontinuierlicher Swipe ────────────────────────────────────────────────

    private fun continuousSwipe(velX: Float, velY: Float) {
        webView.post {
            val now = SystemClock.uptimeMillis()

            if (!swipeActive) {
                swipeActive = true
                swipeDownTime = now
                swipeTouchX = cursorX
                swipeTouchY = cursorY

                val coords = arrayOf(MotionEvent.PointerCoords().apply {
                    x = swipeTouchX; y = swipeTouchY; pressure = 1f; size = 1f
                })
                val down = MotionEvent.obtain(swipeDownTime, now,
                    MotionEvent.ACTION_DOWN, 1, swipeProps, coords,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                webView.dispatchTouchEvent(down)
                down.recycle()
            } else {
                swipeTouchX += -velX * SWIPE_SPEED
                swipeTouchY += -velY * SWIPE_SPEED

                val coords = arrayOf(MotionEvent.PointerCoords().apply {
                    x = swipeTouchX; y = swipeTouchY; pressure = 1f; size = 1f
                })
                val move = MotionEvent.obtain(swipeDownTime, now,
                    MotionEvent.ACTION_MOVE, 1, swipeProps, coords,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                webView.dispatchTouchEvent(move)
                move.recycle()
            }
        }
    }

    private fun endSwipe() {
        if (!swipeActive) return
        swipeActive = false
        webView.post {
            val coords = arrayOf(MotionEvent.PointerCoords().apply {
                x = swipeTouchX; y = swipeTouchY; pressure = 0f; size = 0f
            })
            val up = MotionEvent.obtain(swipeDownTime, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP, 1, swipeProps, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            webView.dispatchTouchEvent(up)
            up.recycle()
        }
    }

    // ── Maus / Klick ─────────────────────────────────────────────────────────

    private fun fireMouseMove(x: Float, y: Float) {
        val js = """
            (function(){
                var dpr = window.devicePixelRatio || 1;
                var cx = $x / dpr;
                var cy = $y / dpr;
                var el = document.elementFromPoint(cx, cy);
                if(el) el.dispatchEvent(new MouseEvent('mousemove',
                    {bubbles:true, clientX:cx, clientY:cy}));
            })();
        """.trimIndent()
        webView.post { webView.evaluateJavascript(js, null) }
    }

    private fun fireMouseClick(x: Float, y: Float) {
        webView.post {
            val downTime = SystemClock.uptimeMillis()
            val properties = arrayOf(MotionEvent.PointerProperties().apply {
                id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER
            })
            val coords = arrayOf(MotionEvent.PointerCoords().apply {
                this.x = x; this.y = y; pressure = 1f; size = 1f
            })
            val down = MotionEvent.obtain(downTime, downTime,
                MotionEvent.ACTION_DOWN, 1, properties, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            webView.dispatchTouchEvent(down)
            down.recycle()

            Handler(Looper.getMainLooper()).postDelayed({
                val coordsUp = arrayOf(MotionEvent.PointerCoords().apply {
                    this.x = x; this.y = y; pressure = 0f; size = 0f
                })
                val up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_UP, 1, properties, coordsUp,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                webView.dispatchTouchEvent(up)
                up.recycle()
            }, 100)
        }
    }

    fun fireActivateFocused() {
        val js = """
            (function(){
                var el = document.activeElement;
                if(!el || el === document.body) return;
                try { el.click(); } catch(e) {}
            })();
        """.trimIndent()
        webView.post { webView.evaluateJavascript(js, null) }
    }

    // ── Tastatur ──────────────────────────────────────────────────────────────

    private fun fireKeyDown(key: String) {
        val js = "document.dispatchEvent(new KeyboardEvent('keydown',{key:'$key',bubbles:true}));"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    private fun fireKeyUp(key: String) {
        val js = "document.dispatchEvent(new KeyboardEvent('keyup',{key:'$key',bubbles:true}));"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun applyDeadzone(value: Float): Float {
        return if (abs(value) < DEADZONE) 0f else value
    }
}