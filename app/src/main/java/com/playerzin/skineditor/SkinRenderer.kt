package com.playerzin.skineditor

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private const val VERTEX_SHADER = """
uniform mat4 uMvp;
attribute vec4 aPos;
attribute vec2 aUV;
varying vec2 vUV;
void main() {
    gl_Position = uMvp * aPos;
    vUV = aUV;
}
"""

private const val FRAGMENT_SHADER = """
precision mediump float;
uniform sampler2D uTex;
varying vec2 vUV;
void main() {
    vec4 c = texture2D(uTex, vUV);
    if (c.a < 0.02) discard;
    gl_FragColor = c;
}
"""

class SkinRenderer(private val view: SkinView) : GLSurfaceView.Renderer {

    private var program = 0
    private var texId = 0
    private var aPos = 0
    private var aUV = 0
    private var uMvp = 0
    private var uTex = 0

    private var baseBuf: FloatBuffer? = null
    private var overBuf: FloatBuffer? = null
    private var baseCount = 0
    private var overCount = 0
    private var geoVer = -1
    private var texVer = -1

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.11f, 0.11f, 0.13f, 1f)
        program = buildProgram()
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aUV = GLES20.glGetAttribLocation(program, "aUV")
        uMvp = GLES20.glGetUniformLocation(program, "uMvp")
        uTex = GLES20.glGetUniformLocation(program, "uTex")

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        geoVer = -1
        texVer = -1
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        val doc = view.doc
        val gv = doc.geoVersion
        if (geoVer != gv) {
            val parts = doc.parts
            val b = buildBuffer(parts, false)
            val o = buildBuffer(parts, true)
            baseBuf = b.first
            baseCount = b.second
            overBuf = o.first
            overCount = o.second
            geoVer = gv
        }

        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        val tv = doc.version
        if (texVer != tv) {
            synchronized(doc.lock) {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, doc.bitmap, 0)
            }
            texVer = tv
        }
        GLES20.glUniform1i(uTex, 0)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, view.computeMvp(), 0)

        draw(baseBuf, baseCount)
        if (view.showOverlay) draw(overBuf, overCount)
    }

    private fun draw(buf: FloatBuffer?, count: Int) {
        if (buf == null || count == 0) return
        buf.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 20, buf)
        buf.position(3)
        GLES20.glEnableVertexAttribArray(aUV)
        GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 20, buf)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count)
    }

    private fun buildBuffer(parts: List<SkinPart>, overlay: Boolean): Pair<FloatBuffer, Int> {
        val faces = ArrayList<Face>()
        for (p in parts) {
            if (p.overlay == overlay) faces.addAll(p.faces)
        }
        val arr = FloatArray(faces.size * 6 * 5)
        var i = 0
        fun v(x: Float, y: Float, z: Float, u: Float, w: Float) {
            arr[i++] = x
            arr[i++] = y
            arr[i++] = z
            arr[i++] = u
            arr[i++] = w
        }
        for (f in faces) {
            val u0 = f.tu / 64f
            val v0 = f.tv / 64f
            val u1 = (f.tu + f.tw) / 64f
            val v1 = (f.tv + f.th) / 64f
            val x00 = f.ox
            val y00 = f.oy
            val z00 = f.oz
            val x10 = f.ox + f.ux
            val y10 = f.oy + f.uy
            val z10 = f.oz + f.uz
            val x11 = x10 + f.vx
            val y11 = y10 + f.vy
            val z11 = z10 + f.vz
            val x01 = f.ox + f.vx
            val y01 = f.oy + f.vy
            val z01 = f.oz + f.vz
            v(x00, y00, z00, u0, v0)
            v(x10, y10, z10, u1, v0)
            v(x11, y11, z11, u1, v1)
            v(x00, y00, z00, u0, v0)
            v(x11, y11, z11, u1, v1)
            v(x01, y01, z01, u0, v1)
        }
        val bb = ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        fb.put(arr)
        fb.position(0)
        return Pair(fb, faces.size * 6)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val st = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, st, 0)
        if (st[0] == 0) {
            throw RuntimeException("Shader: " + GLES20.glGetShaderInfoLog(s))
        }
        return s
    }

    private fun buildProgram(): Int {
        val vs = compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val st = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, st, 0)
        if (st[0] == 0) {
            throw RuntimeException("Program: " + GLES20.glGetProgramInfoLog(p))
        }
        return p
    }
}
