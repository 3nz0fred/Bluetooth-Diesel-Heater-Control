package com.dieselheater.app.ui.scene

import android.content.res.AssetManager
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.util.Log
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The colours the scene takes from the current look (linear, see `Looks.sceneColour`). */
class SceneLook(val day: Float, val bg0: FloatArray, val bg1: FloatArray, val tint: FloatArray, val pan: FloatArray, val glass: Boolean)

/** What the liquid in the tank looks like: its colour and how much of red, green and blue it swallows. */
class Dye(val colour: FloatArray, val absorb: FloatArray)

/** One glass panel: window px from the top left, corner radius, and how visible it is. */
class GlassRect(val x: Float, val y: Float, val w: Float, val h: Float, val radius: Float, val shown: Float)

/** Everything one frame needs from the screen. */
class View(val camera: Camera, val at: Float, val panels: List<GlassRect>, val w: Float, val h: Float, val density: Float)

/**
 * Draws the live cutaway on its own thread. The two shaders are the Windows app's (assets/scene, copied by tools/gen_looks.js):
 * the first ray-marches the heater, tank and soot into a texture, the second bends that texture through every glass panel.
 *
 * It draws only while something moves: nothing at standby, about 30 pictures a second while the heater runs, the screen's own rate while
 * a finger or a changing reading moves the picture. The first pass gets sharper or softer to keep to a third of the graphics chip's time.
 */
