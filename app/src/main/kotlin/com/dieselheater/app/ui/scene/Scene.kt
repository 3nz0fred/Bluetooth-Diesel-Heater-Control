package com.dieselheater.app.ui.scene

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.looks.Looks
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The live cutaway of this window: the renderer, the glass panels on screen and how the picture is turned. */
@Stable
class SceneHost(context: android.content.Context) {
    /** False once the phone turned out not to be able to draw it: the classic dashboard takes over. */
    var works by mutableStateOf(true)
        private set
    private var users by mutableStateOf(0)
    /** A screen that shows the heater is up. */
    val showing: Boolean get() = works && users > 0
    var yaw by mutableFloatStateOf(-0.32f)
    var pitch by mutableFloatStateOf(0.2f)
    /** A header lies over the top of the picture: the page colour fades in behind it so it can be read. */
    var headed by mutableStateOf(false)
    /** Section fade: how visible each of the four sections is (all of them where they don't fade). */
    var shown: (Int) -> Float = { 1f }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    internal val renderer = SceneRenderer(context.assets) { main.post { works = false } }
    internal val panels = LinkedHashMap<Any, () -> GlassRect?>()
    private var lastView: View? = null
    private var lastYaw = yaw
    private var lastFuel: Double? = null

    internal fun enter() { users++ }
    internal fun leave() { users-- }

    /** Shows the heater as [camera] sees it at section position [at] of a [w] x [h] px window. */
    fun look(camera: Camera, at: Float, w: Float, h: Float, density: Float) {
        val old = lastView
        val stir = if (old == null) 0f else abs(at - old.at) * 0.5f + abs(yaw - lastYaw) * 0.6f
        lastYaw = yaw
        lastView = View(camera, at, panels.values.mapNotNull { it() }, w, h, density).also { renderer.submit(it, stir) }
    }

    /** A panel moved, came or went: same view, new glass. */
    internal fun panelsChanged() {
        lastView?.let { v -> lastView = View(v.camera, v.at, panels.values.mapNotNull { it() }, v.w, v.h, v.density).also { renderer.submit(it) } }
    }

    fun turn(dx: Float, density: Float) { yaw = (yaw - dx / density * 0.006f).coerceIn(-1.3f, 1.1f) }

    /** The readings the picture shows; null shows a heater at rest with a full tank. */
    fun show(snap: Snapshot?) {
        val s = snap?.state
        val u = snap?.usage
        val p = heaterParts(s)
        val hot = p.flame > 0 && (s?.phase == "cleaning" || (s?.gear ?: s?.setLevel ?: 0) >= 8)
        renderer.fuel(dyeOf(u?.fuelType))
        u?.let { now -> lastFuel?.let { if (now.fuelLeftL > it + 0.2) renderer.splash() } }
        lastFuel = u?.fuelLeftL
        renderer.state(p, ((u?.fuelPct ?: 100.0) / 100).toFloat(), ((u?.sootPct ?: 0.0) / 100).toFloat(), if (hot) p.flame else 0f)
    }
}

/** The window's scene; null in calm mode and in previews. */
val LocalScene = compositionLocalOf<SceneHost?> { null }

/** Which of the dashboard's sections a panel is in (they fade as they leave), or -1. */
val LocalSection = staticCompositionLocalOf { -1 }

@Composable
fun ProvideScene(enabled: Boolean, content: @Composable () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val host = if (enabled) remember { SceneHost(ctx) } else null
    CompositionLocalProvider(LocalScene provides host?.takeIf { it.works }, content = content)
}

private val Dyes = mapOf(
    "diesel" to Dye(floatArrayOf(1.9f, 0.62f, 0.09f), floatArrayOf(0.55f, 1.7f, 4.8f)),
    "red_diesel" to Dye(floatArrayOf(1.7f, 0.12f, 0.12f), floatArrayOf(0.5f, 4.2f, 4.0f)),
    "winter_diesel" to Dye(floatArrayOf(1.7f, 0.95f, 0.28f), floatArrayOf(0.5f, 0.95f, 2.9f)),
    "kerosene" to Dye(floatArrayOf(0.5f, 0.95f, 1.25f), floatArrayOf(1.5f, 0.7f, 0.45f)),
    "hvo" to Dye(floatArrayOf(0.45f, 1.3f, 0.75f), floatArrayOf(2.2f, 0.55f, 1.4f)),
)

private fun dyeOf(fuel: String?): Dye = Dyes[fuel] ?: Dyes.getValue("diesel")

private fun HeaterTokens.sceneLook(): SceneLook {
    val p = palette
    fun ch(c: Int, i: Int) = (c shr (16 - 8 * i) and 255) / 255f
    return SceneLook(
        day = if (p.dark) 0f else 1f, bg0 = Looks.sceneColour(p.bg), bg1 = Looks.sceneColour(if (p.black) p.bg else p.glow),
        tint = FloatArray(3) { ch(p.accent, it).let { v -> v * v * 1.1f } }, pan = FloatArray(3) { ch(p.raised, it) }, glass = p.glass,
    )
}

/** The surface the scene is drawn on, behind everything. It stays while other tabs are open, without drawing. */
@Composable
internal fun SceneView(host: SceneHost) {
    val t = LocalHeaterTokens.current
    LaunchedEffect(host, t) { host.renderer.look = t.sceneLook() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val showing = host.showing
    var front by remember { mutableStateOf(true) }
    DisposableEffect(lifecycle) {
        val seen = LifecycleEventObserver { _, _ -> front = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        lifecycle.addObserver(seen)
        onDispose { lifecycle.removeObserver(seen) }
    }
    LaunchedEffect(host, showing, front) { host.renderer.visible = showing && front }
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private fun size(st: SurfaceTexture, w: Int, h: Int): Pair<Int, Int> {
                        // more pixels than this cost battery and show nothing more
                        val k = min(1f, MAX_SIDE / max(w, h))
                        return ((w * k).toInt() to (h * k).toInt()).also { st.setDefaultBufferSize(it.first, it.second) }
                    }
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = size(st, w, h).let { host.renderer.start(st, it.first, it.second) }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = size(st, w, h).let { host.renderer.resize(it.first, it.second) }
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { host.renderer.stop(); return true }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        },
        modifier = Modifier.fillMaxSize().alpha(if (showing) 1f else 0f),
    )
}

private const val MAX_SIDE = 2400f

/** Registers this element as a pane of glass for the scene to draw. */
@Composable
internal fun Modifier.sceneGlass(radius: Dp): Modifier {
    val host = LocalScene.current ?: return this
    val section = LocalSection.current
    val r = with(LocalDensity.current) { radius.toPx() }
    val key = remember { Any() }
    DisposableEffect(host) { onDispose { host.panels.remove(key); host.panelsChanged() } }
    return onGloballyPositioned { c ->
        val b = c.boundsInRoot()                     // only the part a scrolling page shows
        host.panels[key] = { if (b.height < 2) null else GlassRect(b.left, b.top, b.width, b.height, r, if (section < 0) 1f else host.shown(section)) }
        host.panelsChanged()
    }
}
