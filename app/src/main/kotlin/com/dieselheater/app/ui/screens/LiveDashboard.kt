package com.dieselheater.app.ui.screens

import com.dieselheater.app.ui.components.CapText
import com.dieselheater.app.ui.components.FitGrid
import com.dieselheater.app.ui.hasExchanger
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.DialMath
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.components.Panel
import com.dieselheater.app.ui.components.PhaseTracker
import com.dieselheater.app.ui.components.ProgramCard
import com.dieselheater.app.ui.components.ReadingTile
import com.dieselheater.app.ui.controllable
import com.dieselheater.app.ui.int
import com.dieselheater.app.ui.scene.Camera
import com.dieselheater.app.ui.scene.LocalScene
import com.dieselheater.app.ui.scene.LocalSection
import com.dieselheater.app.ui.scene.PARTS
import com.dieselheater.app.ui.scene.SOOT_MARK
import com.dieselheater.app.ui.scene.Spot
import com.dieselheater.app.ui.scene.TANK_FOOT
import com.dieselheater.app.ui.scene.TANK_MARK
import com.dieselheater.app.ui.theme.HeaterTokens
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextLayoutResult
import com.dieselheater.app.ui.scene.SceneHost
import com.dieselheater.app.ui.scene.estimateSpot
import com.dieselheater.app.ui.scene.heaterParts
import com.dieselheater.app.ui.scene.partWords
import com.dieselheater.app.ui.scene.pumpSpot
import com.dieselheater.app.ui.scene.sectionAt
import com.dieselheater.app.ui.scene.stageStop
import com.dieselheater.app.ui.stale
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.alerts.exchangerTemp
import com.dieselheater.core.controller.Snapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val SECTIONS = 4
private val LABEL_ROOM = 170.dp
private val SectionNames = listOf("Heater", "Fuel", "Soot", "Last 15 minutes")

/** Where things are in the window (px), and the view of the heater that follows from it and from the scroll position. */
@Stable
private class LiveLayout(val scroll: ScrollState, val twoPane: Boolean) {
    var window by mutableStateOf(Size.Zero)
    /** The part of the window the heater is shown in. */
    var stage by mutableStateOf(Rect.Zero)
    /** The scrolling column's height. */
    var viewport by mutableFloatStateOf(0f)
    /** One pane: top of the free space, below the messages. */
    var clear by mutableFloatStateOf(0f)
    val heights = mutableStateListOf(0f, 0f, 0f, 0f)
    /** One pane: how far down its section the free space of each ends. Two panes: each section's own top in the column. */
    val marks = mutableStateListOf(0f, 0f, 0f, 0f)

    val tops: FloatArray by derivedStateOf {
        if (!twoPane) FloatArray(SECTIONS) { i -> (0 until i).sumOf { heights[it].toDouble() }.toFloat() }
        else FloatArray(SECTIONS) { i ->
            val most = scroll.maxValue * i / 3f
            if (i == 0 || scroll.maxValue == Int.MAX_VALUE) 0f else (marks[i] + heights[i] / 2 - viewport / 2).coerceIn(min(most, scroll.maxValue * (i - 1) / 3f), most)
        }
    }
    /** Where the page last rested, or is gliding to (scroll px): a swipe counts from there. */
    var from = 0f
    val extras: FloatArray by derivedStateOf { FloatArray(SECTIONS) { if (twoPane) 0f else max(0f, heights[it] - viewport) } }
    /** Where a swipe takes each section to, and how far it then scrolls inside itself: side by side, from the card's own top, so none of it is passed over. */
    val stops: FloatArray by derivedStateOf { if (!twoPane) tops else FloatArray(SECTIONS) { if (it == 0) 0f else marks[it].coerceIn(0f, scroll.maxValue.toFloat()) } }
    val inside: FloatArray by derivedStateOf {
        if (!twoPane) extras else FloatArray(SECTIONS) { max(0f, (marks[it] + heights[it] - viewport).coerceAtMost(scroll.maxValue.toFloat()) - stops[it]) }
    }
    val at: Float by derivedStateOf { sectionAt(scroll.value.toFloat(), tops, extras) }