class SceneRenderer(private val assets: AssetManager, private val onFailed: () -> Unit) {
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") private val lock = Object()
    @Volatile private var view: View? = null
    @Volatile var look: SceneLook? = null
        set(v) { field = v; poke() }
    @Volatile private var dye = Dye(floatArrayOf(1.9f, 0.62f, 0.09f), floatArrayOf(0.55f, 1.7f, 4.8f))
    @Volatile var visible = false
        set(v) { field = v; poke() }
    private val want = floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f)       // fan flame glow heat pump tank soot burn
    private var dirty = true
    private var slosh = 0f
    private var quit = false
    private var resized: Pair<Int, Int>? = null
    private var thread: Thread? = null

    @Volatile var drawn = 0
        private set
    @Volatile var stats = ""
        private set

    fun submit(v: View, stir: Float = 0f) = synchronized(lock) {
        view = v
        slosh = min(1f, slosh + stir)
        dirty = true
        lock.notifyAll()
    }

    fun state(p: Parts, tank: Float, soot: Float, burn: Float) = synchronized(lock) {
        floatArrayOf(p.fan, p.flame, p.glow, p.heat, p.pump, tank, soot, burn).copyInto(want)
        lock.notifyAll()
    }

    fun fuel(d: Dye) { if (d !== dye) { dye = d; poke() } }
    fun splash() = synchronized(lock) { slosh = 1f; lock.notifyAll() }
    fun poke() = synchronized(lock) { dirty = true; lock.notifyAll() }

    fun start(surface: SurfaceTexture, w: Int, h: Int) {
        quit = false
        thread = Thread({
            try {
                run(surface, w, h)
            } catch (e: Exception) {
                Log.w("Scene", "The live picture stopped", e)
                if (!quit) onFailed()
            }
        }, "scene").also { it.start() }
    }

    fun resize(w: Int, h: Int) = synchronized(lock) { resized = w to h; dirty = true; lock.notifyAll() }

    /** Ends the thread; returns once it no longer uses the surface. */
    fun stop() {
        synchronized(lock) { quit = true; lock.notifyAll() }
        thread?.join(1500)
        thread = null
    }

    private fun run(surface: SurfaceTexture, w0: Int, h0: Int) {
        val egl = Egl(surface)
        try {
            Gl(egl, w0, h0).loop()
        } finally {
            egl.close()
        }
    }

    private inner class Gl(private val egl: Egl, private var w: Int, private var h: Int) {
        private val scene = Program(assets, "scene/heater.frag")
        private val glass = Program(assets, "scene/glass.frag")
        private val tex = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        private val fb = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
        private val timed = GLES30.glGetString(GLES30.GL_EXTENSIONS).orEmpty().contains("GL_EXT_disjoint_timer_query")
        private val query = IntArray(1)
        private var asked = false
        private var cost = 0f
        private var tw = 0
        private var th = 0
        private var scale = 0.55f
        private var full = false                    // the graphics chip has room for twice the pictures
        private val cur = want.copyOf()
        private var time = 0f
        private var fan = 0f
        private var air = 0f
        private var fuel = 0f

        fun loop() {
            if (timed) GLES30.glGenQueries(1, query, 0)
            var last = System.nanoTime()
            var mark = last
            var steady = 0
            var late = 0
            var first = true
            var sharp = false                       // the picture on screen is the fine, still one
            while (true) {
                var wasDirty = false
                var easing = false
                synchronized(lock) {
                    while (true) {
                        if (quit) return
                        resized?.let { w = it.first; h = it.second; resized = null }
                        easing = want.indices.any { abs(want[it] - cur[it]) > 0.004f }
                        val moving = cur[0] > 0.02f || cur[1] > 0.01f || cur[4] > 0.02f || slosh > 0.01f
                        val ready = visible && view != null && look != null && w > 0
                        val now = System.nanoTime()
                        if (ready && (dirty || easing)) break
                        if (ready && moving) {
                            val left = (if (full) 15 else 32) - (now - last) / 1_000_000
                            if (left <= 0) break
                            lock.wait(left)
                        } else if (ready && !sharp) {
                            // it has come to rest: one last picture, finer than a moving one needs to be
                            if (now - last > 150_000_000) { sharp = true; break }
                            lock.wait(60)
                        } else {
                            lock.wait()
                            last = max(last, System.nanoTime() - 16_000_000)
                        }
                    }
                    wasDirty = dirty
                    dirty = false
                }
                val now = System.nanoTime()
                val dt = min(0.1f, (now - last) / 1e9f)
                last = now
                val ease = if (first) 1f else 1 - exp(-dt * 2.2f)
                first = false
                synchronized(lock) {
                    for (i in cur.indices) cur[i] = if (abs(want[i] - cur[i]) < 0.004f) want[i] else cur[i] + (want[i] - cur[i]) * ease
                    slosh *= exp(-dt * 0.9f)
                    if (slosh < 0.03f) slosh = 0f
                }
                time = (time + dt) % 600f
                fan = (fan + fanTurn(dt, cur[0])) % 6.2831855f
                air = airMove(air, dt, cur[0])
                fuel = (fuel + dt * cur[4] * 2.2f) % 1f
                val fine = sharp && !wasDirty && !easing
                if (!fine) sharp = false
                if (!wasDirty && !easing && !fine) { steady++; if (dt > 0.047f) late++ }
                if (now - mark > 700_000_000) {
                    mark = now
                    full = timed && cost > 0 && scale == 1f && cost < (if (full) 6f else 4.5f)
                    val heavy = if (timed) cost > 10 else steady > 9 && late > steady * 0.25f
                    val light = if (timed) cost > 0 && cost < 6 else steady > 9 && late < steady * 0.06f
                    if (heavy) scale = max(0.3f, scale * 0.85f) else if (light) scale = min(1f, scale * 1.08f)
                    stats = "${tw}x$th ${"%.1f".format(cost)} ms"
                    steady = 0
                    late = 0
                }
                if (timed && asked) readCost()
                val ask = timed && !asked && !fine
                if (ask) GLES30.glBeginQuery(TIME_ELAPSED, query[0])
                draw(view!!, look!!, fine)
                if (ask) { GLES30.glEndQuery(TIME_ELAPSED); asked = true }
                egl.swap()
                drawn++
            }
        }

        private fun readCost() {
            val out = IntArray(1)
            GLES30.glGetQueryObjectuiv(query[0], GLES30.GL_QUERY_RESULT_AVAILABLE, out, 0)
            if (out[0] == 0) return
            GLES30.glGetQueryObjectuiv(query[0], GLES30.GL_QUERY_RESULT, out, 0)
            val ms = (out[0].toLong() and 0xffffffffL) / 1e6f
            GLES30.glGetIntegerv(GPU_DISJOINT, out, 0)
            if (out[0] == 0) cost = if (cost == 0f) ms else cost * 0.8f + ms * 0.2f
            asked = false
        }

        private fun draw(v: View, look: SceneLook, fine: Boolean) {
            val (sw0, sh0) = egl.surfaceSize()
            val sw = if (sw0 > 0) sw0 else w
            val sh = if (sh0 > 0) sh0 else h
            val k = if (fine) min(1f, MAX_SIDE / max(sw, sh)) else scale * min(1f, 1100f / max(sw, sh * 2 / 3))
            val nw = max(64, (sw * k).roundToInt())
            val nh = max(64, (sh * k).roundToInt())
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
            if (nw != tw || nh != th) {
                tw = nw
                th = nh
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, tw, th, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb)
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0)
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb)
            GLES30.glViewport(0, 0, tw, th)
            with(scene) {
                use()
                val c = v.camera
                set("R", tw.toFloat(), th.toFloat())
                set("off", c.ox, c.oy)
                set("ro", c.eye)
                GLES30.glUniformMatrix3fv(at("cam"), 1, false, c.axes, 0)
                set("T", time); set("uFlow", air); set("uFan", fan); set("uFuel", fuel); set("uFov", c.fov)
                set("uFlame", cur[1]); set("uGlow", cur[2]); set("uHeat", cur[3]); set("uAir", cur[0])
                set("uTank", cur[5]); set("uSoot", cur[6]); set("uBurn", cur[7]); set("uPump", min(1f, cur[4] * 4)); set("uSlosh", slosh)
                set("uPeek", max(0f, 1 - abs(v.at - 2))); set("uDay", look.day)
                set("uBg0", look.bg0); set("uBg1", look.bg1); set("uTint", look.tint); set("uDye", dye.colour); set("uAbs", dye.absorb)
            }
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, sw, sh)
            val s = sw / v.w                          // the surface can be coarser than the window
            with(glass) {
                use()
                GLES30.glUniform1i(at("S"), 0)
                set("R", sw.toFloat(), sh.toFloat()); set("dpr", v.density * s); set("uDay", look.day); set("uPan", look.pan)
                val list = if (look.glass) v.panels.filter { it.shown > 0.02f && it.y < v.h && it.y + it.h > 0 }.take(MAX_PANELS) else emptyList()
                GLES30.glUniform1i(at("N"), list.size)
                if (list.isNotEmpty()) {
                    GLES30.glUniform4fv(at("G"), list.size, FloatArray(list.size * 4) { i ->
                        val g = list[i / 4]
                        when (i % 4) { 0 -> g.x * s; 1 -> sh - (g.y + g.h) * s; 2 -> g.w * s; else -> g.h * s }
                    }, 0)
                    GLES30.glUniform1fv(at("Q"), list.size, FloatArray(list.size) { min(list[it].radius, min(list[it].w, list[it].h) / 2) * s }, 0)
                    GLES30.glUniform1fv(at("K"), list.size, FloatArray(list.size) { list[it].shown }, 0)
                }
            }
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }
    }

    private companion object {
        const val MAX_PANELS = 10
        const val MAX_SIDE = 2400f
        const val TIME_ELAPSED = 0x88BF
        const val GPU_DISJOINT = 0x8FBB
    }
}

