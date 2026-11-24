package com.dawoyan.roomik.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One face of a wall seen straight on (an elevation, развёртка стены): what is on it and how the cables and pipes run
 * over it. In the face's frame [u] is mm along the wall from the viewer's left end and z is mm above the floor.
 */
object WallView {
    /** How far from the wall's face a cable or pipe still counts as running on it, mm. */
    const val BAND = 300.0

    /**
     * Wall [wallId] seen from its [side] (+1: the side its left normal points to, looking from corner a to b; -1: the
     * other). [origin] is the viewer's left end on the centre line, [right] the direction to the viewer's right, [toViewer]
     * the normal out of the face.
     */
    class Face(val wallId: Int, val side: Int, val origin: P, val right: P, val toViewer: P, val length: Double, val height: Int, val thickness: Int) {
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

    class View(val face: Face, val devices: List<Dev>, val cables: List<Run>, val pipes: List<Run>, val holes: List<Hole>)

    fun face(plan: Plan, wallId: Int, side: Int): Face? {
        val w = plan.wall(wallId) ?: return null
        val a = plan.pos(w.a) ?: return null
        val b = plan.pos(w.b) ?: return null
        val len = (b - a).len
        if (len < 1) return null
        val d = (b - a).norm()
        val n = d.left() * side.toDouble()
        // the viewer stands out on n looking at the wall: their right hand is n turned a quarter clockwise on the plan
        val r = P(n.y, -n.x)
        val origin = if (dot(r, d) > 0) a else b
        return Face(wallId, side, origin, r, n, len, plan.heightOf(w), w.thickness)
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
            clip(f, p0, h0, p1, h1, -m - BAND, -5.0)?.let { out += Run(id, it.u0, it.z0, it.u1, it.z1, true) }
        }
        // a piece that only crosses the band next to a real one on the wall is not needed as a dot
        return out.filter { r -> !r.stub || out.none { o -> o !== r && !o.stub && o.behind == r.behind && near(o, r) } }
    }

    private fun near(a: Run, b: Run): Boolean =
        listOf(a.u0 to a.z0, a.u1 to a.z1).any { (u, z) -> Math.hypot(u - b.u0, z - b.z0) < 40 || Math.hypot(u - b.u1, z - b.z1) < 40 }

    fun build(plan: Plan, f: Face): View {
        val wall = plan.wall(f.wallId)
        val a = wall?.let { plan.pos(it.a) }; val b = wall?.let { plan.pos(it.b) }
        val m = f.thickness / 2.0
        val devs = ArrayList<Dev>()
        for (p in plan.points) {
            val c = P(p.x.toDouble(), p.y.toDouble())
            if (p.kind.free) {
                val s = f.s(c); val u = f.u(c)
                if (s in -5.0..(m + BAND) && u in 0.0..f.length) devs += Dev(p, u, Cables.end(plan, p).second.toDouble(), false, true)
            } else if (a != null && b != null && Geo.distToSegment(c, a, b) <= 5) {
                devs += Dev(p, f.u(c).coerceIn(0.0, f.length), p.height.toDouble(), dot(P(p.nx, p.ny), f.toViewer) < 0, false)
            }
        }
        val cables = plan.routes.flatMap { r -> Cables.path(plan, r)?.let { pieces(f, r.id, it) }.orEmpty() }
        val pipes = plan.pipes.flatMap { pp ->
            val h = pp.height.toDouble()
            pieces(f, pp.id, pp.points.map { Triple(it.x.toDouble(), h, it.y.toDouble()) })
        }
        val sameDir = wall != null && a != null && b != null && dot(f.right, b - a) > 0
        val holes = Interior.openings(plan)[f.wallId].orEmpty().map { o ->
            val u0 = if (sameDir) o.t0 else f.length - o.t1
            val u1 = if (sameDir) o.t1 else f.length - o.t0
            Hole(o.opening, u0, u1, o.opening.sill.toDouble(), (o.opening.sill + o.opening.height).toDouble())
        }
        return View(f, devs, cables, pipes, holes)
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

    /** The faces of the floor that have something on them, each wall at most twice (one per side). */
    fun faces(plan: Plan): List<View> = plan.walls.flatMap { w -> listOf(1, -1).mapNotNull { sd -> face(plan, w.id, sd)?.let { build(plan, it) } } }
        .filter { hasAnything(it) }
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