    /** How far the first section, taller than the screen, has scrolled inside itself (px). */
    val lift: Float get() = if (twoPane) 0f else min(scroll.value.toFloat(), extras[0])

    fun camera(host: SceneHost): Camera? {
        if (window == Size.Zero || stage.isEmpty || (!twoPane && heights[0] == 0f)) return null
        val top = stage.top + if (twoPane) 0f else clear
        val bottoms = FloatArray(SECTIONS) { if (twoPane) stage.bottom else stage.top + marks[it] }
        val narrow = stage.width / window.height < 1.1f
        return Camera.frame(at, host.yaw, host.pitch, stage.left, stage.right, top, bottoms, window.width, window.height, narrow, lift)
    }

    /** Where a point on the heater is in the picture (px). */
    fun point(cam: Camera, p: FloatArray) = cam.project(p).let { Offset(it[0] - stage.left, it[1] - stage.top) }

    /** Whether the picture has room for its labels (px). Without them the readings card takes the values over; that only makes the card taller, so it settles. */
    fun labelled(room: Float): Boolean = if (twoPane) stage.isEmpty || stage.height >= room else marks[0] == 0f || marks[0] - clear >= room

    /** A section fades as the next one takes over; side by side they all stay. */
    fun shown(i: Int): Float = if (twoPane) 1f else max(0f, 1 - abs(at - i) * 2.4f)
}

/**
 * The Heater tab with the live cutaway: the heater itself fills the screen and the controls lie over it as glass. Scrolling moves the
 * camera from the heater to the tank, into the burner for the soot, and back out for the last 15 minutes; a sideways drag turns it.
 * Wide windows ([twoPane]) keep the heater on the left and the controls on the right.
 */
@Composable
fun LiveDashboard(vm: HeaterViewModel, twoPane: Boolean) {
    val snap by vm.snapshot.collectAsState()
    if (snap.state == null) return
    val host = LocalScene.current ?: return
    val density = LocalDensity.current.density
    val scroll = rememberScrollState()
    val lay = remember(twoPane) { LiveLayout(scroll, twoPane) }
    ShowScene(host, snap)
    DisposableEffect(lay) {
        host.shown = lay::shown
        host.headed = true
        onDispose {
            host.shown = { 1f }
            host.headed = false
        }
    }
    LaunchedEffect(lay) {
        snapshotFlow { lay.camera(host) to lay.at }.collect { (cam, at) -> cam?.let { host.look(it, at, lay.window.width, lay.window.height, density) } }
    }
    val measured = Modifier.onGloballyPositioned { lay.window = Size(it.findRootCoordinates().size.width.toFloat(), it.findRootCoordinates().size.height.toFloat()) }

    Column(Modifier.fillMaxSize().then(measured).testTag(if (twoPane) "dashboard_two_pane" else "dashboard_one_pane")) {
        DashboardHeader(vm, snap)
        if (twoPane) {
            Banners(snap, vm)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.weight(1f).fillMaxHeight().padding(bottom = 10.dp)) {
                    Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { lay.stage = it.boundsInRoot() }.turns(host, density).describesPicture(snap)) {
                        PartLabels(host, snap, lay)
                    }
                    StatusLine(snap)
                    PhaseTracker(snap.state?.phase, Modifier.alpha(if (snap.controllable) 1f else 0.55f))
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                  val short = isShort(maxHeight)
                  Column(
                    Modifier.fillMaxSize().onGloballyPositioned { lay.viewport = it.size.height.toFloat() }
                        .testTag("live_scroll").verticalScroll(scroll, flingBehavior = rememberStageFling(lay)).padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (i in 0 until SECTIONS) Column(
                        Modifier.fillMaxWidth().onGloballyPositioned {
                            lay.marks[i] = (it.parentLayoutCoordinates?.localPositionOf(it, Offset.Zero)?.y ?: 0f)
                            lay.heights[i] = it.size.height.toFloat()
                        },
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) { SectionCards(i, vm, snap, lay, short) }
                  }
                }
            }
        } else {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { lay.stage = it.boundsInRoot(); lay.viewport = it.size.height.toFloat() }) {
                val page = maxHeight
                val short = isShort(page)
                Column(Modifier.fillMaxSize().testTag("live_scroll").verticalScroll(scroll, flingBehavior = rememberStageFling(lay))) {
                    for (i in 0 until SECTIONS) CompositionLocalProvider(LocalSection provides i) {
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = page).onGloballyPositioned { lay.heights[i] = it.size.height.toFloat() }
                                .graphicsLayer { alpha = lay.shown(i) },
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                if (i == 0) Box(Modifier.onGloballyPositioned { lay.clear = it.size.height.toFloat() }) { Banners(snap, vm) }
                                Spacer(Modifier.fillMaxWidth().height(210.dp).turns(host, density).then(if (i == 0) Modifier.describesPicture(snap) else Modifier))
                            }
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 10.dp)
                                    .onGloballyPositioned { lay.marks[i] = it.parentLayoutCoordinates?.localPositionOf(it, Offset.Zero)?.y ?: 0f },
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (i == 0) {
                                    StatusLine(snap)
                                    PhaseTracker(snap.state?.phase, Modifier.alpha(if (snap.controllable) 1f else 0.55f))
                                }
                                SectionCards(i, vm, snap, lay, short)
                            }
                        }
                    }
                }
                PartLabels(host, snap, lay)
                SectionDots(lay, Modifier.align(Alignment.TopEnd))
                Settle(lay)
            }
        }
    }
}

