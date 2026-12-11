package com.playerzin.skineditor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Uma face retangular do modelo. P = O + a*U + b*V (a,b de 0 a 1)
 * e o pixel da skin = (tu + a*tw, tv + b*th).
 */
class Face(
    val ox: Float, val oy: Float, val oz: Float,
    val ux: Float, val uy: Float, val uz: Float,
    val vx: Float, val vy: Float, val vz: Float,
    val tu: Int, val tv: Int, val tw: Int, val th: Int
) {
    val uLen2: Float = ux * ux + uy * uy + uz * uz
    val vLen2: Float = vx * vx + vy * vy + vz * vz
    val nx: Float
    val ny: Float
    val nz: Float

    init {
        val cx = uy * vz - uz * vy
        val cy = uz * vx - ux * vz
        val cz = ux * vy - uy * vx
        val l = sqrt(cx * cx + cy * cy + cz * cz)
        nx = cx / l
        ny = cy / l
        nz = cz / l
    }
}

class Hit(val face: Face, val x: Int, val y: Int)

class SkinPart(val faces: List<Face>, val overlay: Boolean, val color: Int, val name: String = "")

object Geometry {

    /** Nomes das partes do corpo (usados no editor 2D). */
    val PART_NAMES = listOf("Cabeça", "Corpo", "Braço D", "Braço E", "Perna D", "Perna E")

    /** Rótulos das faces, na mesma ordem de makeBox. */
    val FACE_LABELS = listOf("Frente", "Costas", "Direita", "Esquerda", "Topo", "Base")

    /** Caixa do Minecraft. px,py,pz = canto minimo. w,h,d = tamanho em pixels da skin. */
    fun makeBox(
        px: Float, py: Float, pz: Float,
        w: Int, h: Int, d: Int,
        inf: Float, u: Int, v: Int
    ): List<Face> {
        val x0 = px - inf
        val x1 = px + w + inf
        val y0 = py - inf
        val y1 = py + h + inf
        val z0 = pz - inf
        val z1 = pz + d + inf
        val dx = x1 - x0
        val dy = y1 - y0
        val dz = z1 - z0
        return listOf(
            // frente (+z)
            Face(x0, y1, z1, dx, 0f, 0f, 0f, -dy, 0f, u + d, v + d, w, h),
            // costas (-z)
            Face(x1, y1, z0, -dx, 0f, 0f, 0f, -dy, 0f, u + 2 * d + w, v + d, w, h),
            // direita do personagem (-x)
            Face(x0, y1, z0, 0f, 0f, dz, 0f, -dy, 0f, u, v + d, d, h),
            // esquerda do personagem (+x)
            Face(x1, y1, z1, 0f, 0f, -dz, 0f, -dy, 0f, u + d + w, v + d, d, h),
            // topo
            Face(x0, y1, z0, dx, 0f, 0f, 0f, 0f, dz, u + d, v, w, d),
            // base
            Face(x0, y0, z1, dx, 0f, 0f, 0f, 0f, -dz, u + d + w, v, w, d)
        )
    }

    fun build(slim: Boolean): List<SkinPart> {
        val aw = if (slim) 3 else 4
        val skin = Color.rgb(241, 194, 125)
        val shirt = Color.rgb(0, 150, 160)
        val pants = Color.rgb(60, 70, 160)
        val list = ArrayList<SkinPart>()

        fun add(
            name: String,
            px: Float, py: Float, pz: Float, w: Int, h: Int, d: Int,
            bu: Int, bv: Int, ou: Int, ov: Int, inf: Float, color: Int
        ) {
            list.add(SkinPart(makeBox(px, py, pz, w, h, d, 0f, bu, bv), false, color, name))
            list.add(SkinPart(makeBox(px, py, pz, w, h, d, inf, ou, ov), true, 0, name))
        }

        // cabeca
        add(PART_NAMES[0], -4f, 24f, -4f, 8, 8, 8, 0, 0, 32, 0, 0.5f, skin)
        // corpo
        add(PART_NAMES[1], -4f, 12f, -2f, 8, 12, 4, 16, 16, 16, 32, 0.3f, shirt)
        // braco direito
        add(PART_NAMES[2], (-4 - aw).toFloat(), 12f, -2f, aw, 12, 4, 40, 16, 40, 32, 0.3f, skin)
        // braco esquerdo
        add(PART_NAMES[3], 4f, 12f, -2f, aw, 12, 4, 32, 48, 48, 48, 0.3f, skin)
        // perna direita
        add(PART_NAMES[4], -4f, 0f, -2f, 4, 12, 4, 0, 16, 0, 32, 0.3f, pants)
        // perna esquerda
        add(PART_NAMES[5], 0f, 0f, -2f, 4, 12, 4, 16, 48, 0, 48, 0.3f, pants)
        return list
    }

