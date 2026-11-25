package com.dawoyan.roomik.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Who walks round the 3D view: grown-ups (1.75 m), children (1.2 m), cats and dogs. */
enum class WalkerKind { ADULT, CHILD, CAT, DOG }

/**
 * What a figure is doing: standing, busy with the hands in front (cooking, washing, a barbecue), sitting (with the hands
 * on a table or a desk when [Spot.hands]), lying, swinging.
 */
enum class Pose { STAND, WORK, SIT, LIE, SWING }

/**
 * A place to do something, taken from the plan: where the figure is while at it (metres), which way it looks, how
 * high it sits or lies (metres), and where it walks up to first ([ax], [az]: a free spot next to the thing).
 */
class Spot(val x: Double, val z: Double, val heading: Double, val pose: Pose, val seat: Double, val ax: Double, val az: Double,
    /** Sitting with the hands forward on a table or a desk, at this height (metres); 0: none. */
    val hands: Double = 0.0, val minS: Double = 6.0, val maxS: Double = 20.0, val forPets: Boolean = false) {
    var taken: Walker? = null
}

/** One figure: where it is (metres, on the plan) and where it is going. */
class Walker(val kind: WalkerKind, var x: Double, var z: Double, val look: Int) {
    var heading = 0.0
    /** The stride: legs and arms swing with it; at a spot, the time spent there (for the swing, the hands…). */
    var phase = 0.0
    /** Seconds left standing still (or at the spot) before walking on. */
    var wait = 0.0
    /** The turns still to walk through (doors), the next first. */
    val route = ArrayDeque<P>()
    var spot: Spot? = null
    var atSpot = false
    val pose: Pose get() = if (atSpot) spot?.pose ?: Pose.STAND else Pose.STAND
    val speed: Double get() = when (kind) { WalkerKind.ADULT -> 1.1; WalkerKind.CHILD -> 1.0; WalkerKind.CAT -> 0.55; WalkerKind.DOG -> 0.95 }
    val human: Boolean get() = kind == WalkerKind.ADULT || kind == WalkerKind.CHILD
}

/**
 * People and pets living on one floor of [plan] (its floor at [floorY] metres): in its rooms, and outside on the ground at
 * [groundY] when the floor is on the ground (null: indoors only). They go through doors (never through walls, fences or
 * furniture) to what the plan has: they sit on chairs and sofas, eat at tables, work at desks, lie on beds, cook at the
 * stove, wash at sinks, baths and washers, make a barbecue at the grill, swing on the swing, stand under a canopy or a tree;
 * and wander and stand about in between.
 */
