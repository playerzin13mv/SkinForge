package com.playerzin.skineditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Editor 2D (estilo MCBox): mostra a textura 64x64 planificada.
 * - Só a camada ativa (1 ou 2) pode ser pintada; o resto fica escurecido.
 * - Pode focar em uma parte do corpo (cabeça, corpo, braços, pernas).
 * - 1 dedo pinta, 2 dedos dão zoom e movem. Ferramenta "Mover" usa 1 dedo para mover.
 */
class SkinEditor2D(context: Context, val doc: SkinDoc) : View(context) {

    var tool = Tool.PENCIL
    var color: Int = Color.rgb(229, 57, 53)
    var onColorPicked: ((Int) -> Unit)? = null
    var onStrokeEnd: (() -> Unit)? = null

    /** false = camada 1 (base), true = camada 2 (externa). */
    var activeOverlay = false
        set(value) {
            field = value
            refit()
        }

    /** null = todas as partes; senão o nome da parte (ver Geometry.PART_NAMES). */
    var partFilter: String? = null
        set(value) {
            field = value
            refit()
        }

    private enum class Mode { NONE, PAINT, PAN, PINCH }

    private var mode = Mode.NONE
    private var scale = 8f
    private var offX = 0f
    private var offY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastPx = -1
    private var lastPy = -1
    private var lastDist = 0f

    private val density = resources.displayMetrics.density

    private val bmpPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val gridPaint = Paint().apply {
        color = Color.argb(45, 255, 255, 255)
        strokeWidth = 1f
    }
    private val dimPaint = Paint().apply { color = Color.argb(165, 14, 14, 18) }
    private val outlinePaint = Paint().apply {
        color = Color.argb(230, 255, 214, 0)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        isAntiAlias = true
    }
    private val textPaint = Paint().apply {
        color = Color.WHITE
        textSize = 10f * density
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        setShadowLayer(2f * density, 0f, 0f, Color.BLACK)
    }
    private val dimPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val dst = RectF()

    private val checker: Bitmap by lazy {
        val b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val a = Color.rgb(72, 72, 80)
        val c = Color.rgb(56, 56, 63)
        for (y in 0 until 64) for (x in 0 until 64) b.setPixel(x, y, if ((x + y) % 2 == 0) a else c)
        b
    }

    // ---------- partes editaveis ----------

    private fun forEachEditable(action: (SkinPart, Int, Face) -> Unit) {
        val pf = partFilter
        for (p in doc.parts) {
            if (p.overlay != activeOverlay) continue
            if (pf != null && p.name != pf) continue
            for ((i, f) in p.faces.withIndex()) action(p, i, f)
        }
    }

    private fun faceAt(px: Int, py: Int): Face? {
        val pf = partFilter
        for (p in doc.parts) {
            if (p.overlay != activeOverlay) continue
            if (pf != null && p.name != pf) continue
            for (f in p.faces) {
                if (px >= f.tu && px < f.tu + f.tw && py >= f.tv && py < f.tv + f.th) return f
            }
        }
        return null
    }

    private fun inTexture(px: Int, py: Int) = px in 0..63 && py in 0..63

    // ---------- enquadramento ----------

    private fun maxScale(): Float = max(width, 1) / 3f

    /** Reenquadra a parte/camada atual na tela. */
    fun refit() {
        if (width <= 0 || height <= 0) return
        var x0 = 0f
        var y0 = 0f
        var x1 = 64f
        var y1 = 64f
        if (partFilter != null) {
            var any = false
            var minX = 64f
            var minY = 64f
            var maxX = 0f
            var maxY = 0f
            forEachEditable { _, _, f ->
                any = true
                minX = min(minX, f.tu.toFloat())
                minY = min(minY, f.tv.toFloat())
                maxX = max(maxX, (f.tu + f.tw).toFloat())
                maxY = max(maxY, (f.tv + f.th).toFloat())
            }
            if (any) {
                x0 = minX
                y0 = minY
                x1 = maxX
                y1 = maxY
            }
        }
        val bw = (x1 - x0) + 2f
        val bh = (y1 - y0) + 2f
        scale = min(width / bw, height / bh).coerceAtMost(maxScale())
        offX = width / 2f - (x0 + x1) / 2f * scale
        offY = height / 2f - (y0 + y1) / 2f * scale
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        refit()
    }