/** On a short screen the extra readings wait below the controls, so Start and Stop stay in view. */
@Composable
private fun isShort(height: Dp): Boolean = height / LocalDensity.current.fontScale < 560.dp

/** What each section holds: the readings and controls, the tank, the soot, and the last 15 minutes. */
@Composable
private fun SectionCards(i: Int, vm: HeaterViewModel, snap: Snapshot, lay: LiveLayout, short: Boolean) {
    val cfg by vm.config.collectAsState()
    when (i) {
        0 -> {
            val density = LocalDensity.current
            val room = with(density) { LABEL_ROOM.toPx() }
            val labelled by remember(lay, room) { derivedStateOf { lay.labelled(room) } }
            CoreReadings(snap, labelled, extras = !short)
            ActionButtons(vm, snap, turboMinutes = cfg.int("turbo_minutes", 30), burnMinutes = cfg.int("burn_off_minutes", 10))
            programCardModel(snap)?.let { ProgramCard(it.status, connected = snap.link == "connected", cooling = it.cooling, phase = snap.state?.phase, mode = snap.state?.mode) }
            ModeSection(vm, snap)
            if (short && hasExtras(snap, labelled)) Panel(Modifier.fillMaxWidth()) { ExtraReadings(snap, labelled, small = true) }
        }
        1 -> FuelCard(vm, snap)
        2 -> SootCard(vm, snap)
        else -> RoomTrend(vm, snap)
    }
}

@Composable
private fun StatusLine(snap: Snapshot) {
    val t = LocalHeaterTokens.current
    val status = statusText(snap)
    if (status.isNotEmpty()) Text(
        status, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textAlign = TextAlign.Center),
    )
}

