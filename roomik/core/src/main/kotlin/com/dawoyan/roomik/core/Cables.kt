package com.dawoyan.roomik.core

/** A drawn cable in 3D, metres: a list of points (x, y up, z) one after another. */
object Cables {
    /** Cables run this far under the ceiling, or this far over the floor. */
    const val CEILING_GAP = 150
    const val FLOOR_GAP = 50

    fun levelMm(plan: Plan, level: RouteLevel) = if (level == RouteLevel.CEILING) plan.wallHeight - CEILING_GAP else FLOOR_GAP

    /** Where a point's cable comes out, on the plan (mm), and its height. */
    fun end(plan: Plan, p: ElPoint): Pair<P, Int> {
        val placed = Interior.place(plan).firstOrNull { it.point.id == p.id }
        val at = placed?.let { if (p.kind.free) it.face else it.face + it.normal * 10.0 } ?: P(p.x.toDouble(), p.y.toDouble())
        return at to (if (p.kind == PointKind.LAMP) plan.wallHeight else p.height)
    }

    /** The way out of the wall point [p] sits on, or null for one hanging free. */
    fun normal(plan: Plan, p: ElPoint): P? =
        if (p.kind.free) null else Interior.place(plan).firstOrNull { it.point.id == p.id }?.normal

    /** A cable on the plan (mm): from its first point through its turns to its last; null when an end is missing. */
    fun plan(plan: Plan, r: Route): List<P>? {
        val a = plan.points.firstOrNull { it.id == r.from } ?: return null
        val b = plan.points.firstOrNull { it.id == r.to } ?: return null
        return listOf(end(plan, a).first) + r.via.map { P(it.x.toDouble(), it.y.toDouble()) } + end(plan, b).first
    }

    /** The cable as 3D points in mm (x, height, y). */
    fun path(plan: Plan, r: Route): List<Triple<Double, Double, Double>>? {
        val a = plan.points.firstOrNull { it.id == r.from } ?: return null
        val b = plan.points.firstOrNull { it.id == r.to } ?: return null
        val (pa, ha) = end(plan, a)
        val (pb, hb) = end(plan, b)
        val lv = levelMm(plan, r.level).toDouble()
        val out = ArrayList<Triple<Double, Double, Double>>()
        out += Triple(pa.x, ha.toDouble(), pa.y)
        out += Triple(pa.x, lv, pa.y)
        for (n in r.via) out += Triple(n.x.toDouble(), lv, n.y.toDouble())
        out += Triple(pb.x, lv, pb.y)
        out += Triple(pb.x, hb.toDouble(), pb.y)
        return out
    }

    /** Cable length in mm. */
    fun length(plan: Plan, r: Route): Double {
        val p = path(plan, r) ?: return 0.0
        var s = 0.0
        for (i in 1 until p.size) {
            val (x0, y0, z0) = p[i - 1]; val (x1, y1, z1) = p[i]
            s += Math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0))
        }
        return s
    }

    /** Horizontal distance drawn on the 2D plan, excluding the rises/drops at devices. */
    fun planLength(plan: Plan, r: Route): Double {
        val p = plan(plan, r) ?: return 0.0
        return p.zipWithNext().sumOf { (a, b) -> (b - a).len }
    }

    /** Of [length], the pieces going up or down the walls at the cable's ends, mm. */
    fun vertical(plan: Plan, r: Route): Double {
        val p = path(plan, r) ?: return 0.0
        return Math.abs(p[1].second - p[0].second) + Math.abs(p[p.size - 1].second - p[p.size - 2].second)
    }

    fun between(plan: Plan, a: Int, b: Int): Route? = plan.routes.firstOrNull { (it.from == a && it.to == b) || (it.from == b && it.to == a) }

    /** Drawn cable of each kind on [floors]: wires, mm², total length mm; thinnest first. */
    fun totals(floors: List<Plan>): List<Triple<Int, Double, Double>> =
        floors.flatMap { f -> f.routes.map { Triple(it.cores, it.mm2, length(f, it)) } }.groupBy { it.first to it.second }
            .map { (k, l) -> Triple(k.first, k.second, l.sumOf { it.third }) }.sortedWith(compareBy({ it.second }, { it.first }))
}

/** How a drawn cable leaves a socket or switch in a wall. */
object WallExit {
    /**
     * [pts] (a cable on the plan, mm, starting at wall device [dev]'s point in the wall) with its first run along the
     * wall put against the wall at [Autoroute.LANE] from its face: a fitter runs it down the wall (or in it), never out
     * into the room and back. Only when the cable comes straight out of the wall, turns within [reach] of the face and
     * then runs along the wall. Returns [pts] unchanged otherwise.
     */
    fun snap(plan: Plan, dev: Int, pts: List<P>, reach: Double = 400.0): List<P> {
        if (pts.size < 3) return pts
        val pp = Interior.place(plan).firstOrNull { it.point.id == dev } ?: return pts
        if (pp.point.kind.free) return pts
        val n0 = pp.normal
        if (n0.len < 1e-6) return pts
        // the wall may lean a little: the cable runs along x and y, so its way out is the axis nearest the wall's normal
        val n = if (kotlin.math.abs(n0.x) >= kotlin.math.abs(n0.y)) P(kotlin.math.sign(n0.x), 0.0) else P(0.0, kotlin.math.sign(n0.y))
        val p0 = pts[0]; val p1 = pts[1]; val p2 = pts[2]
        val out = p1 - p0
        if (out.len < 1 || dot(out, n) <= 0 || kotlin.math.abs(cross(out, n)) > 0.15 * out.len + 1) return pts
        val dist = dot(p1 - pp.face, n)
        if (dist > reach) return pts
        val run = p2 - p1
        if (run.len < 1 || kotlin.math.abs(dot(run, n)) > 0.15 * run.len + 1) return pts
        val shift = n * (Autoroute.LANE - dist)
        if (shift.len < 1) return pts
        return pts.toMutableList().also { it[1] = p1 + shift; it[2] = p2 + shift }
    }

