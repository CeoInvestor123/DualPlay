// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.GLES30.GL_RGBA8
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean

/** One GL owner per window. The codec sees a SurfaceTexture for the lifetime of this route. */
internal class FsrOutput(
    private val context: Context, private val window: Surface,
    private val width: Int, private val height: Int, private val fps: Int,
    private val sharp: Int, private val log: (String) -> Unit,
    private val ready: (Surface) -> Unit, private val fallback: (String) -> Unit
) {
    private val thread = HandlerThread("FirstSinFSR").apply { start() }
    private val gl = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean()
    private var display = EGL_NO_DISPLAY
    private var egl = EGL_NO_CONTEXT
    private var target = EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var input: Surface? = null
    private val ids = IntArray(2)
    private val fbo = IntArray(1)
    private val matrix = FloatArray(16)
    private var easu = 0
    private var rcas = 0
    private var w = 0
    private var h = 0
    private var frames = 0
    private var slow = 0
    private var total = 0L
    private var worst = 0L
    private var windowStart = 0L
    private var announced = false
    private var failed = false

    private fun guarded(block: () -> Unit) {
        if (closed.get() || failed) return
        try { block() } catch (e: Exception) {
            failed = true
            main.post { if (!closed.get()) fallback(e.message ?: e.javaClass.simpleName) }
        }
    }

    fun start(outW: Int, outH: Int) {
        gl.post { guarded {
            display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
            check(eglInitialize(display, IntArray(1), 0, IntArray(1), 0))
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attrs = intArrayOf(EGL_RENDERABLE_TYPE, 0x40, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE)
            check(eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0)
            egl = eglCreateContext(display, configs[0], EGL_NO_CONTEXT,
                intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0)
            check(egl != EGL_NO_CONTEXT)
            target = eglCreateWindowSurface(display, configs[0], window, intArrayOf(EGL_NONE), 0)
            check(target != EGL_NO_SURFACE && eglMakeCurrent(display, target, target, egl))
            easu = program("easu")
            if (sharp > 0) rcas = program("rcas")
            glGenTextures(2, ids, 0)
            glGenFramebuffers(1, fbo, 0)
            glBindTexture(GL_TEXTURE_EXTERNAL_OES, ids[0])
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
            allocate(outW, outH)
            val st = SurfaceTexture(ids[0])
            texture = st
            st.setDefaultBufferSize(width, height)
            st.setOnFrameAvailableListener({ guarded { draw(it) } }, gl)
            val surface = Surface(st)
            input = surface
            main.post { if (!closed.get()) ready(surface) }
        } }
    }

    private fun program(name: String): Int {
        val program = glCreateProgram()
        val status = IntArray(1)
        fun attach(kind: Int, source: String) {
            val shader = glCreateShader(kind)
            glShaderSource(shader, source)
            glCompileShader(shader)
            glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
            check(status[0] != 0) { name + " " + glGetShaderInfoLog(shader).take(160) }
            glAttachShader(program, shader)
            glDeleteShader(shader)
        }
        attach(GL_VERTEX_SHADER, """#version 300 es
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(p*2.0-1.0,0.0,1.0);
            }""")
        attach(GL_FRAGMENT_SHADER, context.assets.open("fsr/$name.frag").bufferedReader().use { it.readText() })
        glLinkProgram(program)
        glGetProgramiv(program, GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { glGetProgramInfoLog(program).take(160) }
        return program
    }

    fun resize(x: Int, y: Int) {
        gl.post { guarded { if (w != x || h != y) allocate(x, y) } }
    }

    private fun allocate(x: Int, y: Int) {
        check(x >= width && y >= height) { "output smaller than stream" }
        w = x
        h = y
        if (sharp > 0) {
            glBindTexture(GL_TEXTURE_2D, ids[1])
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
            glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, ids[1], 0)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
        }
        check(glGetError() == GL_NO_ERROR)
    }

    private fun draw(st: SurfaceTexture) {
        val before = System.nanoTime()
        if (windowStart == 0L) windowStart = before
        st.updateTexImage()
        st.getTransformMatrix(matrix)
        glViewport(0, 0, w, h)
        glBindFramebuffer(GL_FRAMEBUFFER, if (sharp > 0) fbo[0] else 0)
        glUseProgram(easu)
        glUniformMatrix4fv(glGetUniformLocation(easu, "transform"), 1, false, matrix, 0)
        glUniform2f(glGetUniformLocation(easu, "inputSize"), width.toFloat(), height.toFloat())
        glUniform2f(glGetUniformLocation(easu, "outputSize"), w.toFloat(), h.toFloat())
        glDrawArrays(GL_TRIANGLES, 0, 3)
        if (sharp > 0) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glUseProgram(rcas)
            glUniform1f(glGetUniformLocation(rcas, "strength"), sharp / 100f)
            glDrawArrays(GL_TRIANGLES, 0, 3)
        }
        check(glGetError() == GL_NO_ERROR && eglSwapBuffers(display, target)) { "draw or swap failed" }
        val now = System.nanoTime()
        val cost = now - before
        total += cost
        worst = maxOf(worst, cost)
        if (cost > 1_000_000_000L / fps) slow++
        frames++
        if (!announced) main.post { if (!closed.get()) log("FSR 1.0 EASU ${width}x$height -> ${w}x$h RCAS $sharp%") }
        announced = true
        if (frames >= fps * 2) {
            val stats = "FSR swaps/s=" + frames * 1e9 / (now-windowStart).coerceAtLeast(1L) +
                " draw+swap wall ms avg=" + total / frames / 1e6 + " max=" + worst / 1e6 + " over budget=$slow"
            main.post { if (!closed.get()) log(stats) }
            check(slow * 3 < frames) { "sustained rendering overruns" }
            frames = 0
            windowStart = now
            total = 0
            worst = 0
            slow = 0
        }
    }

    fun close(done: () -> Unit = {}) {
        if (!closed.compareAndSet(false, true)) return
        gl.post {
            texture?.setOnFrameAvailableListener(null)
            input?.release()
            texture?.release()
            if (display != EGL_NO_DISPLAY) {
                eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
                if (target != EGL_NO_SURFACE) eglDestroySurface(display, target)
                if (egl != EGL_NO_CONTEXT) eglDestroyContext(display, egl)
                eglTerminate(display)
                eglReleaseThread()
            }
            thread.quitSafely()
            main.post { done() }
        }
    }
}