/** The room temperature, large, with the three readings people check most, then all the others. */
@Composable
private fun CoreReadings(snap: Snapshot, labelled: Boolean, extras: Boolean) {
    val t = LocalHeaterTokens.current
    val s = snap.state ?: return
    val unit = snap.shown.tempUnit
    val stale = snap.stale || snap.link == "reconnecting"
    val room = s.cabinTemp?.let { DialMath.formatTemp(it, unit) }
    val roomTile: @Composable (Modifier) -> Unit = { m ->
        Column(m.semantics(mergeDescendants = true) { contentDescription = "Room temperature ${room ?: "unknown"}°${if (stale) ", stale reading" else ""}" }) {
            Text("Room", style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 11.sp))
            Text(
                (room ?: "--") + "°", maxLines = 1, softWrap = false,
                style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 38.sp, fontFeatureSettings = "tnum", letterSpacing = (-1).sp),
            )
        }
    }
    val tiles: @Composable () -> Unit = {
        if (snap.hasExchanger) ReadingTile("Exchanger", s.exchangerTemp?.let { DialMath.formatTemp(it, unit) + "°" } ?: "--", stale, plain = true)
        ReadingTile("Supply", formatSupply(s.voltage, snap.family), stale, warn = lowSupply(snap), plain = true)
        snap.usage?.takeIf { it.tracking }?.let { u ->
            ReadingTile("Fuel est.", snap.shown.volume(u.fuelLeftL), stale, warn = u.low, plain = true)
        }
    }
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          BoxWithConstraints {
            // side by side where they fit at this text size, else the room on a line of its own
            if (maxWidth / LocalDensity.current.fontScale >= 300.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    roomTile(Modifier.weight(1.35f))
                    FitGrid(listOf(3, 2), Modifier.weight(3f)) { tiles() }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    roomTile(Modifier)
                    FitGrid(listOf(3, 2, 1), Modifier.fillMaxWidth()) { tiles() }
                }
            }
          }
          if (extras && hasExtras(snap, labelled)) {
              HorizontalDivider(color = t.muted.copy(alpha = 0.25f))
              ExtraReadings(snap, labelled, small = true)
          }
        }
    }
}

/** Keeps the live picture up while this is on screen, showing what [snap] says. */
@Composable
internal fun ShowScene(host: SceneHost, snap: Snapshot?) {
    DisposableEffect(host) {
        host.enter()
        onDispose { host.leave() }
    }
    LaunchedEffect(host, snap) { host.show(snap) }
}

/** A sideways drag turns the heater; an up or down swipe still scrolls. */
internal fun Modifier.turns(host: SceneHost, density: Float): Modifier = pointerInput(host) {
    detectHorizontalDragGestures { change, dx -> change.consume(); host.turn(dx, density) }
}

/** The picture in words, on its own patch of the screen: over the whole page it would hide the controls from a screen reader. */
private fun Modifier.describesPicture(snap: Snapshot): Modifier = semantics {
    contentDescription = "Live picture of the heater. " + partWords(snap.state, heaterParts(snap.state), snap.shown.tempUnit).filterKeys { it != "Exchanger" || snap.hasExchanger }.entries.joinToString { "${it.key} ${it.value.lowercase()}" } +
        snap.shown.fuelTag(snap.usage)?.let { ", fuel $it" }.orEmpty() + snap.shown.sootTag(snap.usage)?.let { ", soot $it" }.orEmpty()
}

