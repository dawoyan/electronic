package com.dawoyan.roomik.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dawoyan.roomik.AppViewModel
import com.dawoyan.roomik.R
import com.dawoyan.roomik.core.CableTags
import com.dawoyan.roomik.core.Geo
import com.dawoyan.roomik.core.OpeningKind
import com.dawoyan.roomik.core.Plan
import com.dawoyan.roomik.core.PointKind
import com.dawoyan.roomik.core.Rooms
import com.dawoyan.roomik.core.WallView
import androidx.compose.runtime.LaunchedEffect
import com.dawoyan.roomik.core.sizeOrDefault
import kotlin.math.abs
import kotlin.math.roundToInt

/** The name of what the face looks into: the room on that side, or outside. */
@Composable
fun faceSideName(plan: Plan, f: WallView.Face): String {
    val lang = language()
    val q = f.at(f.length / 2) + f.toViewer * (f.thickness / 2.0 + 250.0)
    val room = Rooms.detect(plan).firstOrNull { Geo.inside(q, it.polygon) }
    return room?.let { r -> r.info?.name?.takeIf { it.isNotBlank() } ?: r.info?.type?.label(lang) ?: (stringResource(R.string.wv_room) + " " + num(r.area, 1) + " " + stringResource(R.string.m2)) }
        ?: stringResource(R.string.wv_outside)
}

/**
 * The walls [walls] (a side of a room) seen straight on from the side [n0] points to: its doors and windows, the devices on it and the cables and pipes running
 * over it, each cable with its tag (the same as on the plan and in the printed schema). A device dragged moves up or
 * down (its height), or along the wall; the cables follow.
 */
