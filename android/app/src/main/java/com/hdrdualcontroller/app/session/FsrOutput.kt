// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.GLES30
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
    private val sharp: Int, private val strictSixty: Boolean, private val log: (String) -> Unit,
    private val ready: (Surface) -> Unit, private val fallback: (String) -> Unit,
    private val timing: (String) -> Unit,
    private val explicitSize: Pair<Int, Int>? = null
) {
    private val thread = HandlerThread("FirstSinFSR").apply { start() }
    private val gl = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean()
    private val timingPending = AtomicBoolean()
    private var lastTimingNs = 0L
    private var display = EGL_NO_DISPLAY
    private var egl = EGL_NO_CONTEXT
    private var target = EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var input: Surface? = null
    private val ids = IntArray(2)
    private val fbo = IntArray(1)
    private val matrix = FloatArray(16)
    private var easu = 0
    private var copy = 0
    private var rcas = 0
    private var timerQuery = 0
    private var timerSupported = false
    private var gpuTotalNs = 0L
    private var gpuSamples = 0
    private var gpuWorstNs = 0L
    private var w = 0
    private var h = 0
    private var frames = 0
    private var slow = 0
    private var total = 0L
    private var worst = 0L
    private var windowStart = 0L
    private var announced = false
    private var failed = false

    companion object {
        private const val GL_TIME_ELAPSED_EXT = 0x88BF
        private const val GL_GPU_DISJOINT_EXT = 0x8FBB
    }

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
            copy = program("copy")
            if (sharp > 0) rcas = program("rcas")
            timerSupported = (glGetString(GL_EXTENSIONS) ?: "").contains("GL_EXT_disjoint_timer_query")
            if (timerSupported) {
                val queries = IntArray(1)
                GLES30.glGenQueries(1, queries, 0)
                timerQuery = queries[0]
            }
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
        val limits = IntArray(2)
        glGetIntegerv(GL_MAX_VIEWPORT_DIMS, limits, 0)
        check(x <= limits[0] && y <= limits[1]) { "requested output exceeds GL viewport limits" }
        val maxTexture = IntArray(1)
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, maxTexture, 0)
        check(x <= maxTexture[0] && y <= maxTexture[0]) { "requested output exceeds GL texture limits" }
        announced = false
        w = x
        h = y
        if (sharp > 0 || w != width || h != height) {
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
        if (timerSupported) GLES30.glBeginQuery(GL_TIME_ELAPSED_EXT, timerQuery)
        glViewport(0, 0, w, h)
        val sameSize = w == width && h == height
        val needsPass = sharp > 0
        glBindFramebuffer(GL_FRAMEBUFFER, if (needsPass) fbo[0] else 0)
        if (sameSize) {
            glUseProgram(copy)
            glUniformMatrix4fv(glGetUniformLocation(copy, "transform"), 1, false, matrix, 0)
            glUniform2f(glGetUniformLocation(copy, "inputSize"), width.toFloat(), height.toFloat())
        } else {
            glUseProgram(easu)
            glUniformMatrix4fv(glGetUniformLocation(easu, "transform"), 1, false, matrix, 0)
            glUniform2f(glGetUniformLocation(easu, "inputSize"), width.toFloat(), height.toFloat())
            glUniform2f(glGetUniformLocation(easu, "outputSize"), w.toFloat(), h.toFloat())
        }
        glDrawArrays(GL_TRIANGLES, 0, 3)
        if (sharp > 0) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glUseProgram(rcas)
            glUniform1f(glGetUniformLocation(rcas, "strength"), sharp / 100f)
            glDrawArrays(GL_TRIANGLES, 0, 3)
        }
        if (timerSupported) GLES30.glEndQuery(GL_TIME_ELAPSED_EXT)
        check(glGetError() == GL_NO_ERROR && eglSwapBuffers(display, target)) { "draw or swap failed" }
        if(!announced && explicitSize == (w to h)) {
            val actual = IntArray(1)
            check(eglQuerySurface(display, target, EGL_WIDTH, actual, 0) && actual[0] == w &&
                eglQuerySurface(display, target, EGL_HEIGHT, actual, 0) && actual[0] == h) {
                "EGL output size did not match the requested surface"
            }
        }
        val gpuNs = readGpuNs()
        val now = System.nanoTime()
        val cost = gpuNs ?: (now - before)
        total += cost
        worst = maxOf(worst, cost)
        if (gpuNs != null) {
            gpuTotalNs += gpuNs
            gpuWorstNs = maxOf(gpuWorstNs, gpuNs)
            gpuSamples++
        }
        if (cost > 1_000_000_000L / fps) slow++
        frames++
        if (!announced) main.post { if (!closed.get()) log("FSR 1.0 EASU ${width}x$height -> ${w}x$h RCAS $sharp%") }
        announced = true
        // Sampling and overload fallback still use every frame. Only the
        // human-facing timing text is rate limited, with at most one pending
        // main-thread task so it cannot accumulate during gameplay.
        if (FsrSessionPolicy.timingDue(lastTimingNs, now) && timingPending.compareAndSet(false, true)) {
            lastTimingNs = now
            val line = timingLine(cost)
            if (!main.post {
                try { if (!closed.get()) timing(line) }
                finally { timingPending.set(false) }
            }) timingPending.set(false)
        }
        if (frames >= fps * 2) {
            val swaps = frames * 1e9 / (now-windowStart).coerceAtLeast(1L)
            val stats = "FSR swaps/s=$swaps " + summaryLine()
            main.post { if (!closed.get()) log(stats) }
            val missed = FsrDevicePolicy.missedSixty(swaps, fps, strictSixty)
            check(!missed && slow * 3 < frames) { if (missed) "32-bit Amlogic could not hold 60 fps" else "sustained rendering overruns" }
            frames = 0
            windowStart = now
            total = 0
            worst = 0
            slow = 0
            gpuTotalNs = 0
            gpuSamples = 0
            gpuWorstNs = 0
        }
    }

    private fun readGpuNs(): Long? {
        if (!timerSupported || timerQuery == 0) return null
        val available = IntArray(1)
        GLES30.glGetQueryObjectuiv(timerQuery, GLES30.GL_QUERY_RESULT_AVAILABLE, available, 0)
        if (available[0] == 0) return null
        val disjoint = IntArray(1)
        glGetIntegerv(GL_GPU_DISJOINT_EXT, disjoint, 0)
        if (disjoint[0] != 0) return null
        val result = IntArray(1)
        GLES30.glGetQueryObjectuiv(timerQuery, GLES30.GL_QUERY_RESULT, result, 0)
        return result[0].toLong() and 0xffffffffL
    }

    private fun timingLine(costNs: Long): String {
        val ms = costNs / 1e6
        return if (timerSupported && gpuSamples > 0) "FSR ${w}x$h GPU %.2f ms".format(java.util.Locale.US, ms)
        else "FSR ${w}x$h pass wall %.2f ms".format(java.util.Locale.US, ms)
    }

    private fun summaryLine(): String {
        return if (gpuSamples > 0)
            "FSR GPU time avg ${gpuTotalNs / gpuSamples / 1e6} ms, max ${gpuWorstNs / 1e6} ms"
        else
            "FSR pass wall avg ${total / frames.coerceAtLeast(1) / 1e6} ms, max ${worst / 1e6} ms"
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