/** What each part is doing, written beside it. Not shown away from the first section or where there is no room for the words. */
@Composable
private fun PartLabels(host: SceneHost, snap: Snapshot, lay: LiveLayout) = CapText(1.3f) {        // more would run into each other
    val t = LocalHeaterTokens.current
    val s = snap.state
    val words = remember(s, snap.shown) { partWords(s, heaterParts(s), snap.shown.tempUnit) }
    val measurer = rememberTextMeasurer()
    val name = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 10.sp)
    val value = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 11.sp)
    val anchors = remember(snap.hasExchanger) { PARTS.filterKeys { it != "Exchanger" || snap.hasExchanger } }
    val texts = remember(words, t, anchors) { anchors.keys.map { measurer.measure(it, name) to measurer.measure(words.getValue(it), value) } }
    val fuel = snap.shown.fuelTag(snap.usage)
    val soot = snap.shown.sootTag(snap.usage)
    val marks = remember(fuel, soot, t) {
        listOf(Triple("Fuel (est.)", fuel, TANK_MARK), Triple("Soot (est.)", soot, SOOT_MARK)).map { (n, v, p) -> v?.let { Triple(measurer.measure(n, name), measurer.measure(it, value), p) } }
    }
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        lay.camera(host)?.let { cam ->
            marks.forEachIndexed { i, mark -> if (mark != null) estimate(mark.first, mark.second, cam, lay, mark.third, section = i + 1, above = i == 0, t) }
        }
        val a = max(0f, 1 - lay.at * 3)
        val cam = lay.camera(host) ?: return@Canvas
        if (a == 0f || !lay.labelled(LABEL_ROOM.toPx())) return@Canvas
        val pts = anchors.values.map { lay.point(cam, it) }
        val end = if (lay.twoPane) size.height else lay.marks[0] - lay.lift
        var taken = 0f                                // right edge of the label before
        val row = max(pts.dropLast(1).minOf { it.y } - 14.dp.toPx(), (if (lay.twoPane) 0f else lay.clear - lay.lift) + 34.dp.toPx())
        pts.forEachIndexed { i, p ->
            val (n, v) = texts[i]
            val w = max(n.size.width, v.size.width).toFloat()
            if (i == pts.lastIndex) {
                val others = marks.mapIndexedNotNull { m, mark -> mark?.let { estimateSpot(it.first, it.second, cam, lay, it.third, section = m + 1, above = m == 0)?.box } }
                val box = pumpSpot(p, room(n, v), Rect(0f, if (lay.twoPane) 0f else lay.clear - lay.lift, size.width, end), others, density)
                val under = box.top > p.y
                // beside the pump it is over the drawing: on its own ground, like the estimates
                if (!under) drawRoundRect(t.menu, box.topLeft, box.size, CornerRadius(8.dp.toPx()), alpha = a * 0.78f)
                drawLine(t.muted, Offset(p.x.coerceIn(box.left, box.right), p.y.coerceIn(box.top, box.bottom)), p, 1.dp.toPx(), alpha = a * 0.7f)
                drawCircle(t.text, 2.dp.toPx(), p, alpha = a)
                words(n, v, box, a)
                return@forEachIndexed
            }
            val x = max(p.x, taken + 7.dp.toPx() + w / 2).coerceAtMost(size.width - w / 2 - 6.dp.toPx()).coerceAtLeast(w / 2 + 6.dp.toPx())
            taken = x + w / 2
            val y = row - n.size.height - v.size.height
            drawLine(t.muted, Offset(x, row + 2.dp.toPx()), p, 1.dp.toPx(), alpha = a * 0.7f)
            drawCircle(t.text, 2.dp.toPx(), p, alpha = a)
            drawText(n, topLeft = Offset(x - n.size.width / 2f, y), alpha = a)
            drawText(v, topLeft = Offset(x - v.size.width / 2f, y + n.size.height), alpha = a)
        }
    }
}

/**
 * An estimate beside its part: in the first section if there is room for labels, and in the part's own [section]. Where the tank
 * runs off the side of a narrow screen its label goes underneath, clear of the section dots.
 */
private fun DrawScope.estimate(
    name: TextLayoutResult, value: TextLayoutResult, cam: Camera, lay: LiveLayout, at: FloatArray, section: Int, above: Boolean, t: HeaterTokens,
) {
    val first = if (lay.labelled(LABEL_ROOM.toPx())) 1 - lay.at * 3 else 0f
    val a = max(first, 1 - abs(lay.at - section) * 3)
    if (a <= 0f) return
    val spot = estimateSpot(name, value, cam, lay, at, section, above) ?: return
    val box = spot.box
    val x = box.center.x
    // on its own ground: the fuel line and the fins run behind these two
    drawRoundRect(t.menu, box.topLeft, box.size, CornerRadius(8.dp.toPx()), alpha = a * 0.78f)
    if (!spot.cut) drawLine(t.muted, Offset(x, if (above) box.bottom else box.top), spot.point, 1.dp.toPx(), alpha = a * 0.7f)
    if (!spot.cut) drawCircle(t.text, 2.dp.toPx(), spot.point, alpha = a)
    words(name, value, box, a)
}

private fun DrawScope.estimateSpot(name: TextLayoutResult, value: TextLayoutResult, cam: Camera, lay: LiveLayout, at: FloatArray, section: Int, above: Boolean): Spot? {
    val end = if (lay.twoPane) size.height else lay.marks[if (lay.at < 0.5f) 0 else section] - if (lay.at < 0.5f) lay.lift else 0f
    return estimateSpot(lay.point(cam, at), lay.point(cam, TANK_FOOT), above, room(name, value), size.width, end, density)
}