@Composable
fun WallViewDialog(vm: AppViewModel, walls: List<Int>, n0: com.dawoyan.roomik.core.P, at: com.dawoyan.roomik.core.P, onDismiss: () -> Unit) {
    var side by remember(walls) { mutableStateOf(n0) }
    var picked by remember(walls) { mutableStateOf<Int?>(null) }
    /** A cable tapped: drawn opened up into its wires (L, N, PE). */
    var opened by remember(walls) { mutableStateOf<Int?>(null) }
    // two fingers zoom (pinch) and move the view; one finger on empty space moves it too
    var zoom by remember(walls, side) { mutableStateOf(1f) }
    var pan by remember(walls, side) { mutableStateOf(Offset.Zero) }
    val plan = vm.plan ?: return
    val root = vm.root ?: return
    val face = WallView.pieceAt(plan, walls, side, at) ?: run { onDismiss(); return }
    val view = remember(plan, side) { WallView.build(plan, face) }
    val tags = remember(root, vm.floor) { CableTags.of(root, vm.floor) }
    val tm = rememberTextMeasurer()
    val accent = MaterialTheme.colorScheme.primary
    val from = faceSideName(plan, face)
    val cmUnit = stringResource(R.string.cm)
    // names of the things standing at the wall (a cabinet, a radiator…)
    val thingNames = view.shapes.filter { it.part == WallView.Part.THING }.map { it.name }.distinct().associateWith { itemName(it) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            // kept clear of the phone's navigation bar, so the bottom panel is all in view
            Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.wv_title, num(face.length / 1000, 2)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(stringResource(R.string.wv_from, from), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    if (zoom != 1f || pan != Offset.Zero) TextButton(onClick = { zoom = 1f; pan = Offset.Zero }) { Text("⤢", fontSize = 20.sp) }
                    // cable labels on the wall shown or hidden (kept for the next wall)
                    androidx.compose.material3.FilledTonalIconToggleButton(checked = wallLabels.value, onCheckedChange = { wallLabels.value = it }) {
                        Text("🏷", fontSize = 18.sp, modifier = Modifier.alpha(if (wallLabels.value) 1f else 0.4f))
                    }
                    OutlinedButton(onClick = { side = side * -1.0; picked = null }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)) {
                        Text(stringResource(R.string.wv_other_side), maxLines = 1) }
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 20.sp) }
                }
                Canvas(Modifier.fillMaxWidth().weight(1f).background(Color(0xFFF7F5F0)).clipToBounds().pointerInput(side) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        // the latest plan and face: the gesture handler lives on while the plan changes under it
                        val plan = vm.plan ?: return@awaitEachGesture
                        val face = WallView.pieceAt(plan, walls, side, at) ?: return@awaitEachGesture
                        val view = WallView.build(plan, face)
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        val fr = frame(w, h, face, density, zoom, pan)
                        // the device nearest the finger, on this face (those behind the wall are not moved from here)
                        val hitR = 30.dp.toPx()
                        val hit = view.devices.filter { !it.behind && !it.free }.minByOrNull { (fr.at(it.u, it.z) - down.position).getDistance() }
                            ?.takeIf { (fr.at(it.u, it.z) - down.position).getDistance() <= hitR }
                        if (hit != null) picked = hit.point.id
                        val before = plan
                        var axis = 0 // 0 not yet, 1 up/down, 2 along
                        var total = Offset.Zero
                        var after = before
                        var multi = false
                        var moved = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                // pinch: zoom round the fingers' middle, and follow it
                                multi = true
                                val c = Offset(pressed.map { it.position.x }.average().toFloat(), pressed.map { it.position.y }.average().toFloat())
                                val c0 = Offset(pressed.map { it.previousPosition.x }.average().toFloat(), pressed.map { it.previousPosition.y }.average().toFloat())
                                val d = pressed.map { (it.position - c).getDistance() }.average().toFloat()
                                val d0 = pressed.map { (it.previousPosition - c0).getDistance() }.average().toFloat()
                                val z1 = (zoom * (if (d0 > 1f) d / d0 else 1f)).coerceIn(1f, 10f)
                                val mid = Offset(w / 2, h / 2)
                                val b = mid + (c0 - mid - pan) / zoom
                                pan = c - mid - (b - mid) * z1
                                zoom = z1
                                pressed.forEach { it.consume() }
                                continue
                            }
                            if (multi) continue
                            val ch = pressed.first()
                            val delta = ch.positionChange()
                            total += delta
                            ch.consume()
                            if (total.getDistance() > viewConfiguration.touchSlop) moved = true
                            if (hit == null) { if (moved) pan += delta; continue }
                            if (axis == 0 && moved) axis = if (abs(total.y) >= abs(total.x)) 1 else 2
                            if (axis == 1) {
                                val k = frame(size.width.toFloat(), size.height.toFloat(), face, density, zoom, pan).k
                                val z = ((hit.z - total.y / k) / 10.0).roundToInt() * 10
                                after = WallView.setHeight(before, face, hit.point.id, z)
                                vm.preview(after)
                            } else if (axis == 2) {
                                val k = frame(size.width.toFloat(), size.height.toFloat(), face, density, zoom, pan).k
                                val u = ((hit.u + total.x / k) / 10.0).roundToInt() * 10.0
                                after = WallView.slide(before, face, hit.point.id, u)
                                vm.preview(after)
                            }
                        }
                        if (hit == null && !moved && !multi) {
                            // a tap on a cable opens it up into its wires (again: closes it); elsewhere nothing is picked
                            val near = view.cables.filter { !it.stub && !it.behind }.minByOrNull { r -> segDist(down.position, fr.at(r.u0, r.z0), fr.at(r.u1, r.z1)) }
                                ?.takeIf { r -> segDist(down.position, fr.at(r.u0, r.z0), fr.at(r.u1, r.z1)) <= 20.dp.toPx() }
                            opened = near?.id?.takeIf { it != opened }
                            picked = null
                        }
                        if (after !== before) vm.commit(after, before, tidy = false)
                    }
                }) {
                    val fr = frame(size.width, size.height, face, density, zoom, pan)
                    drawWallView(this, plan, fr, view, tags, picked, accent, tm, opened, wallLabels.value, thingNames, cmUnit)
                }
                // the picked device: its height and place typed in cm, then the same settings as on the plan
                val pd = picked?.let { id -> view.devices.firstOrNull { it.point.id == id } }
                if (pd != null) Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CmField(stringResource(R.string.wv_height_cm), pd.z, pd.point.id, Modifier.weight(1f)) { mm ->
                            vm.commit(WallView.setHeight(plan, face, pd.point.id, mm.roundToInt()), plan, tidy = false) }
                        if (!pd.free) CmField(stringResource(R.string.wv_along_cm), pd.u, pd.point.id, Modifier.weight(1f)) { mm ->
                            vm.commit(WallView.slide(plan, face, pd.point.id, mm), plan, tidy = false) }
                    }
                    // a socket with a ground contact (3 wires) or without (2), right here
                    if (pd.point.kind == PointKind.SOCKET) androidx.compose.material3.FilterChip(pd.point.earth,
                        onClick = { vm.commit(com.dawoyan.roomik.core.PlanOps.setEarth(plan, pd.point.id, !pd.point.earth), plan) },
                        label = { Text("⏚ " + stringResource(R.string.earth) + if (pd.point.earth) " · L N PE" else " · L N") }, modifier = Modifier.padding(start = 12.dp))
                    val panelEd = remember { EditorState().apply { category = Tool.ELECTRIC; tool = Tool.SELECT; selectOnly = Tool.ELECTRIC; browse = true } }
                    panelEd.sel = Sel.PointSel(pd.point.id)
                    val rooms = remember(plan) { Rooms.detect(plan) }
                    SelectionPanel(vm, panelEd, plan, rooms)
                    // deleted (or something else picked) in the panel: nothing picked here either
                    LaunchedEffect(panelEd.sel) { if ((panelEd.sel as? Sel.PointSel)?.id != pd.point.id) picked = null }
                } else Column(Modifier.fillMaxWidth().height(200.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(stringResource(if (WallView.hasAnything(view)) R.string.wv_hint else R.string.wv_empty), style = MaterialTheme.typography.bodySmall)
                    // the cables on this face, by tag
                    // with a device picked only its own cables, else all on this face
                    val onFace = view.cables.filter { !it.behind }.map { it.id }.distinct()
                    for (rid in onFace) {
                        val r = plan.routes.firstOrNull { it.id == rid } ?: continue
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tags[rid] ?: "?", Modifier.background(cableColor(r), MaterialTheme.shapes.small).padding(horizontal = 4.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Spacer(Modifier.width(6.dp))
                            Text("${r.cores}×${mm2Text(r.mm2)} mm²" + r.label.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty() +
                                " · " + num(com.dawoyan.roomik.core.Cables.length(plan, r) / 1000, 1) + " " + stringResource(R.string.m), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    // and the pipes, by colour
                    for (pid in view.pipes.filter { !it.behind }.map { it.id }.distinct()) {
                        val pp = plan.pipes.firstOrNull { it.id == pid } ?: continue
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("●", color = Color(0xFF000000 or pp.system.color.toLong()), fontSize = 22.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(systemName(pp.system) + " · Ø" + pp.sizeOrDefault() + " · h" + cm(pp.height.toDouble()), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text(stringResource(R.string.wv_legend), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

/** Cable labels on the wall view shown (the 🏷 button); kept while the app runs. */
private val wallLabels = androidx.compose.runtime.mutableStateOf(true)

fun cableColor(r: com.dawoyan.roomik.core.Route): Color = if (r.volts == 110) VOLT110 else mm2Color(r.mm2)

/** Where the face is drawn: [k] px per mm, the floor's left end at ([x0], [y0]). */
class WallFrame(val k: Float, val x0: Float, val y0: Float) {
    fun at(u: Double, z: Double) = Offset(x0 + (u * k).toFloat(), y0 - (z * k).toFloat())
}

private fun frame(w: Float, h: Float, f: WallView.Face, density: Float, zoom: Float = 1f, pan: Offset = Offset.Zero): WallFrame {
    val m = 44f * density
    val k = minOf((w - 2 * m) / f.length.toFloat(), (h - 2 * m) / f.height.toFloat())
    val x0 = (w - f.length.toFloat() * k) / 2
    val y0 = h - (h - f.height * k) / 2
    // zoomed round the middle of the view, then moved
    return WallFrame(k * zoom, w / 2 + (x0 - w / 2) * zoom + pan.x, h / 2 + (y0 - h / 2) * zoom + pan.y)
}

private fun drawWallView(ds: DrawScope, plan: Plan, fr: WallFrame, v: WallView.View, tags: Map<Int, String>, picked: Int?, accent: Color,
    tm: androidx.compose.ui.text.TextMeasurer, opened: Int? = null, labels: Boolean = true, thingNames: Map<String, String> = emptyMap(), unitCm: String = "cm") = with(ds) {
    val f = v.face
    val dp = density
    val ink = Color(0xFF3A3F4B)
    // the wall's face
    val tl = fr.at(0.0, f.height.toDouble()); val br = fr.at(f.length, 0.0)
    drawRect(Color(0xFFE9E4DA), tl, Size(br.x - tl.x, br.y - tl.y))
    drawRect(ink, tl, Size(br.x - tl.x, br.y - tl.y), style = Stroke(1.5f * dp))
    drawLine(ink, Offset(tl.x - 16 * dp, br.y), Offset(br.x + 16 * dp, br.y), 3f * dp)
    // heights every 50 cm on the left
    val small = TextStyle(fontSize = 9.sp, color = Color(0xFF6A707C))
    for (z in 0..f.height step 500) {
        val o = fr.at(0.0, z.toDouble())
        drawLine(Color(0x22000000), o, Offset(br.x, o.y), 1f)
        val t = tm.measure(cm(z.toDouble()), small)
        drawText(t, topLeft = Offset(o.x - t.size.width - 4 * dp, o.y - t.size.height / 2))
    }
    // its length under it
    val lt = tm.measure(cm(f.length) + " " + unitCm, small)
    drawText(lt, topLeft = Offset((tl.x + br.x - lt.size.width) / 2, br.y + 6 * dp))
    // doors and windows
    for (h in v.holes) {
        val a = fr.at(h.u0, h.z1); val b = fr.at(h.u1, h.z0)
        val fill = if (h.opening.kind == OpeningKind.WINDOW) Color(0xFFCFE6F5) else Color.White
        drawRect(fill, a, Size(b.x - a.x, b.y - a.y))
        drawRect(Color(0xFF8A6440), a, Size(b.x - a.x, b.y - a.y), style = Stroke(1.5f * dp))
    }
    // what stands at the wall: stairs with their steps, landings, pillars, things (furniture, radiators…)
    for (sh in v.shapes) {
        val pth = Path().apply { sh.outline.forEachIndexed { i, (u, z) -> val o = fr.at(u, z); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }; close() }
        val (fill, edge) = when (sh.part) {
            WallView.Part.STAIRS, WallView.Part.LANDING -> Color(0xE6D9C3A5) to Color(0xFF705030)
            WallView.Part.PILLAR -> Color(0xFFBFC3C9) to Color(0xFF5A5F69)
            WallView.Part.THING -> Color(0x33808890) to Color(0xFF6B6F78)
        }
        drawPath(pth, fill)
        drawPath(pth, edge, style = Stroke(1.5f * dp, pathEffect = if (sh.part == WallView.Part.THING) PathEffect.dashPathEffect(floatArrayOf(8f * dp, 5f * dp)) else null))
        if (sh.part == WallView.Part.THING) thingNames[sh.name]?.let { n ->
            val c = sh.outline.let { o -> fr.at(o.map { it.first }.average(), o.map { it.second }.average()) }
            val t = tm.measure(n, small)
            drawText(t, topLeft = Offset(c.x - t.size.width / 2, c.y - t.size.height / 2))
        }
    }
    // pipes, then cables; behind the wall faint and dashed
    val dash = PathEffect.dashPathEffect(floatArrayOf(8f * dp, 5f * dp))
    fun run(r: WallView.Run, c: Color, width: Float, lane: Int = 0, wires: List<Color>? = null, pe: Boolean = false) {
        // cables on top of one another drawn side by side, close together
        val horiz = abs(r.z1 - r.z0) < 1
        val step = WallView.laneStep(lane) * (if (wires != null) wires.size * WIRE + 1.5f else LANE) * dp
        val sh = if (horiz) Offset(0f, step) else Offset(step, 0f)
        val a = fr.at(r.u0, r.z0) + sh; val b = fr.at(r.u1, r.z1) + sh
        if (wires == null && pe && !r.stub) {
            // a cable with ground: its line in the size colour and a thin green-yellow one beside it
            val across = if (horiz) Offset(0f, 1f) else Offset(1f, 0f)
            val alpha = if (r.behind) 0.3f else 1f
            val o1 = across * (-0.9f * dp); val o2 = across * (1.6f * dp)
            if (!r.behind) drawLine(Color.White, a, b, 6f * dp)
            drawLine(c.copy(alpha = alpha), a + o1, b + o1, 2.6f * dp, pathEffect = if (r.behind) dash else null)
            drawLine(PE_GREEN.copy(alpha = alpha), a + o2, b + o2, 1.4f * dp, pathEffect = if (r.behind) dash else null)
            drawLine(Color(0xFFF2D21B).copy(alpha = alpha), a + o2, b + o2, 1.4f * dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * dp, 4f * dp)))
            return
        }
        if (wires != null && !r.stub) {
            // a cable as its wires in their colours: L red, N blue, PE green-yellow (L1 brown, L2 black, L3 grey for three phases)
            val across = if (horiz) Offset(0f, 1f) else Offset(1f, 0f)
            val alpha = if (r.behind) 0.3f else 1f
            drawLine(Color.White.copy(alpha = alpha), a, b, (wires.size * WIRE + 1.5f) * dp)
            wires.forEachIndexed { i, wc ->
                val o = across * ((i - (wires.size - 1) / 2f) * WIRE * dp)
                drawLine(wc.copy(alpha = alpha), a + o, b + o, WIRE * dp, pathEffect = if (r.behind) dash else null)
                // PE: yellow stripes over the green
                if (wc == PE_GREEN) drawLine(Color(0xFFF2D21B).copy(alpha = alpha), a + o, b + o, WIRE * dp,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * dp, 5f * dp)))
            }
            return
        }
        val col = if (r.behind) c.copy(alpha = 0.3f) else c
        if (r.stub) {
            // where it goes off into the room (or through the wall)
            drawCircle(Color.White, 7f * dp, a)
            drawCircle(col, 6f * dp, a, style = Stroke(2.5f * dp))
            drawCircle(col, 2.5f * dp, a)
        } else {
            // a white edge so a cable stands out on the wall
            if (!r.behind) drawLine(Color.White, a, b, width + 3f * dp, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(col, a, b, width, cap = androidx.compose.ui.graphics.StrokeCap.Round, pathEffect = if (r.behind) dash else null)
        }
    }
    val pipes = plan.pipes.associateBy { it.id }
    for (r in v.pipes) {
        val pp = pipes[r.id] ?: continue
        run(r, Color(0xFF000000 or pp.system.color.toLong()), maxOf(3f * dp, pp.sizeOrDefault() * fr.k))
    }
    val routes = plan.routes.associateBy { it.id }
    fun colorOf(id: Int) = routes[id]?.let { cableColor(it) } ?: Color(0xFFD0342C)
    val lanes = WallView.lanes(v.cables)
    // each cable one line (a thin red one without ground, red and green-yellow with it); the one tapped opened into its wires
    v.cables.forEachIndexed { i, r ->
        val rt = routes[r.id]
        run(r, colorOf(r.id), (if ((rt?.cores ?: 3) >= 3) 3f else 2.4f) * dp, lanes[i], rt?.takeIf { it.id == opened }?.let { wireColors(it.cores) }, (rt?.cores ?: 3) >= 3)
    }
    // a device picked: only its own cables are named
    val mine = picked?.let { id -> plan.routes.filter { it.from == id || it.to == id }.map { it.id }.toSet() }
    // devices
    for (d in v.devices) {
        val o = fr.at(d.u, d.z)
        val col = deviceColor(d.point.kind)
        val r = 9f * dp
        val alpha = if (d.behind) 0.3f else 1f
        if (d.point.id == picked) {
            drawCircle(accent.copy(alpha = 0.25f), r * 2.2f, o)
            // its height and distance from the left end
            val fl = fr.at(d.u, 0.0); val left = fr.at(0.0, d.z)
            drawLine(accent, fl, o, 1.5f * dp, pathEffect = dash)
            drawLine(accent, left, o, 1.5f * dp, pathEffect = dash)
            val st = TextStyle(fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
            plate(tm, "↕ " + cm(d.z), Offset(o.x + 14 * dp, (o.y + fl.y) / 2), st, accent)
            plate(tm, "↔ " + cm(d.u), Offset((left.x + o.x) / 2, o.y - 14 * dp), st, accent)
        }
        if (d.point.kind == PointKind.BOARD || d.point.kind == PointKind.LOW_CURRENT_BOARD) {
            val w = 300 * fr.k; val h = 400 * fr.k
            drawRect(col.copy(alpha = alpha), Offset(o.x - w / 2, o.y - h / 2), Size(w, h))
            drawRect(ink.copy(alpha = alpha), Offset(o.x - w / 2, o.y - h / 2), Size(w, h), style = Stroke(1.5f * dp))
        } else {
            drawCircle(col.copy(alpha = alpha), r, o)
            drawCircle(ink.copy(alpha = alpha), r, o, style = Stroke(1.5f * dp))
            if (d.point.kind == PointKind.SOCKET) { drawCircle(ink.copy(alpha = alpha), 1.8f * dp, Offset(o.x - 3.5f * dp, o.y)); drawCircle(ink.copy(alpha = alpha), 1.8f * dp, Offset(o.x + 3.5f * dp, o.y)) }
            if (d.point.kind == PointKind.SWITCH) drawLine(ink.copy(alpha = alpha), Offset(o.x - 3 * dp, o.y + 4 * dp), Offset(o.x + 3 * dp, o.y - 4 * dp), 1.5f * dp)
        }
        if (!d.behind && d.point.count > 1) {
            val t = tm.measure("×${d.point.count}", small)
            drawText(t, topLeft = Offset(o.x + r + 2 * dp, o.y - r - t.size.height / 2))
        }
    }
    // one tag per cable, on its longest piece on this face
    val st = TextStyle(fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
    if (labels) for ((id, rs) in v.cables.withIndex().filter { !it.value.behind && !it.value.stub && (mine == null || it.value.id in mine) }.groupBy { it.value.id }) {
        val (bi, best) = rs.maxBy { it.value.len }
        val step = WallView.laneStep(lanes[bi]) * (if (id == opened) (routes[id]?.cores ?: 3) * WIRE + 1.5f else LANE) * dp
        // tags of cables side by side staggered along the run, so they do not cover each other
        val t = (0.5 + WallView.laneStep(lanes[bi]) * 0.22).coerceIn(0.1, 0.9)
        val mid = fr.at(best.u0 + (best.u1 - best.u0) * t, best.z0 + (best.z1 - best.z0) * t) + (if (abs(best.z1 - best.z0) < 1) Offset(0f, step) else Offset(step, 0f))
        plate(tm, tags[id] ?: "?", mid, st, colorOf(id))
    }
}

fun deviceColor(kind: PointKind): Color = Color(when (kind) {
    PointKind.SOCKET -> 0xFFF08A24; PointKind.SWITCH -> 0xFF2F7FD6; PointKind.LAMP -> 0xFFFFD23F
    PointKind.APPLIANCE -> 0xFFC0392B; PointKind.BOARD -> 0xFF8D97A5; PointKind.LOW_CURRENT_BOARD -> 0xFF325A7A; PointKind.LOW_CURRENT_BOX -> 0xFF2E9E5B
    PointKind.RISER -> 0xFF8E6CC9; PointKind.JUNCTION -> 0xFFD0342C
})

private fun DrawScope.plate(tm: androidx.compose.ui.text.TextMeasurer, text: String, center: Offset, style: TextStyle, bg: Color) {
    val t = tm.measure(text, style)
    val pad = 3f * density
    drawRoundRect(bg, Offset(center.x - t.size.width / 2 - pad, center.y - t.size.height / 2 - pad / 2),
        Size(t.size.width + 2 * pad, t.size.height + pad), androidx.compose.ui.geometry.CornerRadius(4f * density))
    drawText(t, topLeft = Offset(center.x - t.size.width / 2, center.y - t.size.height / 2))
}

/** A number in centimetres, set when the keyboard's ✓ (Done) is pressed or the field is left. */
@Composable
private fun CmField(label: String, mm: Double, key: Int, modifier: Modifier, onSet: (Double) -> Unit) {
    var text by remember(key, mm) { mutableStateOf(cm(mm)) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun apply() { text.replace(',', '.').toDoubleOrNull()?.let { v -> if (Math.abs(v * 10 - mm) >= 1) onSet(v * 10) } }
    androidx.compose.material3.OutlinedTextField(
        value = text, onValueChange = { t -> text = t.filter { it.isDigit() || it == '.' || it == ',' } },
        label = { Text(label) }, singleLine = true, modifier = modifier.onFocusChanged { if (!it.isFocused) apply() },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal,
            imeAction = androidx.compose.ui.text.input.ImeAction.Done),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { apply(); keyboard?.hide() }),
    )
}

/** How far apart cables lying together are drawn, dp. */
private const val LANE = 6.5f

/** Distance from [p] to the segment [a]–[b], px. */
private fun segDist(p: Offset, a: Offset, b: Offset): Float {
    val ab = b - a; val l2 = ab.x * ab.x + ab.y * ab.y
    val t = if (l2 < 1e-3f) 0f else (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / l2).coerceIn(0f, 1f)
    return (p - (a + ab * t)).getDistance()
}

/** Width of one wire drawn in the wall view, dp. */
private const val WIRE = 2.6f
private val PE_GREEN = Color(0xFF2E9E44)

/** The wires of a cable of [cores] in their usual colours. */
fun wireColors(cores: Int): List<Color> {
    val l = Color(0xFFD0342C); val n = Color(0xFF2F6FD6)
    return when (cores) {
        1 -> listOf(l)
        2 -> listOf(l, n)
        3 -> listOf(l, n, PE_GREEN)
        4 -> listOf(Color(0xFF8B5A2B), Color(0xFF222222), Color(0xFF8A8F96), n)
        else -> listOf(Color(0xFF8B5A2B), Color(0xFF222222), Color(0xFF8A8F96), n, PE_GREEN)
    }
}