    // ---------- desenho ----------

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.rgb(27, 27, 32))
        dst.set(offX, offY, offX + 64 * scale, offY + 64 * scale)
        canvas.drawBitmap(checker, null, dst, bmpPaint)
        synchronized(doc.lock) { canvas.drawBitmap(doc.bitmap, null, dst, bmpPaint) }

        if (scale >= 10f) {
            val pts = FloatArray(65 * 8)
            var k = 0
            for (i in 0..64) {
                val x = offX + i * scale
                val y = offY + i * scale
                pts[k++] = x; pts[k++] = offY; pts[k++] = x; pts[k++] = offY + 64 * scale
                pts[k++] = offX; pts[k++] = y; pts[k++] = offX + 64 * scale; pts[k++] = y
            }
            canvas.drawLines(pts, gridPaint)
        }

        // escurece tudo que nao pode ser editado agora
        dimPath.reset()
        dimPath.addRect(dst, Path.Direction.CW)
        forEachEditable { _, _, f ->
            dimPath.addRect(
                offX + f.tu * scale, offY + f.tv * scale,
                offX + (f.tu + f.tw) * scale, offY + (f.tv + f.th) * scale,
                Path.Direction.CW
            )
        }
        canvas.drawPath(dimPath, dimPaint)

        // contorno das faces editaveis (+ rotulos na visao geral)
        val showLabels = partFilter == null
        forEachEditable { _, i, f ->
            val l = offX + f.tu * scale
            val t = offY + f.tv * scale
            val r = offX + (f.tu + f.tw) * scale
            val b = offY + (f.tv + f.th) * scale
            canvas.drawRect(l, t, r, b, outlinePaint)
            if (showLabels) {
                val label = Geometry.FACE_LABELS[i]
                if (textPaint.measureText(label) <= (r - l) - 4 * density &&
                    (b - t) >= textPaint.textSize * 1.6f
                ) {
                    canvas.drawText(label, (l + r) / 2f, (t + b) / 2f + textPaint.textSize / 3f, textPaint)
                }
            }
        }
    }

    // ---------- ferramentas ----------

    private fun texX(x: Float): Int = Math.floor(((x - offX) / scale).toDouble()).toInt()
    private fun texY(y: Float): Int = Math.floor(((y - offY) / scale).toDouble()).toInt()

    private fun canAct(px: Int, py: Int): Boolean = when (tool) {
        Tool.ROTATE -> false
        Tool.PICKER -> inTexture(px, py)
        else -> faceAt(px, py) != null
    }

    private fun applyAt(px: Int, py: Int) {
        when (tool) {
            Tool.PICKER -> {
                if (!inTexture(px, py)) return
                val c = doc.getPixel(px, py)
                if (Color.alpha(c) > 0) {
                    color = Color.rgb(Color.red(c), Color.green(c), Color.blue(c))
                    onColorPicked?.invoke(color)
                }
            }
            Tool.PENCIL -> {
                if (faceAt(px, py) == null) return
                if (doc.getPixel(px, py) != color) doc.setPixel(px, py, color)
            }
            Tool.ERASER -> {
                if (faceAt(px, py) == null) return
                if (doc.getPixel(px, py) != Color.TRANSPARENT) doc.setPixel(px, py, Color.TRANSPARENT)
            }
            Tool.FILL -> {
                val f = faceAt(px, py) ?: return
                doc.fill(Hit(f, px, py), color)
            }
            Tool.ROTATE -> {}
        }
    }

    /** Linha de Bresenham entre dois pixels, para o traco nao ficar furado. */
    private fun strokeLine(x0: Int, y0: Int, x1: Int, y1: Int) {
        var x = x0
        var y = y0
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            applyAt(x, y)
            if (x == x1 && y == y1) break
            val e2 = 2 * err
            if (e2 >= dy) {
                err += dy
                x += sx
            }
            if (e2 <= dx) {
                err += dx
                y += sy
            }
        }
    }

    // ---------- toque ----------

    private fun pinchDist(e: MotionEvent): Float =
        hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))

    private fun zoomAbout(cx: Float, cy: Float, factor: Float) {
        val minScale = min(width, height) / 64f * 0.7f
        val ns = (scale * factor).coerceIn(minScale, maxScale())
        val tx = (cx - offX) / scale
        val ty = (cy - offY) / scale
        scale = ns
        offX = cx - tx * ns
        offY = cy - ty * ns
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = e.x
                lastY = e.y
                val px = texX(e.x)
                val py = texY(e.y)
                if (canAct(px, py)) {
                    mode = Mode.PAINT
                    if (tool == Tool.PENCIL || tool == Tool.ERASER || tool == Tool.FILL) doc.pushUndo()
                    lastPx = px
                    lastPy = py
                    applyAt(px, py)
                    invalidate()
                } else {
                    mode = Mode.PAN
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount >= 2) {
                    if (mode == Mode.PAINT) onStrokeEnd?.invoke()
                    mode = Mode.PINCH
                    lastDist = pinchDist(e)
                    lastX = (e.getX(0) + e.getX(1)) / 2f
                    lastY = (e.getY(0) + e.getY(1)) / 2f
                }
            }
            MotionEvent.ACTION_MOVE -> when (mode) {
                Mode.PAINT -> {
                    if (tool == Tool.PENCIL || tool == Tool.ERASER) {
                        val px = texX(e.x)
                        val py = texY(e.y)
                        if (px != lastPx || py != lastPy) {
                            strokeLine(lastPx, lastPy, px, py)
                            lastPx = px
                            lastPy = py
                            invalidate()
                        }
                    }
                }
                Mode.PAN -> {
                    offX += e.x - lastX
                    offY += e.y - lastY
                    lastX = e.x
                    lastY = e.y
                    invalidate()
                }
                Mode.PINCH -> {
                    if (e.pointerCount >= 2) {
                        val cx = (e.getX(0) + e.getX(1)) / 2f
                        val cy = (e.getY(0) + e.getY(1)) / 2f
                        offX += cx - lastX
                        offY += cy - lastY
                        val d = pinchDist(e)
                        if (d > 1f && lastDist > 1f) zoomAbout(cx, cy, d / lastDist)
                        lastDist = d
                        lastX = cx
                        lastY = cy
                        invalidate()
                    }
                }
                Mode.NONE -> {}
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (e.pointerCount == 2) {
                    val idx = if (e.actionIndex == 0) 1 else 0
                    lastX = e.getX(idx)
                    lastY = e.getY(idx)
                    mode = Mode.PAN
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
