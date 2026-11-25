package com.dawoyan.roomik.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One face of a wall seen straight on (an elevation, развёртка стены): what is on it and how the cables and pipes run
 * over it. In the face's frame [u] is mm along the wall from the viewer's left end and z is mm above the floor.
 */
object WallView {
    /** How far from the wall's face a cable or pipe still counts as running on it, mm. */
    const val BAND = 500.0

    /**
     * The walls [walls] (in one line: a side of a room made of several pieces) seen from the side [toViewer] points to.
     * [origin] is the viewer's left end (the corner of the face) on the centre line, [right] the direction to the
     * viewer's right, [toViewer] the normal out of the face.
     */
    class Face(val walls: List<Int>, val origin: P, val right: P, val toViewer: P, val length: Double, val height: Int, val thickness: Int) {
        fun u(p: P) = dot(p - origin, right)
        /** Signed distance from the wall's centre line, towards the viewer. */
        fun s(p: P) = dot(p - origin, toViewer)
        /** The plan point [u] mm along the centre line. */
        fun at(u: Double): P = origin + right * u
    }

    /** A device on the face (or behind the wall, on its other face, [behind]), or hanging just in front of it ([free]). */
    class Dev(val point: ElPoint, val u: Double, val z: Double, val behind: Boolean, val free: Boolean)

    /** A piece of a cable or pipe on the face, from (u0, z0) to (u1, z1); a piece of almost no length is where it goes into the room. */
    class Run(val id: Int, val u0: Double, val z0: Double, val u1: Double, val z1: Double, val behind: Boolean) {
        val len: Double get() = Math.hypot(u1 - u0, z1 - z0)
        /** It only crosses or touches the band: drawn as a dot where it leaves the wall. */
        val stub: Boolean get() = len < 30.0
    }

    class Hole(val opening: Opening, val u0: Double, val u1: Double, val z0: Double, val z1: Double)

    /** What else stands at the wall, seen from the face: stairs (their side with the steps), landings, pillars, things. */
    enum class Part { STAIRS, LANDING, PILLAR, THING }

    /** Its outline on the face: corners (u, z) in order, closed. [name] says what it is (a thing's catalogue id). */
    class Shape(val part: Part, val outline: List<Pair<Double, Double>>, val name: String = "")

    class View(val face: Face, val devices: List<Dev>, val cables: List<Run>, val pipes: List<Run>, val holes: List<Hole>,
        val shapes: List<Shape> = emptyList())

    /** Wall [wallId] seen from its [side] (+1: the side its left normal points to, looking from corner a to b; -1: the other). */
    fun face(plan: Plan, wallId: Int, side: Int): Face? {
        val w = plan.wall(wallId) ?: return null
        val a = plan.pos(w.a) ?: return null
        val b = plan.pos(w.b) ?: return null
        if ((b - a).len < 1) return null
        return faceOf(plan, listOf(wallId), (b - a).norm().left() * side.toDouble())
    }

    /** Walls [walls] in one line seen from the side [toViewer] points to, from corner to corner of that face. */
    fun faceOf(plan: Plan, walls: List<Int>, toViewer: P): Face? {
        val ws = walls.mapNotNull { plan.wall(it) }.filter { plan.pos(it.a) != null && plan.pos(it.b) != null }
        if (ws.isEmpty()) return null
        val n = toViewer.norm()
        // the viewer stands out on n looking at the wall: their right hand is n turned a quarter clockwise on the plan
        val r = P(n.y, -n.x)
        val c0 = plan.pos(ws[0].a)!!
        val shapes = WallShapes.build(plan).associateBy { it.wall.id }
        // the face's own corners (mitred where it meets other walls): where it starts and ends for the viewer
        val corners = ws.flatMap { w ->
            val sh = shapes[w.id] ?: return@flatMap listOf(plan.pos(w.a)!!, plan.pos(w.b)!!)
            if (dot((sh.b - sh.a).norm().left(), n) > 0) listOf(sh.aL, sh.bL) else listOf(sh.aR, sh.bR)
        }
        val us = corners.map { dot(it - c0, r) }
        val u0 = us.min(); val u1 = us.max()
        if (u1 - u0 < 1) return null
        return Face(ws.map { it.id }, c0 + r * u0, r, n, u1 - u0, ws.maxOf { plan.heightOf(it) }, ws.maxOf { it.thickness })
    }