private fun room(name: TextLayoutResult, value: TextLayoutResult) = Size(max(name.size.width, value.size.width).toFloat(), (name.size.height + value.size.height).toFloat())

/** A name over its value, in the middle of [box]. */
private fun DrawScope.words(name: TextLayoutResult, value: TextLayoutResult, box: Rect, alpha: Float) {
    val y = box.top + 2.dp.toPx()
    drawText(name, topLeft = Offset(box.center.x - name.size.width / 2f, y), alpha = alpha)
    drawText(value, topLeft = Offset(box.center.x - value.size.width / 2f, y + name.size.height), alpha = alpha)
}

/** Where you are in the page, and a tap to go elsewhere. */
@Composable
private fun SectionDots(lay: LiveLayout, modifier: Modifier) {
    val t = LocalHeaterTokens.current
    val scope = rememberCoroutineScope()
    Column(modifier.padding(top = 40.dp)) {
        SectionNames.forEachIndexed { i, name ->
            Box(
                Modifier.size(width = 32.dp, height = 36.dp).testTag("section_$i").semantics { contentDescription = "Show $name" }
                    .clickable(role = Role.Button) { scope.launch { lay.scroll.animateScrollTo(lay.tops[i].roundToInt()) } },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.width(6.dp).fillMaxHeight()) {
                    val on = max(0f, 1 - abs(lay.at - i))
                    drawCircle(t.muted, 2.5.dp.toPx())
                    drawCircle(t.accent, 4.dp.toPx() * on)
                }
            }
        }
    }
}

/** One swipe moves one section, quickly and smoothly ([stageStop]). */
@Composable
private fun rememberStageFling(lay: LiveLayout): FlingBehavior {
    val slop = with(LocalDensity.current) { 32.dp.toPx() }
    val moving = lay.scroll.isScrollInProgress
    LaunchedEffect(lay, moving) {
        if (!moving) {
            delay(80)                                   // not the moment between a drag and its glide
            lay.from = lay.scroll.value.toFloat()
        }
    }
    return remember(lay, slop) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                val now = lay.scroll.value.toFloat()
                val to = stageStop(lay.from, now, initialVelocity, lay.stops, lay.inside, slop, lay.viewport)
                lay.from = to                           // a swipe that catches this glide goes on from where it was heading
                var last = now
                animate(now, to, initialVelocity, spring(stiffness = 260f, visibilityThreshold = 0.5f)) { value, _ ->
                    last += scrollBy(value - last)
                }
                return 0f
            }
        }
    }
}

/** When a scroll ends between two sections, go on to the nearer one: half a view of each shows neither. */
@Composable
private fun Settle(lay: LiveLayout) {
    val moving = lay.scroll.isScrollInProgress
    LaunchedEffect(moving) {
        val near = lay.at.roundToInt()
        if (!moving && abs(lay.at - near) > 0.02f) {
            val to = if (lay.at > near) lay.tops[near] + max(0f, lay.heights[near] - lay.viewport) else lay.tops[near]
            lay.scroll.animateScrollTo(to.roundToInt())
        }
    }
}

/** A clear space the heater is shown in, for screens that only want the picture. */
@Composable
internal fun HeaterWindow(host: SceneHost, modifier: Modifier) {
    val density = LocalDensity.current.density
    var box by remember { mutableStateOf(Rect.Zero) }
    var window by remember { mutableStateOf(Size.Zero) }
    ShowScene(host, null)
    LaunchedEffect(host) {
        snapshotFlow {
            if (box.isEmpty) null
            else Camera.frame(0f, host.yaw, host.pitch, box.left, box.right, box.top, FloatArray(SECTIONS) { box.bottom }, window.width, window.height, narrow = true)
        }.collect { cam -> cam?.let { host.look(it, 0f, window.width, window.height, density) } }
    }
    Spacer(
        modifier.turns(host, density).onGloballyPositioned {
            val root = it.findRootCoordinates().size
            window = Size(root.width.toFloat(), root.height.toFloat())
            box = Rect(it.positionInRoot(), Size(it.size.width.toFloat(), it.size.height.toFloat()))
        },
    )
}