    /** Raio (origem + direcao) contra as faces da camada pedida. */
    fun raycast(
        parts: List<SkinPart>, overlay: Boolean,
        ox: Float, oy: Float, oz: Float,
        dx: Float, dy: Float, dz: Float
    ): Hit? {
        var best: Hit? = null
        var bestT = Float.MAX_VALUE
        for (p in parts) {
            if (p.overlay != overlay) continue
            for (f in p.faces) {
                val denom = dx * f.nx + dy * f.ny + dz * f.nz
                if (abs(denom) < 1e-6f) continue
                val t = ((f.ox - ox) * f.nx + (f.oy - oy) * f.ny + (f.oz - oz) * f.nz) / denom
                if (t <= 0f || t >= bestT) continue
                val px = ox + dx * t - f.ox
                val py = oy + dy * t - f.oy
                val pz = oz + dz * t - f.oz
                val a = (px * f.ux + py * f.uy + pz * f.uz) / f.uLen2
                val b = (px * f.vx + py * f.vy + pz * f.vz) / f.vLen2
                if (a < 0f || a > 1f || b < 0f || b > 1f) continue
                val ix = min(f.tu + (a * f.tw).toInt(), f.tu + f.tw - 1)
                val iy = min(f.tv + (b * f.th).toInt(), f.tv + f.th - 1)
                bestT = t
                best = Hit(f, ix, iy)
            }
        }
        return best
    }
}

class SkinDoc {
    val lock = Any()

    @Volatile
    var version = 0

    @Volatile
    var geoVersion = 0

    var slim = false
        private set

    var parts: List<SkinPart> = Geometry.build(false)
        private set

    var bitmap: Bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        private set

    private val undoStack = ArrayList<Bitmap>()
    private val redoStack = ArrayList<Bitmap>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    init {
        fillDefault()
    }

    fun setSlim(value: Boolean) {
        slim = value
        parts = Geometry.build(value)
        geoVersion++
    }

    fun newSkin() {
        pushUndo()
        fillDefault()
    }

    private fun fillRect(x: Int, y: Int, w: Int, h: Int, color: Int) {
        for (j in y until y + h) {
            for (i in x until x + w) {
                bitmap.setPixel(i, j, color)
            }
        }
    }

    private fun fillDefault() {
        synchronized(lock) {
            bitmap.eraseColor(Color.TRANSPARENT)
            for (p in parts) {
                if (p.overlay) continue
                for (f in p.faces) fillRect(f.tu, f.tv, f.tw, f.th, p.color)
            }
            val hair = Color.rgb(93, 64, 55)
            fillRect(8, 0, 8, 8, hair)
            fillRect(24, 8, 8, 8, hair)
            fillRect(8, 8, 8, 2, hair)
            fillRect(0, 8, 8, 2, hair)
            fillRect(16, 8, 8, 2, hair)
            val blue = Color.rgb(63, 81, 181)
            bitmap.setPixel(9, 12, Color.WHITE)
            bitmap.setPixel(10, 12, blue)
            bitmap.setPixel(13, 12, blue)
            bitmap.setPixel(14, 12, Color.WHITE)
            fillRect(11, 14, 2, 1, Color.rgb(140, 75, 47))
        }
        version++
    }

    fun getPixel(x: Int, y: Int): Int = synchronized(lock) { bitmap.getPixel(x, y) }

    fun setPixel(x: Int, y: Int, color: Int) {
        synchronized(lock) { bitmap.setPixel(x, y, color) }
        version++
    }