    /** The axis (x or y) nearest the way out of the wall device [dev], or null for one hanging free. */
    fun axis(plan: Plan, dev: Int): P? {
        val pp = Interior.place(plan).firstOrNull { it.point.id == dev } ?: return null
        if (pp.point.kind.free) return null
        val n = pp.normal
        if (n.len < 1e-6) return null
        return if (kotlin.math.abs(n.x) >= kotlin.math.abs(n.y)) P(kotlin.math.sign(n.x), 0.0) else P(0.0, kotlin.math.sign(n.y))
    }

    /**
     * [pts] with a right-angle turn put into every slanting run: a run leaving a wall device ([na] at the start, [nb] at
     * the end) comes straight out of its wall first when the next turn is in front of it, else goes along the wall
     * first; any other slanting run carries on the way the run before it went, then turns.
     */
    fun square(pts: List<P>, na: P?, nb: P?): List<P> {
        if (pts.size < 2) return pts
        val out = arrayListOf(pts[0])
        for (i in 1 until pts.size) {
            val l = out.last(); val q = pts[i]
            if (kotlin.math.abs(l.x - q.x) >= 1 && kotlin.math.abs(l.y - q.y) >= 1) {
                val first = out.size == 1; val last = i == pts.size - 1
                val elbow = when {
                    first && na != null -> if (dot(q - l, na) > 0) l + na * dot(q - l, na) else q - na * dot(q - l, na)
                    last && nb != null -> if (dot(l - q, nb) > 0) q + nb * dot(l - q, nb) else l - nb * dot(l - q, nb)
                    out.size >= 2 && kotlin.math.abs(out[out.size - 2].y - l.y) < 1 -> P(q.x, l.y)   // was along x: on along x
                    out.size >= 2 -> P(l.x, q.y)
                    else -> P(q.x, l.y)
                }
                out += elbow
            }
            out += q
        }
        return Lines.straighten(out)
    }

    /** Every cable of [plan] leaving a wall device along its wall laid against it ([snap]); boxes slide where they must. */
    fun tidy(plan: Plan): Plan {
        var p = plan
        for (rid in plan.routes.map { it.id }) {
            val r = p.routes.firstOrNull { it.id == rid } ?: continue
            fun raw(id: Int) = p.points.firstOrNull { it.id == id }?.let { P(it.x.toDouble(), it.y.toDouble()) }
            val a = raw(r.from) ?: continue; val b = raw(r.to) ?: continue
            val raw0 = listOf(a) + r.via.map { P(it.x.toDouble(), it.y.toDouble()) } + b
            val sq = square(raw0, axis(p, r.from), axis(p, r.to))
            // a slanting cable squared may double back on itself: that is taken out (only when it was slanting)
            var full = if (sq.size != Lines.straighten(raw0).size || sq != Lines.straighten(raw0)) Autoroute.despike(p, sq) else sq
            var q = p
            fun fit(pts: List<P>, dev: Int, far: Int, farAt: P): List<P> {
                val s = snap(q, dev, pts)
                if (s === pts || (s.last() - farAt).len < 1) return s
                q = moveBox(q, far, s.last(), rid) ?: return pts
                return s
            }
            full = fit(full, r.from, r.to, b)
            full = fit(full.reversed(), r.to, r.from, a).reversed()
            val via = Lines.straighten(full).drop(1).dropLast(1).mapIndexed { i, v -> Node(i, Math.round(v.x).toInt(), Math.round(v.y).toInt()) }
            if (via.map { it.x to it.y } == r.via.map { it.x to it.y } && q === p) continue
            p = q.copy(routes = q.routes.map { if (it.id == rid) it.copy(via = via) else it })
        }
        return p
    }

    /**
     * Junction box [id] moved to [to] when it can slide along the cables it joins (each of them meets it running along
     * the move); null when it cannot.
     */
    fun moveBox(plan: Plan, id: Int, to: P, except: Int? = null): Plan? {
        val box = plan.points.firstOrNull { it.id == id && it.kind == PointKind.JUNCTION } ?: return null
        val at = P(box.x.toDouble(), box.y.toDouble())
        val d = to - at
        if (d.len < 1) return plan
        val dir = d.norm()
        for (r in plan.routes.filter { (it.from == id || it.to == id) && it.id != except }) {
            val pts = Cables.plan(plan, r) ?: return null
            val q = if (r.from == id) pts[1] else pts[pts.size - 2]
            val v = q - at
            // the cable must run along the move, and on past where the box goes
            if (kotlin.math.abs(cross(v, dir)) > 1) return null
            if (dot(v, dir) > 0 && dot(v, dir) < d.len + 50) return null
        }
        return plan.copy(points = plan.points.map { if (it.id == id) it.copy(x = Math.round(to.x).toInt(), y = Math.round(to.y).toInt()) else it })
    }
}