    /**
     * [f] cut where other walls meet it from the viewer's side (ending on its face, or at a corner of it): one face per
     * stretch between them, as a person standing there sees it.
     */
    fun split(plan: Plan, f: Face): List<Face> {
        val m = f.thickness / 2.0
        val cuts = ArrayList<Pair<Double, Double>>()
        for (w in plan.walls) if (w.id !in f.walls) {
            val a = plan.pos(w.a) ?: continue; val b = plan.pos(w.b) ?: continue
            for ((e, o) in listOf(a to b, b to a)) {
                val se = f.s(e); val u = f.u(e)
                if (se in -5.0..(m + 60) && f.s(o) > se + 100 && u > 50 && u < f.length - 50) cuts += (u - w.thickness / 2.0) to (u + w.thickness / 2.0)
            }
        }
        if (cuts.isEmpty()) return listOf(f)
        val out = ArrayList<Face>()
        var start = 0.0
        fun piece(a: Double, b: Double) { if (b - a > 150) out += Face(f.walls, f.at(a), f.right, f.toViewer, b - a, f.height, f.thickness) }
        for ((c0, c1) in cuts.sortedBy { it.first }) { piece(start, c0); start = maxOf(start, c1) }
        piece(start, f.length)
        return out.ifEmpty { listOf(f) }
    }

    /** The stretch of walls [walls] seen from [toViewer] that [at] (plan mm) is in front of. */
    fun pieceAt(plan: Plan, walls: List<Int>, toViewer: P, at: P): Face? {
        val f = faceOf(plan, walls, toViewer) ?: return null
        return split(plan, f).minByOrNull { p -> val u = p.u(at); if (u < 0) -u else if (u > p.length) u - p.length else 0.0 }
    }

    /** One face per straight run: faces of walls in one line, facing the same way and touching, joined. */
    fun merge(plan: Plan, sides: List<Pair<Int, P>>): List<Face> {
        class S(val wall: Int, val n: P, val u0: Double, val u1: Double, val off: Double)
        val ss = sides.mapNotNull { (id, n0) ->
            val w = plan.wall(id) ?: return@mapNotNull null
            val a = plan.pos(w.a) ?: return@mapNotNull null; val b = plan.pos(w.b) ?: return@mapNotNull null
            val n = n0.norm(); val r = P(n.y, -n.x)
            S(id, n, minOf(dot(a, r), dot(b, r)), maxOf(dot(a, r), dot(b, r)), dot(a, n))
        }
        val out = ArrayList<Face>()
        val groups = ss.groupBy { Triple(Math.round(it.n.x * 1000), Math.round(it.n.y * 1000), Math.round(it.off / 10)) }
        for (g in groups.values) {
            var chain = ArrayList<S>()
            for (x in g.sortedBy { it.u0 }) {
                if (chain.isNotEmpty() && (x.u0 > chain.maxOf { it.u1 } + 50 || blocked(plan, chain.last().wall, x.wall, x.n))) { faceOf(plan, chain.map { it.wall }, chain[0].n)?.let { out += split(plan, it) }; chain = ArrayList() }
                chain += x
            }
            if (chain.isNotEmpty()) faceOf(plan, chain.map { it.wall }, chain[0].n)?.let { out += split(plan, it) }
        }
        return out
    }