    /** Balde: preenche a regiao de mesma cor dentro da face tocada. */
    fun fill(hit: Hit, color: Int) {
        var changed = false
        synchronized(lock) {
            val f = hit.face
            val target = bitmap.getPixel(hit.x, hit.y)
            if (target != color) {
                val w = f.tw
                val h = f.th
                val visited = BooleanArray(w * h)
                val queue = IntArray(w * h)
                var head = 0
                var tail = 0
                val start = (hit.y - f.tv) * w + (hit.x - f.tu)
                queue[tail++] = start
                visited[start] = true
                val dxs = intArrayOf(1, -1, 0, 0)
                val dys = intArrayOf(0, 0, 1, -1)
                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % w
                    val cy = idx / w
                    bitmap.setPixel(f.tu + cx, f.tv + cy, color)
                    for (k in 0 until 4) {
                        val nx = cx + dxs[k]
                        val ny = cy + dys[k]
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                        val ni = ny * w + nx
                        if (visited[ni]) continue
                        if (bitmap.getPixel(f.tu + nx, f.tv + ny) != target) continue
                        visited[ni] = true
                        queue[tail++] = ni
                    }
                }
                changed = true
            }
        }
        if (changed) version++
    }

    fun pushUndo() {
        synchronized(lock) {
            undoStack.add(bitmap.copy(Bitmap.Config.ARGB_8888, true))
            if (undoStack.size > 40) undoStack.removeAt(0)
            redoStack.clear()
        }
    }

    fun undo() {
        synchronized(lock) {
            if (undoStack.isEmpty()) return
            redoStack.add(bitmap)
            bitmap = undoStack.removeAt(undoStack.size - 1)
        }
        version++
    }

    fun redo() {
        synchronized(lock) {
            if (redoStack.isEmpty()) return
            undoStack.add(bitmap)
            bitmap = redoStack.removeAt(redoStack.size - 1)
        }
        version++
    }

    fun writePng(out: OutputStream) {
        synchronized(lock) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }

    // ---------- importar ----------

    private fun flipCopy(bmp: Bitmap, sx: Int, sy: Int, dx: Int, dy: Int, w: Int, h: Int) {
        for (j in 0 until h) {
            for (i in 0 until w) {
                bmp.setPixel(dx + i, dy + j, bmp.getPixel(sx + w - 1 - i, sy + j))
            }
        }
    }

    private fun mirrorBox(bmp: Bitmap, su: Int, sv: Int, du: Int, dv: Int, w: Int, h: Int, d: Int) {
        flipCopy(bmp, su + d + w, sv + d, du, dv + d, d, h)
        flipCopy(bmp, su, sv + d, du + d + w, dv + d, d, h)
        flipCopy(bmp, su + d, sv + d, du + d, dv + d, w, h)
        flipCopy(bmp, su + 2 * d + w, sv + d, du + 2 * d + w, dv + d, w, h)
        flipCopy(bmp, su + d, sv, du + d, dv, w, d)
        flipCopy(bmp, su + d + w, sv, du + d + w, dv, w, d)
    }

    /** Aceita 64x64, 64x32 (antiga) e versoes HD quadradas. */
    fun importBitmap(src: Bitmap): Boolean {
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        var legacy = false
        if (w == h) {
            val s = if (w == 64) src else Bitmap.createScaledBitmap(src, 64, 64, false)
            canvas.drawBitmap(s, 0f, 0f, null)
        } else if (w == h * 2) {
            val s = if (w == 64) src else Bitmap.createScaledBitmap(src, 64, 32, false)
            canvas.drawBitmap(s, 0f, 0f, null)
            legacy = true
        } else {
            return false
        }
        if (legacy) {
            mirrorBox(out, 40, 16, 32, 48, 4, 12, 4)
            mirrorBox(out, 0, 16, 16, 48, 4, 12, 4)
        }
        var slimDetected = true
        for (y in 20..31) {
            if (Color.alpha(out.getPixel(47, y)) != 0) slimDetected = false
        }
        if (!legacy) {
            for (y in 52..63) {
                if (Color.alpha(out.getPixel(39, y)) != 0) slimDetected = false
            }
        }
        pushUndo()
        synchronized(lock) { bitmap = out }
        setSlim(slimDetected)
        version++
        return true
    }
}