class Crowd(private val plan: Plan, private val floorY: Float, private val groundY: Float?, minX: Float, minZ: Float, maxX: Float, maxZ: Float, seed: Int = 7,
    /** Yard areas lying lower or higher than the ground: outline (mm) and how much, metres. */
    private val levels: List<Pair<List<P>, Float>> = emptyList(),
    /** More things in the way (mm): cars, swings, trees, furniture of the yard… */
    obstacles: List<List<P>> = emptyList(),
    /** Lines nobody crosses (mm): fences. */
    private val barriers: List<Pair<P, P>> = emptyList(),
    /** The yard's constructions and plants (swing, barbecue, canopy, tree…): places to go to outside. */
    private val yard: List<Model3D> = emptyList(),
    /** Rooms open to the sky (a walled yard): outdoors for those walking there, on the ground. */
    open: (Room) -> Boolean = { false }) {
    private val rnd = Random(seed)
    private val rooms = Rooms.detect(plan).filterNot(open)
    private val x0 = minX - 2.0; private val x1 = maxX + 2.0
    private val z0 = minZ - 2.0; private val z1 = maxZ + 2.0
    /** In and out are the same level: people may walk out of the house and back. */
    private val levelWithGround = groundY != null && abs(groundY - floorY) < 0.12
    private val blocked: List<List<P>> = plan.stairs.flatMap { Stairs.shape(plan, it).pieces } +
        plan.items.filter { it.z == 0 }.map { Interior.corners(it) } + plan.pillars.map { Pillars.corners(it) } +
        plan.models.map { Models.corners(it) } + obstacles
    val walkers = ArrayList<Walker>()
    private var born = 0

    /** Both sides of every door and passage (metres): the turns a way from room to room goes through. */
    private val doors: List<Pair<P, P>> = Interior.openings(plan).values.flatten().filter { it.opening.kind != OpeningKind.WINDOW }.mapNotNull { c ->
        val a = plan.pos(c.wall.a) ?: return@mapNotNull null; val b = plan.pos(c.wall.b) ?: return@mapNotNull null
        val d = (b - a).norm(); val m = a + d * ((c.t0 + c.t1) / 2); val n = d.left() * (c.wall.thickness / 2.0 + 450)
        (m + n) * 0.001 to (m - n) * 0.001
    }

    private fun inRoom(x: Double, z: Double) = rooms.any { Geo.inside(P(x * 1000, z * 1000), it.polygon) }

    /** A free point (mm): off walls (35 cm), stairs, furniture, pillars and yard things; outside only when there is ground. */
    private fun free(q: P): Boolean {
        val inside = rooms.any { Geo.inside(q, it.polygon) }
        if (!inside && groundY == null) return false
        if (blocked.any { Geo.inside(q, it) }) return false
        return plan.walls.all { w ->
            val a = plan.pos(w.a); val b = plan.pos(w.b)
            a == null || b == null || Geo.distToSegment(q, a, b) - w.thickness / 2.0 > 350
        }
    }

    val spots: List<Spot> = makeSpots()

    /** A straight walk (metres) that crosses no wall (doors are fine), fence or thing in the way. */
    private fun clear(a: P, b: P): Boolean {
        val am = a * 1000.0; val bm = b * 1000.0
        if (!Interior.canWalk(plan, am, bm)) return false
        if (barriers.any { (u, v) -> Geo.intersect(am, bm, u, v) != null }) return false
        // the house raised above the ground: in and out only by the stairs, so not at all here
        if (!levelWithGround && groundY != null && inRoom(a.x, a.y) != inRoom(b.x, b.y)) return false
        val n = maxOf(2, ((bm - am).len / 150).toInt())
        return (1 until n).none { k -> val q = am + (bm - am) * (k.toDouble() / n); blocked.any { Geo.inside(q, it) } }
    }

    /** Door sides that see each other, worked out once. */
    private val doorLinks = HashMap<Int, Boolean>()

    /** The turns (metres) from [from] to [to] through doors, the shortest; null when it cannot be reached. */
    private fun path(from: P, to: P): List<P>? {
        if (clear(from, to)) return listOf(to)
        val nodes = listOf(from, to) + doors.flatMap { listOf(it.first, it.second) }
        val n = nodes.size
        val dist = DoubleArray(n) { Double.MAX_VALUE }; val prev = IntArray(n) { -1 }; val done = BooleanArray(n)
        dist[0] = 0.0
        fun linked(i: Int, j: Int): Boolean {
            // the two sides of one door are joined through it
            if (i >= 2 && j >= 2 && (i - 2) / 2 == (j - 2) / 2) return true
            if (i >= 2 && j >= 2) return doorLinks.getOrPut(minOf(i, j) * 1000 + maxOf(i, j)) { clear(nodes[i], nodes[j]) }
            return clear(nodes[i], nodes[j])
        }
        while (true) {
            var u = -1
            for (i in 0 until n) if (!done[i] && dist[i] < Double.MAX_VALUE && (u < 0 || dist[i] < dist[u])) u = i
            if (u < 0 || u == 1) break
            done[u] = true
            for (v in 0 until n) if (!done[v] && v != u) {
                val d = dist[u] + (nodes[v] - nodes[u]).len
                if (d < dist[v] && linked(u, v)) { dist[v] = d; prev[v] = u }
            }
        }
        if (dist[1] == Double.MAX_VALUE) return null
        val out = ArrayList<P>()
        var k = 1
        while (k != 0) { out += nodes[k]; k = prev[k] }
        return out.reversed()
    }

    /** A free spot somewhere (metres): in a room, or outside on the ground. */
    private fun spot(indoor: Boolean?, strict: Boolean = false): P? {
        repeat(60) {
            val x = x0 + rnd.nextDouble() * (x1 - x0); val z = z0 + rnd.nextDouble() * (z1 - z0)
            val inside = inRoom(x, z)
            if (indoor != null && (strict || !levelWithGround) && inside != indoor) return@repeat
            if (free(P(x * 1000, z * 1000))) return P(x, z)
        }
        return null
    }

    /**
     * Where to stand next to the outline [poly] (mm), [off] mm out of one of its sides, with that side's outward
     * direction: the free side nearest [prefer], else the one looking most into the room.
     */
    private fun beside(poly: List<P>, off: Double, prefer: P? = null): Pair<P, P>? {
        val c = P(poly.sumOf { it.x } / poly.size, poly.sumOf { it.y } / poly.size)
        val sides = poly.indices.map { i ->
            val m = (poly[i] + poly[(i + 1) % poly.size]) * 0.5
            val out = (m - c).norm()
            m + out * off to out
        }.filter { free(it.first) }
        if (prefer != null) return sides.minByOrNull { (it.first - prefer).len }
        val room = rooms.firstOrNull { Geo.inside(c, it.polygon) }
        return sides.minByOrNull { s -> room?.let { (s.first - it.anchor).len } ?: 0.0 }
    }

    private fun head(d: P) = kotlin.math.atan2(d.x, d.y)

    private fun makeSpots(): List<Spot> {
        val out = ArrayList<Spot>()
        val tables = plan.items.filter { it.kind == "table" }
        fun mid(i: Item) = P(i.x.toDouble(), i.y.toDouble())
        fun add(at: P, look: P, pose: Pose, seat: Double, app: P, hands: Double = 0.0, min: Double = 6.0, max: Double = 20.0, pets: Boolean = false) {
            out += Spot(at.x / 1000, at.y / 1000, head(look), pose, seat, app.x / 1000, app.y / 1000, hands, min, max, pets)
        }
        for (i in plan.items) {
            if (i.z != 0) continue
            val poly = Interior.corners(i); val c = mid(i)
            when (i.kind) {
                "chair", "armchair" -> {
                    // sat on, facing the table it stands at (hands on it: eating), else out the way one comes
                    val t = tables.minByOrNull { (mid(it) - c).len }?.takeIf { (mid(it) - c).len < 1500 }
                    val (app, out0) = beside(poly, 380.0, t?.let { c + (c - mid(it)) }) ?: continue
                    val look = if (t != null) (mid(t) - c).norm() else out0
                    add(c, look, Pose.SIT, 0.45, app, hands = if (t != null) 0.74 else 0.0, min = 12.0, max = 30.0)
                }
                "sofa" -> {
                    val (app, out0) = beside(poly, 400.0) ?: continue
                    val along = out0.left()
                    for (k in listOf(-1.0, 0.0, 1.0)) add(c + along * (k * maxOf(i.w, i.d) / 3.2), out0, Pose.SIT, 0.42, app, min = 15.0, max = 40.0, pets = k == 0.0)
                }
                "bed", "bed1" -> {
                    val (app, _) = beside(poly, 400.0) ?: continue
                    // lying along the bed
                    val r = Math.toRadians(i.rot.toDouble()); val u = P(cos(r), sin(r)); val v = u.left()
                    val long = if (i.w >= i.d) u else v
                    add(c, long * -1.0, Pose.LIE, minOf(i.h, 600) / 1000.0, app, min = 20.0, max = 45.0, pets = true)
                }
                "desk" -> beside(poly, 380.0)?.let { (app, out0) -> add(c + out0 * (minOf(i.w, i.d) / 2.0 + 250), out0 * -1.0, Pose.SIT, 0.45, app, hands = 0.74, min = 15.0, max = 35.0) }
                "table" -> if (plan.items.none { it.kind == "chair" && (mid(it) - c).len < 1500 })
                    beside(poly, 330.0)?.let { (app, out0) -> add(app, out0 * -1.0, Pose.WORK, 0.0, app, min = 10.0, max = 25.0) }
                "stove", "sink", "washer", "bath", "fridge", "cabinet", "fireplace" ->
                    beside(poly, 330.0)?.let { (app, out0) -> add(app, out0 * -1.0, if (i.kind == "fireplace") Pose.STAND else Pose.WORK, 0.0, app, min = 6.0, max = 18.0) }
            }
        }
        if (groundY != null) for (m in yard) {
            val y = m.yard ?: continue
            val poly = Models.corners(m)
            val c = P(poly.sumOf { it.x } / 4, poly.sumOf { it.y } / 4)
            when (y.kind) {
                YardKind.BBQ -> {
                    val (app, out0) = beside(poly, 380.0) ?: continue
                    add(app, out0 * -1.0, Pose.WORK, 0.0, app, min = 15.0, max = 35.0)
                    // and someone keeping the cook company
                    val by = app + out0 * 900.0 + out0.left() * 500.0
                    if (free(by)) add(by, (c - by).norm(), Pose.STAND, 0.0, by, min = 10.0, max = 25.0)
                }
                YardKind.SWING -> {
                    // seated on it facing across the beam, swinging to and fro
                    val e0 = poly[1] - poly[0]; val e1 = poly[2] - poly[1]
                    val short = if (e0.len >= e1.len) e1 else e0
                    val face = short.norm(); val half = short.len / 2
                    val app = listOf(c + face * (half + 450), c - face * (half + 450)).firstOrNull { free(it) } ?: continue
                    add(c, (app - c).norm(), Pose.SWING, 0.5, app, min = 10.0, max = 25.0)
                }
                YardKind.GAZEBO, YardKind.CANOPY -> if (free(c)) add(c, P(0.0, 1.0), Pose.STAND, 0.0, c, min = 8.0, max = 20.0)
                YardKind.TREE -> {
                    val by = c + P(900.0, 0.0)
                    if (free(by)) add(by, (c - by).norm(), Pose.STAND, 0.0, by, min = 6.0, max = 15.0)
                }
                else -> {}
            }
        }
        return out
    }

    /** As many of each kind as asked: [people] (every third a child), [cats], [dogs]. */
    fun set(people: Int, cats: Int, dogs: Int) {
        fun want(k: WalkerKind, n: Int) {
            val have = walkers.filter { it.kind == k }
            if (have.size > n) for (w in have.drop(n)) { w.spot?.taken = null; walkers.remove(w) }
            // every other one starts outside (when there is a yard)
            repeat(n - have.size) { (spot(groundY == null || born++ % 2 == 0, strict = true) ?: spot(null))?.let { p ->
                walkers += Walker(k, p.x, p.y, rnd.nextInt(1000)).also { it.wait = rnd.nextDouble() * 2 } } }
        }
        val children = people / 3
        want(WalkerKind.ADULT, people - children); want(WalkerKind.CHILD, children)
        want(WalkerKind.CAT, cats); want(WalkerKind.DOG, dogs)
    }

    /** What to do next: go and do something the plan offers, or stroll to a free spot. */
    private fun next(w: Walker) {
        val here = P(w.x, w.z)
        val busy = if (w.human) 0.7 else if (w.kind == WalkerKind.CAT) 0.35 else 0.0
        if (rnd.nextDouble() < busy) {
            val open = spots.filter { it.taken == null && (w.human || it.forPets) }.shuffled(rnd)
                // children go for the swing first
                .sortedBy { if (w.kind == WalkerKind.CHILD && it.pose == Pose.SWING) 0 else 1 }
            for (s in open.take(6)) {
                val p = path(here, P(s.ax, s.az)) ?: continue
                s.taken = w; w.spot = s; w.route.clear(); w.route.addAll(p)
                return
            }
        }
        val indoor = inRoom(w.x, w.z)
        for (i in 0 until 12) {
            val p = spot(indoor) ?: continue
            val r = path(here, p) ?: continue
            w.route.clear(); w.route.addAll(r)
            return
        }
    }

    /** Moves everyone on by [dt] seconds. */
    fun step(dt: Double) {
        for (w in walkers) {
            if (w.wait > 0) {
                w.wait -= dt
                if (w.atSpot) w.phase += dt
                if (w.wait <= 0 && w.atSpot) {
                    // done: off the chair (the bed, the swing) to where it came from
                    val s = w.spot!!
                    w.atSpot = false; s.taken = null; w.spot = null
                    w.x = s.ax; w.z = s.az
                }
                continue
            }
            val t = w.route.firstOrNull()
            if (t == null) {
                val s = w.spot
                if (s != null) {
                    // there: on the chair, at the stove, on the swing…
                    w.atSpot = true; w.x = s.x; w.z = s.z; w.heading = s.heading; w.phase = 0.0
                    w.wait = s.minS + rnd.nextDouble() * (s.maxS - s.minS)
                } else {
                    // a pause (a dog or a cat lies down a while), then on
                    w.wait = 0.5 + rnd.nextDouble() * (if (w.human) 3.0 else 6.0)
                    next(w)
                }
                continue
            }
            val dx = t.x - w.x; val dz = t.y - w.z
            val d = kotlin.math.sqrt(dx * dx + dz * dz)
            if (d < 0.05) { w.route.removeFirst(); continue }
            val s = minOf(d, w.speed * dt)
            w.x += dx / d * s; w.z += dz / d * s
            w.heading = kotlin.math.atan2(dx, dz)
            w.phase += s * (if (w.human) 5.5 else 9.0)
        }
    }

    /** Where a walker's feet are, metres: the floor indoors, the ground outside. */
    private fun feet(w: Walker): Float = if (groundY != null && !inRoom(w.x, w.z))
        groundY + (levels.firstOrNull { Geo.inside(P(w.x * 1000, w.z * 1000), it.first) }?.second ?: 0f) else floorY

    /** Everyone as boxes, in the vertex layout of [Mesh] ([Mesh.STRIDE] floats a vertex). */
    fun vertices(): FloatArray {
        val out = ArrayList<Float>(walkers.size * 500)
        for (w in walkers) figure(out, w, feet(w))
        return out.toFloatArray()
    }

    private fun figure(out: ArrayList<Float>, w: Walker, y0: Float) {
        val pose = w.pose
        val s = w.spot
        // on the swing: carried to and fro along the way it faces
        val swingBy = if (pose == Pose.SWING) 0.45 * sin(w.phase * 2.2) else 0.0
        val fw = P(sin(w.heading), cos(w.heading)); val side = P(fw.y, -fw.x)
        val c = P(w.x, w.z) + fw * swingBy
        val dm = Math.round(y0 * 10).toFloat()
        /** A box: centred [along] ahead and [across] to the side of the walker, [l] long, [wd] wide, from [b] to [t] m up. */
        fun box(along: Double, across: Double, l: Double, wd: Double, b: Double, t: Double, col: Int) {
            val m = c + fw * along + side * across
            val pts = listOf(m - fw * (l / 2) - side * (wd / 2), m + fw * (l / 2) - side * (wd / 2), m + fw * (l / 2) + side * (wd / 2), m - fw * (l / 2) + side * (wd / 2))
            val yb = y0 + b.toFloat(); val yt = y0 + t.toFloat()
            fun v(p: P, y: Float, n: P, ny: Float) {
                out += p.x.toFloat(); out += y; out += p.y.toFloat()
                out += n.x.toFloat(); out += ny; out += n.y.toFloat()
                out += (col shr 16 and 255) / 255f; out += (col shr 8 and 255) / 255f; out += (col and 255) / 255f
                out += 0f; out += 0f; out += 10f * dm; out += -1f
            }
            fun quad(a: P, b2: P, n: P) { v(a, yb, n, 0f); v(b2, yb, n, 0f); v(b2, yt, n, 0f); v(a, yb, n, 0f); v(b2, yt, n, 0f); v(a, yt, n, 0f) }
            for (i in 0..3) { val a = pts[i]; val b2 = pts[(i + 1) % 4]; quad(a, b2, (b2 - a).norm().left() * -1.0) }
            val up = P(0.0, 0.0)
            v(pts[0], yt, up, 1f); v(pts[1], yt, up, 1f); v(pts[2], yt, up, 1f); v(pts[0], yt, up, 1f); v(pts[2], yt, up, 1f); v(pts[3], yt, up, 1f)
            v(pts[0], yb, up, -1f); v(pts[2], yb, up, -1f); v(pts[1], yb, up, -1f); v(pts[0], yb, up, -1f); v(pts[3], yb, up, -1f); v(pts[2], yb, up, -1f)
        }
        val walking = w.wait <= 0 && !w.atSpot
        val swing = if (walking) sin(w.phase) else 0.0
        when (w.kind) {
            WalkerKind.ADULT, WalkerKind.CHILD -> {
                val k = if (w.kind == WalkerKind.ADULT) 1.0 else 0.68
                val shirt = SHIRTS[w.look % SHIRTS.size]; val pants = PANTS[(w.look / 7) % PANTS.size]; val skin = SKIN[(w.look / 3) % SKIN.size]
                val hair = HAIR[(w.look / 11) % HAIR.size]
                when (pose) {
                    Pose.LIE -> {
                        // along the bed
                        val b = s?.seat ?: 0.5
                        box(-0.45 * k, 0.0, 0.85 * k, 0.32 * k, b, b + 0.16 * k, pants)
                        box(0.2 * k, 0.0, 0.62 * k, 0.4 * k, b, b + 0.2 * k, shirt)
                        box(0.62 * k, 0.0, 0.22 * k, 0.18 * k, b, b + 0.2 * k, skin)
                        box(0.73 * k, 0.0, 0.05 * k, 0.19 * k, b, b + 0.2 * k, hair)
                    }
                    Pose.SIT, Pose.SWING -> {
                        val seat = s?.seat ?: 0.45
                        // thighs forward on the seat, shins down (on the swing they dangle and kick)
                        val kick = if (pose == Pose.SWING) 0.12 * sin(w.phase * 2.2) else 0.0
                        for (sd in listOf(-1.0, 1.0)) {
                            box(0.2 * k, 0.09 * k * sd, 0.42 * k, 0.13 * k, seat, seat + 0.14 * k, pants)
                            box(0.38 * k + kick, 0.09 * k * sd, 0.12 * k, 0.12 * k, maxOf(0.0, seat - 0.45 * k), seat + 0.02, pants)
                        }
                        val top = seat + 0.6 * k
                        box(0.0, 0.0, 0.22 * k, 0.4 * k, seat, top, shirt)
                        box(0.0, 0.0, 0.2 * k, 0.18 * k, top + 0.01, top + 0.22 * k, skin)
                        box(-0.01 * k, 0.0, 0.21 * k, 0.19 * k, top + 0.2 * k, top + 0.29 * k, hair)
                        val hands = s?.hands ?: 0.0
                        for (sd in listOf(-1.0, 1.0)) {
                            if (pose == Pose.SWING) box(0.0, 0.24 * k * sd, 0.08 * k, 0.08 * k, top - 0.1 * k, top + 0.5, shirt) // holding the ropes
                            else if (hands > 0) box(0.25 * k + 0.03 * sin(w.phase * 3 + sd), 0.2 * k * sd, 0.42 * k, 0.08 * k, hands + 0.02, hands + 0.1, shirt) // on the table: eating, working
                            else box(0.03 * k, 0.24 * k * sd, 0.1 * k, 0.08 * k, seat + 0.1, top - 0.02, shirt)
                        }
                    }
                    else -> {
                        val work = pose == Pose.WORK
                        // legs stride front and back, arms the other way; busy hands reach forward and stir
                        for ((sd, sg) in listOf(-1.0 to 1.0, 1.0 to -1.0)) {
                            box(0.13 * k * swing * sg, 0.08 * k * sd, 0.14 * k, 0.12 * k, 0.0, 0.86 * k, pants)
                            if (work) box(0.22 * k + 0.04 * sin(w.phase * 4 + sd), 0.19 * k * sd, 0.42 * k, 0.08 * k, 1.12 * k, 1.2 * k, shirt)
                            else box(-0.1 * k * swing * sg, 0.24 * k * sd, 0.1 * k, 0.08 * k, 0.78 * k, 1.42 * k, shirt)
                        }
                        box(0.0, 0.0, 0.22 * k, 0.4 * k, 0.84 * k, 1.46 * k, shirt)
                        box(0.0, 0.0, 0.2 * k, 0.18 * k, 1.47 * k, 1.68 * k, skin)
                        box(-0.01 * k, 0.0, 0.21 * k, 0.19 * k, 1.66 * k, 1.75 * k, hair)
                    }
                }
            }
            WalkerKind.CAT, WalkerKind.DOG -> {
                val dog = w.kind == WalkerKind.DOG
                val k = if (dog) 1.0 else 0.5
                val fur = if (dog) DOGS[w.look % DOGS.size] else CATS[w.look % CATS.size]
                // resting (lying on the sofa, the bed or the floor): no legs, the body down
                val lying = !walking
                val base = if (w.atSpot) s?.seat ?: 0.0 else 0.0
                val legH = if (lying) 0.0 else if (dog) 0.32 else 0.13
                if (!lying) for ((a, sd) in listOf(0.25 to -1.0, 0.25 to 1.0, -0.25 to -1.0, -0.25 to 1.0))
                    box(a * k + 0.05 * swing * sd * (if (a > 0) 1 else -1), 0.09 * k * sd, 0.07 * k, 0.07 * k, 0.0, legH + 0.02, fur)
                val b = base + legH
                box(0.0, 0.0, 0.72 * k, (if (lying) 0.3 else 0.24) * k, b, b + (if (lying) 0.16 else 0.22) * k, fur)
                box(0.42 * k, 0.0, 0.2 * k, 0.18 * k, b + 0.06 * k, b + 0.28 * k, fur)
                box(0.56 * k, 0.0, 0.1 * k, 0.1 * k, b + 0.08 * k, b + 0.17 * k, if (dog) 0x3B2A20 else 0xE8A0A8)
                box(0.42 * k, -0.06 * k, 0.05 * k, 0.05 * k, b + 0.28 * k, b + 0.36 * k, fur)
                box(0.42 * k, 0.06 * k, 0.05 * k, 0.05 * k, b + 0.28 * k, b + 0.36 * k, fur)
                if (lying) box(-0.5 * k, 0.12 * k, 0.3 * k, 0.05, b, b + 0.05, fur)
                else box(-0.42 * k, 0.03 * swing, 0.06, 0.05, b + 0.15 * k, b + (if (dog) 0.4 else 0.5) * k, fur)
            }
        }
    }

    private companion object {
        val SHIRTS = intArrayOf(0x2F6DB5, 0xC0392B, 0x27AE60, 0xF1C40F, 0x8E44AD, 0xECF0F1, 0x16A085, 0xE67E22)
        val PANTS = intArrayOf(0x2C3E50, 0x34495E, 0x5D4037, 0x1F3A5F, 0x7F8C8D)
        val SKIN = intArrayOf(0xF1C27D, 0xE0AC69, 0xC68642, 0x8D5524, 0xFFDBAC)
        val HAIR = intArrayOf(0x2B1B10, 0x4A3020, 0x9A6B3A, 0xD8B56A, 0x1A1A1A)
        val CATS = intArrayOf(0xE08A3C, 0x6E6E6E, 0x2A2A2A, 0xF2EDE4)
        val DOGS = intArrayOf(0x8B5A2B, 0xC89B5E, 0x2E2620, 0xE8DCC8)
    }
}