    /** True when another wall leaves the corner shared by walls [a] and [b] towards the viewer ([n]): their faces are apart. */
    private fun blocked(plan: Plan, a: Int, b: Int, n: P): Boolean {
        val wa = plan.wall(a) ?: return false; val wb = plan.wall(b) ?: return false
        val node = listOf(wa.a, wa.b).firstOrNull { it == wb.a || it == wb.b } ?: return false
        val c = plan.pos(node) ?: return false
        return plan.walls.any { w ->
            w.id != a && w.id != b && (w.a == node || w.b == node) &&
                (plan.pos(if (w.a == node) w.b else w.a)?.let { dot((it - c).norm(), n) > 0.3 } ?: false)
        }
    }

    /** The sides of [room] seen from inside it, one face per straight side. */
    fun roomFaces(plan: Plan, room: Room): List<Face> {
        val ids = room.nodeIds
        val sides = ids.indices.mapNotNull { i ->
            val a = ids[i]; val b = ids[(i + 1) % ids.size]
            val w = plan.walls.firstOrNull { (it.a == a && it.b == b) || (it.a == b && it.b == a) } ?: return@mapNotNull null
            val pa = plan.pos(a) ?: return@mapNotNull null; val pb = plan.pos(b) ?: return@mapNotNull null
            var n = (pb - pa).norm().left()
            if (!Geo.inside((pa + pb) * 0.5 + n * (w.thickness / 2.0 + 50), room.polygon)) n = n * -1.0
            w.id to n
        }
        return merge(plan, sides)
    }

    /** The faces of the walls looking out of the house (to no room), one per straight run. */
    fun outsideFaces(plan: Plan, rooms: List<Room> = Rooms.detect(plan)): List<Face> {
        val sides = WallShapes.build(plan).flatMap { sh ->
            val n = (sh.b - sh.a).norm().left()
            listOf(n, n * -1.0).filter { m -> rooms.none { Geo.inside(sh.mid + m * (sh.wall.thickness / 2.0 + 80), it.polygon) } }.map { sh.wall.id to it }
        }
        return merge(plan, sides)
    }

    /** Clips the plan segment p0→p1 (heights z0→z1) to the band u ∈ [u0, u1], s ∈ [s0, s1]; null when it misses. */
    private fun clip(f: Face, p0: P, z0: Double, p1: P, z1: Double, s0: Double, s1: Double): Run? {
        val ua = f.u(p0); val ub = f.u(p1); val sa = f.s(p0); val sb = f.s(p1)
        var t0 = 0.0; var t1 = 1.0
        val m = f.thickness / 2.0
        fun cut(p: Double, q: Double): Boolean { // keeps t with p·t ≤ q
            if (abs(p) < 1e-9) return q >= 0
            val t = q / p
            if (p < 0) { if (t > t1) return false; if (t > t0) t0 = t } else { if (t < t0) return false; if (t < t1) t1 = t }
            return true
        }
        val du = ub - ua; val ds = sb - sa
        if (!cut(-du, ua + m) || !cut(du, f.length + m - ua) || !cut(-ds, sa - s0) || !cut(ds, s1 - sa)) return null
        if (t0 > t1) return null
        fun lerp(x: Double, y: Double, t: Double) = x + (y - x) * t
        return Run(0, lerp(ua, ub, t0).coerceIn(0.0, f.length), lerp(z0, z1, t0), lerp(ua, ub, t1).coerceIn(0.0, f.length), lerp(z0, z1, t1), false)
    }

    /** The pieces of a 3D line (plan x, height, plan y) running on the face, in front and behind. */
    private fun pieces(f: Face, id: Int, pts: List<Triple<Double, Double, Double>>): List<Run> {
        val m = f.thickness / 2.0
        val out = ArrayList<Run>()
        for (k in 1 until pts.size) {
            val (x0, h0, y0) = pts[k - 1]; val (x1, h1, y1) = pts[k]
            val p0 = P(x0, y0); val p1 = P(x1, y1)
            clip(f, p0, h0, p1, h1, -5.0, m + BAND)?.let { out += Run(id, it.u0, it.z0, it.u1, it.z1, false) }
        }
        // a piece that only crosses the band next to a real one on the wall is not needed as a dot
        return out.filter { r -> !r.stub || out.none { o -> o !== r && !o.stub && o.behind == r.behind && near(o, r) } }
    }

