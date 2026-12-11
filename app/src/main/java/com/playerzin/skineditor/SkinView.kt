package com.playerzin.skineditor

import android.content.Context
import android.graphics.Color
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class Tool { PENCIL, ERASER, FILL, PICKER, ROTATE }

class SkinView(context: Context, val doc: SkinDoc) : GLSurfaceView(context) {

    @Volatile
    var yaw = 25f

    @Volatile
    var pitch = 10f

    @Volatile
    var dist = 80f

    @Volatile
    var showOverlay = true

    var activeOverlay = false
    var tool = Tool.PENCIL
    var color: Int = Color.rgb(229, 57, 53)
    var onColorPicked: ((Int) -> Unit)? = null
    var onStrokeEnd: (() -> Unit)? = null

    private enum class Mode { NONE, PAINT, ROTATE, PINCH }

    private var mode = Mode.NONE
    private var lastX = 0f
    private var lastY = 0f
    private var lastDist = 0f

    private val skinRenderer = SkinRenderer(this)

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(skinRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun computeMvp(): FloatArray {
        val w = max(width, 1).toFloat()
        val h = max(height, 1).toFloat()
        val proj = FloatArray(16)
        val viewM = FloatArray(16)
        val model = FloatArray(16)
        val tmp = FloatArray(16)
        val out = FloatArray(16)
        Matrix.perspectiveM(proj, 0, 35f, w / h, 5f, 400f)
        Matrix.setLookAtM(viewM, 0, 0f, 0f, dist, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, pitch, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, yaw, 0f, 1f, 0f)
        Matrix.translateM(model, 0, 0f, -16f, 0f)
        Matrix.multiplyMM(tmp, 0, viewM, 0, model, 0)
        Matrix.multiplyMM(out, 0, proj, 0, tmp, 0)
        return out
    }

    fun hitAt(x: Float, y: Float): Hit? {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return null
        val inv = FloatArray(16)
        if (!Matrix.invertM(inv, 0, computeMvp(), 0)) return null
        val nx = 2f * x / w - 1f
        val ny = 1f - 2f * y / h
        val a = FloatArray(4)
        val b = FloatArray(4)
        Matrix.multiplyMV(a, 0, inv, 0, floatArrayOf(nx, ny, -1f, 1f), 0)
        Matrix.multiplyMV(b, 0, inv, 0, floatArrayOf(nx, ny, 1f, 1f), 0)
        val ax = a[0] / a[3]
        val ay = a[1] / a[3]
        val az = a[2] / a[3]
        val bx = b[0] / b[3]
        val by = b[1] / b[3]
        val bz = b[2] / b[3]
        return Geometry.raycast(doc.parts, activeOverlay, ax, ay, az, bx - ax, by - ay, bz - az)
    }

    private fun applyTool(hit: Hit) {
        when (tool) {
            Tool.PENCIL -> doc.setPixel(hit.x, hit.y, color)
            Tool.ERASER -> doc.setPixel(hit.x, hit.y, Color.TRANSPARENT)
            Tool.FILL -> doc.fill(hit, color)
            Tool.PICKER -> {
                val c = doc.getPixel(hit.x, hit.y)
                if (Color.alpha(c) > 0) {
                    color = Color.rgb(Color.red(c), Color.green(c), Color.blue(c))
                    onColorPicked?.invoke(color)
                }
            }
            Tool.ROTATE -> {}
        }
        requestRender()
    }

    private fun pinchDist(e: MotionEvent): Float =
        hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))

    private fun centerX(e: MotionEvent): Float = (e.getX(0) + e.getX(1)) / 2f
    private fun centerY(e: MotionEvent): Float = (e.getY(0) + e.getY(1)) / 2f

    private fun rotateBy(dx: Float, dy: Float) {
        yaw += dx * 0.5f
        pitch = max(-89f, min(89f, pitch + dy * 0.5f))
        requestRender()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = e.x
                lastY = e.y
                val hit = if (tool != Tool.ROTATE) hitAt(e.x, e.y) else null
                if (hit != null) {
                    mode = Mode.PAINT
                    if (tool == Tool.PENCIL || tool == Tool.ERASER || tool == Tool.FILL) {
                        doc.pushUndo()
                    }
                    applyTool(hit)
                } else {
                    mode = Mode.ROTATE
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount >= 2) {
                    if (mode == Mode.PAINT) onStrokeEnd?.invoke()
                    mode = Mode.PINCH
                    lastDist = pinchDist(e)
                    lastX = centerX(e)
                    lastY = centerY(e)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.PAINT -> {
                        if (tool == Tool.PENCIL || tool == Tool.ERASER) {
                            val dx = e.x - lastX
                            val dy = e.y - lastY
                            val steps = max(1, (hypot(dx, dy) / 3f).toInt())
                            for (i in 1..steps) {
                                val t = i / steps.toFloat()
                                val hit = hitAt(lastX + dx * t, lastY + dy * t)
                                if (hit != null) applyTool(hit)
                            }
                            lastX = e.x
                            lastY = e.y
                        }
                    }
                    Mode.ROTATE -> {
                        rotateBy(e.x - lastX, e.y - lastY)
                        lastX = e.x
                        lastY = e.y
                    }
                    Mode.PINCH -> {
                        if (e.pointerCount >= 2) {
                            val d = pinchDist(e)
                            if (d > 1f && lastDist > 1f) {
                                dist = max(35f, min(150f, dist * lastDist / d))
                            }
                            lastDist = d
                            val cx = centerX(e)
                            val cy = centerY(e)
                            rotateBy(cx - lastX, cy - lastY)
                            lastX = cx
                            lastY = cy
                        }
                    }
                    Mode.NONE -> {}
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (e.pointerCount == 2) {
                    val idx = if (e.actionIndex == 0) 1 else 0
                    lastX = e.getX(idx)
                    lastY = e.getY(idx)
                    mode = Mode.ROTATE
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.PAINT) onStrokeEnd?.invoke()
                mode = Mode.NONE
            }
        }
        return true
    }
}
