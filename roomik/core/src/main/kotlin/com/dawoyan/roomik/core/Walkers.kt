package com.dawoyan.roomik.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Who walks round the 3D view: grown-ups (1.75 m), children (1.2 m), cats and dogs. */
enum class WalkerKind { ADULT, CHILD, CAT, DOG }

/** One figure: where it is (metres, on the plan) and where it is going. */
class Walker(val kind: WalkerKind, var x: Double, var z: Double, val look: Int) {
    var tx = x; var tz = z
    var heading = 0.0
    /** The stride: legs and arms swing with it. */
    var phase = 0.0
    /** Seconds left standing still before walking on. */
    var wait = 0.0
    val speed: Double get() = when (kind) { WalkerKind.ADULT -> 1.1; WalkerKind.CHILD -> 1.0; WalkerKind.CAT -> 0.55; WalkerKind.DOG -> 0.95 }
}

/**
 * People and pets wandering on one floor of [plan] (the floor's floor at [floorY] metres): in its rooms, and outside on
 * the ground at [groundY] when the floor is on the ground (null: indoors only). They go from spot to spot along straight
 * lines that pass no wall (doors are fine), and stand a while between walks.
 */
class Crowd(private val plan: Plan, private val floorY: Float, private val groundY: Float?, minX: Float, minZ: Float, maxX: Float, maxZ: Float, seed: Int = 7,
    /** Yard areas lying lower or higher than the ground: outline (mm) and how much, metres. */
    private val levels: List<Pair<List<P>, Float>> = emptyList(),
    /** More things in the way (mm): cars, swings, trees, furniture of the yard… */
    obstacles: List<List<P>> = emptyList(),
    /** Lines nobody crosses (mm): fences. */
    private val barriers: List<Pair<P, P>> = emptyList()) {
    private val rnd = Random(seed)
    private val rooms = Rooms.detect(plan)
    private val x0 = minX - 2.0; private val x1 = maxX + 2.0
    private val z0 = minZ - 2.0; private val z1 = maxZ + 2.0
    /** In and out are the same level: people may walk out of the house and back. */
    private val levelWithGround = groundY != null && abs(groundY - floorY) < 0.12
    private val blocked: List<List<P>> = plan.stairs.flatMap { Stairs.shape(plan, it).pieces } +
        plan.items.filter { it.z == 0 }.map { Interior.corners(it) } + plan.pillars.map { Pillars.corners(it) } +
        plan.models.map { Models.corners(it) } + obstacles
    val walkers = ArrayList<Walker>()

    private fun inRoom(x: Double, z: Double) = rooms.any { Geo.inside(P(x * 1000, z * 1000), it.polygon) }

    /** A free spot: in a room, or outside on the ground; off walls (35 cm), stairs, furniture and pillars. */
    private fun spot(indoor: Boolean?, strict: Boolean = false): P? {
        repeat(60) {
            val x = x0 + rnd.nextDouble() * (x1 - x0); val z = z0 + rnd.nextDouble() * (z1 - z0)
            val q = P(x * 1000, z * 1000)
            val inside = inRoom(x, z)
            if (!inside && groundY == null) return@repeat
            if (indoor != null && (strict || !levelWithGround) && inside != indoor) return@repeat
            if (blocked.any { Geo.inside(q, it) }) return@repeat
            val clear = plan.walls.all { w ->
                val a = plan.pos(w.a); val b = plan.pos(w.b)
                a == null || b == null || Geo.distToSegment(q, a, b) - w.thickness / 2.0 > 350
            }
            if (clear) return P(x, z)
        }
        return null
    }

    /** As many of each kind as asked: [people] (every third a child), [cats], [dogs]. */
    fun set(people: Int, cats: Int, dogs: Int) {
        fun want(k: WalkerKind, n: Int) {
            val have = walkers.filter { it.kind == k }
            if (have.size > n) walkers.removeAll(have.drop(n).toSet())
            repeat(n - have.size) { i -> (spot(groundY == null || (walkers.size + i) % 2 == 0, strict = true) ?: spot(null))?.let { p -> walkers += Walker(k, p.x, p.y, rnd.nextInt(1000)).also { it.wait = rnd.nextDouble() * 2 } } }
        }
        val children = people / 3
        want(WalkerKind.ADULT, people - children); want(WalkerKind.CHILD, children)
        want(WalkerKind.CAT, cats); want(WalkerKind.DOG, dogs)
    }

    /** Moves everyone on by [dt] seconds. */
    fun step(dt: Double) {
        for (w in walkers) {
            if (w.wait > 0) { w.wait -= dt; continue }
            val dx = w.tx - w.x; val dz = w.tz - w.z
            val d = kotlin.math.sqrt(dx * dx + dz * dz)
            if (d < 0.05) {
                // there: stand a while, then pick the next spot that can be walked to
                w.wait = 0.5 + rnd.nextDouble() * (if (w.kind == WalkerKind.CAT) 5.0 else 2.5)
                val indoor = inRoom(w.x, w.z)
                for (i in 0 until 12) {
                    val p = spot(indoor) ?: continue
                    val a = P(w.x * 1000, w.z * 1000); val b = P(p.x * 1000, p.y * 1000)
                    if (Interior.canWalk(plan, a, b) && barriers.none { (u, v) -> Geo.intersect(a, b, u, v) != null } &&
                        blocked.none { poly -> (1..9).any { k -> Geo.inside(a + (b - a) * (k / 10.0), poly) } }) { w.tx = p.x; w.tz = p.y; break }
                }
                continue
            }
            val s = minOf(d, w.speed * dt)
            w.x += dx / d * s; w.z += dz / d * s
            w.heading = kotlin.math.atan2(dx, dz)
            w.phase += s * (if (w.kind == WalkerKind.CAT || w.kind == WalkerKind.DOG) 9.0 else 5.5)
        }
    }

    /** Where a walker's feet are, metres: the floor indoors, the ground outside. */
    private fun feet(w: Walker): Float = if (groundY != null && !inRoom(w.x, w.z))
        groundY + (levels.firstOrNull { Geo.inside(P(w.x * 1000, w.z * 1000), it.first) }?.second ?: 0f) else floorY

    /** Everyone as boxes, in the vertex layout of [Mesh] ([Mesh.STRIDE] floats a vertex). */
    fun vertices(): FloatArray {
        val out = ArrayList<Float>(walkers.size * 400)
        for (w in walkers) figure(out, w, feet(w))
        return out.toFloatArray()
    }

    private fun figure(out: ArrayList<Float>, w: Walker, y0: Float) {
        val fw = P(sin(w.heading), cos(w.heading)); val side = P(fw.y, -fw.x)
        val c = P(w.x, w.z)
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
        val swing = if (w.wait > 0) 0.0 else sin(w.phase)
        when (w.kind) {
            WalkerKind.ADULT, WalkerKind.CHILD -> {
                val k = if (w.kind == WalkerKind.ADULT) 1.0 else 0.68
                val shirt = SHIRTS[w.look % SHIRTS.size]; val pants = PANTS[(w.look / 7) % PANTS.size]; val skin = SKIN[(w.look / 3) % SKIN.size]
                val hair = HAIR[(w.look / 11) % HAIR.size]
                // legs stride front and back, arms the other way
                for ((s, sg) in listOf(-1.0 to 1.0, 1.0 to -1.0)) {
                    box(0.13 * k * swing * sg, 0.08 * k * s, 0.14 * k, 0.12 * k, 0.0, 0.86 * k, pants)
                    box(-0.1 * k * swing * sg, 0.24 * k * s, 0.1 * k, 0.08 * k, 0.78 * k, 1.42 * k, shirt)
                }
                box(0.0, 0.0, 0.22 * k, 0.4 * k, 0.84 * k, 1.46 * k, shirt)
                box(0.0, 0.0, 0.2 * k, 0.18 * k, 1.47 * k, 1.68 * k, skin)
                box(-0.01 * k, 0.0, 0.21 * k, 0.19 * k, 1.66 * k, 1.75 * k, hair)
            }
            WalkerKind.CAT, WalkerKind.DOG -> {
                val dog = w.kind == WalkerKind.DOG
                val k = if (dog) 1.0 else 0.5
                val fur = if (dog) DOGS[w.look % DOGS.size] else CATS[w.look % CATS.size]
                val legH = if (dog) 0.32 else 0.13
                for ((a, s) in listOf(0.25 to -1.0, 0.25 to 1.0, -0.25 to -1.0, -0.25 to 1.0))
                    box(a * k + 0.05 * swing * s * (if (a > 0) 1 else -1), 0.09 * k * s, 0.07 * k, 0.07 * k, 0.0, legH + 0.02, fur)
                box(0.0, 0.0, 0.72 * k, 0.24 * k, legH, legH + 0.22 * k, fur)
                // head ahead and up, and a nose (a dog's muzzle)
                box(0.42 * k, 0.0, 0.2 * k, 0.18 * k, legH + 0.14 * k, legH + 0.36 * k, fur)
                box(0.56 * k, 0.0, 0.1 * k, 0.1 * k, legH + 0.16 * k, legH + 0.25 * k, if (dog) 0x3B2A20 else 0xE8A0A8)
                // ears and a tail held up
                box(0.42 * k, -0.06 * k, 0.05 * k, 0.05 * k, legH + 0.36 * k, legH + 0.44 * k, fur)
                box(0.42 * k, 0.06 * k, 0.05 * k, 0.05 * k, legH + 0.36 * k, legH + 0.44 * k, fur)
                box(-0.42 * k, 0.03 * swing, 0.06, 0.05, legH + 0.15 * k, legH + (if (dog) 0.4 else 0.5) * k, fur)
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