    private fun near(a: Run, b: Run): Boolean =
        listOf(a.u0 to a.z0, a.u1 to a.z1).any { (u, z) -> Math.hypot(u - b.u0, z - b.z0) < 40 || Math.hypot(u - b.u1, z - b.z1) < 40 }

    fun build(plan: Plan, f: Face): View {
        val segs = f.walls.mapNotNull { id -> plan.wall(id)?.let { w -> val a = plan.pos(w.a); val b = plan.pos(w.b); if (a != null && b != null) a to b else null } }
        val m = f.thickness / 2.0
        val devs = ArrayList<Dev>()
        for (p in plan.points) {
            val c = P(p.x.toDouble(), p.y.toDouble())
            if (p.kind.free) {
                val s = f.s(c); val u = f.u(c)
                if (s in -5.0..(m + BAND) && u in 0.0..f.length) devs += Dev(p, u, Cables.end(plan, p).second.toDouble(), false, true)
            } else if (segs.any { (a, b) -> Geo.distToSegment(c, a, b) <= 5 }) {
                // only what is on this side: the other side's sockets are not seen through the wall
                if (dot(P(p.nx, p.ny), f.toViewer) >= 0 && f.u(c) in -50.0..(f.length + 50)) devs += Dev(p, f.u(c), p.height.toDouble(), false, false)
            }
        }
        val cables = plan.routes.flatMap { r -> Cables.path(plan, r)?.let { pieces(f, r.id, it) }.orEmpty() }
        val pipes = plan.pipes.flatMap { pp ->
            val h = pp.height.toDouble()
            pieces(f, pp.id, pp.points.map { Triple(it.x.toDouble(), h, it.y.toDouble()) })
        }
        val placed = Interior.openings(plan)
        val holes = f.walls.flatMap { id ->
            val w = plan.wall(id) ?: return@flatMap emptyList()
            val a = plan.pos(w.a) ?: return@flatMap emptyList(); val b = plan.pos(w.b) ?: return@flatMap emptyList()
            val d = (b - a).norm()
            placed[id].orEmpty().map { o ->
                val ua = f.u(a + d * o.t0); val ub = f.u(a + d * o.t1)
                Hole(o.opening, minOf(ua, ub), maxOf(ua, ub), o.opening.sill.toDouble(), (o.opening.sill + o.opening.height).toDouble())
            }
        }
        return View(f, devs, cables, pipes, holes, shapes(plan, f))
    }

    /**
     * Where each of [runs] goes among those lying on top of one another (cables sharing a run under the ceiling, or
     * going down the wall together): 0 for the first, then 1, 2… so they can be drawn side by side.
     */
    fun lanes(runs: List<Run>): IntArray {
        val lane = IntArray(runs.size)
        fun place(idx: List<Int>, lo: (Run) -> Double, hi: (Run) -> Double) {
            val done = ArrayList<Int>()
            for (i in idx.sortedWith(compareBy({ lo(runs[it]) }, { runs[it].id }))) {
                val r = runs[i]
                val taken = done.filter { j -> runs[j].id != r.id && lo(runs[j]) < hi(r) - 1 && lo(r) < hi(runs[j]) - 1 }.map { lane[it] }.toSet()
                lane[i] = generateSequence(0) { it + 1 }.first { it !in taken }
                done += i
            }
        }
        val idx = runs.indices.filter { !runs[it].stub }
        idx.filter { abs(runs[it].z1 - runs[it].z0) < 1 }.groupBy { Math.round(runs[it].z0 / 30) to runs[it].behind }.values
            .forEach { g -> place(g, { minOf(it.u0, it.u1) }, { maxOf(it.u0, it.u1) }) }
        idx.filter { abs(runs[it].u1 - runs[it].u0) < 1 && abs(runs[it].z1 - runs[it].z0) >= 1 }.groupBy { Math.round(runs[it].u0 / 30) to runs[it].behind }.values
            .forEach { g -> place(g, { minOf(it.z0, it.z1) }, { maxOf(it.z0, it.z1) }) }
        return lane
    }