private class Program(assets: AssetManager, fragment: String) {
    private val id = GLES30.glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        val src = assets.open(fragment).use { it.readBytes().decodeToString() }
        GLES30.glAttachShader(id, compile(GLES30.GL_VERTEX_SHADER, VERTEX))
        GLES30.glAttachShader(id, compile(GLES30.GL_FRAGMENT_SHADER, src))
        GLES30.glLinkProgram(id)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "$fragment: ${GLES30.glGetProgramInfoLog(id)}" }
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { GLES30.glGetShaderInfoLog(s) }
        return s
    }

    fun use() = GLES30.glUseProgram(id)
    fun at(name: String): Int = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
    fun set(name: String, v: Float) = GLES30.glUniform1f(at(name), v)
    fun set(name: String, x: Float, y: Float) = GLES30.glUniform2f(at(name), x, y)
    fun set(name: String, v: FloatArray) = GLES30.glUniform3f(at(name), v[0], v[1], v[2])

    private companion object {
        const val VERTEX = "#version 300 es\nvoid main(){vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);gl_Position=vec4(p*2.-1.,0,1);}"
    }
}

/** An OpenGL ES 3 context on [surface], current on the calling thread. */
private class Egl(surface: SurfaceTexture) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val target: EGLSurface

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "no EGL" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        val es3 = 0x40                               // EGL_OPENGL_ES3_BIT_KHR
        val want = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, es3, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, want, 0, configs, 0, 1, n, 0) && n[0] > 0) { "no OpenGL ES 3" }
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "no OpenGL ES 3 context" }
        target = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(target != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, target, target, context)) { "no surface" }
    }

    fun surfaceSize(): Pair<Int, Int> {
        val out = IntArray(1)
        EGL14.eglQuerySurface(display, target, EGL14.EGL_WIDTH, out, 0)
        val w = out[0]
        EGL14.eglQuerySurface(display, target, EGL14.EGL_HEIGHT, out, 0)
        return w to out[0]
    }

    fun swap() = check(EGL14.eglSwapBuffers(display, target)) { "swap failed: ${EGL14.eglGetError()}" }

    fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, target)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}