    /** Lane [k] as a sideways step: 0, +1, -1, +2, -2… */
    fun laneStep(k: Int): Int = if (k == 0) 0 else if (k % 2 == 1) (k + 1) / 2 else -(k / 2)

    /** Stairs, landings, pillars and things at the face (on its side, within [reach] mm of it), as seen on it. */
    fun shapes(plan: Plan, f: Face, reach: Double = 300.0): List<Shape> {
        val m = f.thickness / 2.0
        fun near(c: List<P>, r: Double = reach) = c.minOf { f.s(it) } <= m + r && c.maxOf { f.s(it) } >= -5 &&
            c.maxOf { f.u(it) } >= 0 && c.minOf { f.u(it) } <= f.length
        fun box(c: List<P>, z0: Double, z1: Double, part: Part, name: String = ""): Shape {
            val u0 = c.minOf { f.u(it) }.coerceIn(0.0, f.length); val u1 = c.maxOf { f.u(it) }.coerceIn(0.0, f.length)
            return Shape(part, listOf(u0 to z0, u1 to z0, u1 to z1, u0 to z1), name)
        }
        val out = ArrayList<Shape>()
        for (st in plan.stairs) {
            val shp = Stairs.shape(plan, st)
            for (fl in shp.flights) if (near(fl.corners)) {
                val ua = f.u((fl.corners[0] + fl.corners[1]) * 0.5); val ub = f.u((fl.corners[2] + fl.corners[3]) * 0.5)
                val foot = minOf(0.0, fl.h0, fl.h1)
                if (abs(ub - ua) > 300) {
                    // running along the wall: its side, step by step up from where it starts
                    val n = fl.steps.coerceAtLeast(1)
                    val pts = ArrayList<Pair<Double, Double>>()
                    pts += ua to foot
                    for (k in 0 until n) {
                        val u = ua + (ub - ua) * k / n
                        val z = fl.h0 + (fl.h1 - fl.h0) * (k + 1) / n
                        pts += u to (if (k == 0) fl.h0 else fl.h0 + (fl.h1 - fl.h0) * k / n)
                        pts += u to z
                    }
                    pts += ub to fl.h1
                    pts += ub to foot
                    out += Shape(Part.STAIRS, pts.map { (u, z) -> u.coerceIn(0.0, f.length) to z })
                } else out += box(fl.corners, foot, maxOf(fl.h0, fl.h1), Part.STAIRS)
            }
            for (l in shp.landings) if (near(l.corners)) out += box(l.corners, minOf(0.0, l.h), l.h, Part.LANDING)
        }
        for (pl in plan.pillars) { val c = Pillars.corners(pl); if (near(c)) out += box(c, 0.0, (pl.height ?: plan.wallHeight).toDouble(), Part.PILLAR) }
        for (i in plan.items) { val c = Interior.corners(i); if (near(c, 150.0)) out += box(c, i.z.toDouble(), (i.z + i.h).toDouble(), Part.THING, i.kind) }
        return out
    }

    /** True when a device sits on the face, or a cable or pipe runs along it (in front, not behind, not just crossing). */
    fun hasAnything(v: View): Boolean = v.devices.any { !it.behind && !it.free } ||
        v.cables.any { !it.behind && it.len >= RUN } || v.pipes.any { !it.behind && it.len >= RUN }

    /** A cable or pipe piece this long on a face makes the face worth a page of its own (a crossing does not), mm. */
    const val RUN = 400.0

    /** Device [id] on a wall put [z] mm above the floor (kept on the wall's height). */
    fun setHeight(plan: Plan, f: Face, id: Int, z: Int): Plan {
        val p = plan.points.firstOrNull { it.id == id } ?: return plan
        if (p.kind.free) return plan
        return PlanOps.updatePoint(plan, p.copy(height = z.coerceIn(0, f.height - 50)))
    }

    /** Device [id] slid along its wall to [u] mm from the viewer's left end; its cables keep their right angles. */
    fun slide(plan: Plan, f: Face, id: Int, u: Double): Plan {
        val p = plan.points.firstOrNull { it.id == id } ?: return plan
        if (p.kind.free) return plan
        val q = f.at(u.coerceIn(50.0, f.length - 50.0))
        val after = plan.copy(points = plan.points.map { if (it.id == id) it.copy(x = q.x.roundToInt(), y = q.y.roundToInt()) else it })
        return PlanOps.keepSquare(plan, after, id)
    }

    /**
     * The faces of the floor that have something on them: each room's sides from inside, the house's outside, and any
     * wall left over (a partition standing free) on both its sides.
     */
    fun faces(plan: Plan): List<View> {
        val rooms = Rooms.detect(plan)
        val all = rooms.flatMap { roomFaces(plan, it) } + outsideFaces(plan, rooms)
        fun key(id: Int, n: P) = id to (Math.round(n.x * 100) to Math.round(n.y * 100))
        val done = all.flatMap { f -> f.walls.map { key(it, f.toViewer) } }.toSet()
        val rest = plan.walls.flatMap { w -> listOf(1, -1).mapNotNull { sd -> face(plan, w.id, sd) } }.filter { f -> key(f.walls[0], f.toViewer) !in done }
        return (all + rest).map { build(plan, it) }.filter { hasAnything(it) }
    }
}

/**
 * Tags written on cables so the plan, the wall views and the printed schema agree on which cable is which: board
 * number, line number on it, and a letter for each piece of the line from the board out ("1-3b": board 1, line 3,
 * second piece). Risers are "R1", "R2"…; cables reaching no board "X1"… A cable's own name is not in the tag.
 */
object CableTags {
    fun of(root: Plan, floor: Int): Map<Int, String> {
        val plan = root.floor(floor)
        val boards = Boards.all(root)
        val nos = Circuits.numbers(plan)
        val out = HashMap<Int, String>()
        var risers = 0
        for (b in plan.points.filter { it.kind == PointKind.BOARD || it.kind == PointKind.RISER }.sortedBy { it.id }) {
            val prefix = if (b.kind == PointKind.RISER) "R${++risers}" else
                (boards.firstOrNull { it.floor == floor && it.point.id == b.id }?.let { if (it.point.num > 0) it.point.num else it.index + 1 } ?: 1).toString()
            for (l in Circuits.lines(plan, b.id)) {
                val no = nos[l.routes.first().id] ?: continue
                // pieces in order from the board out
                val ordered = ArrayList<Route>(); val seen = hashSetOf(b.id); val queue = ArrayDeque(listOf(b.id))
                while (queue.isNotEmpty()) {
                    val n = queue.removeFirst()
                    for (r in l.routes) if (r !in ordered && (r.from == n || r.to == n)) {
                        ordered += r
                        val o = if (r.from == n) r.to else r.from
                        if (seen.add(o)) queue += o
                    }
                }
                ordered += l.routes.filter { it !in ordered }
                ordered.forEachIndexed { i, r -> out.putIfAbsent(r.id, "$prefix-$no" + if (ordered.size > 1) letter(i) else "") }
            }
        }
        var x = 0
        for (r in plan.routes.sortedBy { it.id }) if (r.id !in out) out[r.id] = "X${++x}"
        return out
    }

    private fun letter(i: Int): String = if (i < 26) ('a' + i).toString() else "z${i - 25}"
}
