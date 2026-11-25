package com.dawoyan.roomik.core

/**
 * The ground as flat pieces with the dips cut out of it: areas set lower than the ground round them ([Road.level] < 0)
 * are holes in the ground, their own surface lower down with sides from it up to the ground.
 */
object Terrain {
    /** Rows of the ground between dips are cut this tall at most, mm (slanted edges follow in steps this high). */
    const val ROW = 100.0

    /** Where the polygon [poly] is crossed by the line at [y]: its inside as x intervals, sorted. */
    fun spans(poly: List<P>, y: Double): List<Pair<Double, Double>> {
        val xs = ArrayList<Double>()
        for (k in poly.indices) {
            val a = poly[k]; val b = poly[(k + 1) % poly.size]
            if ((a.y <= y && b.y > y) || (b.y <= y && a.y > y)) xs += a.x + (y - a.y) / (b.y - a.y) * (b.x - a.x)
        }
        xs.sort()
        return (0 until xs.size / 2).map { xs[2 * it] to xs[2 * it + 1] }
    }

    /** Intervals put together where they overlap. */
    private fun union(iv: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        for ((a, b) in iv.sortedBy { it.first }) {
            val l = out.lastOrNull()
            if (l != null && a <= l.second) out[out.size - 1] = l.first to maxOf(l.second, b) else out += a to b
        }
        return out
    }

    /**
     * The rectangle ([x0], [y0])–([x1], [y1]) without the [holes]: rectangles (4 corners each) covering the rest.
     * Away from the holes one rectangle each above and below them; across them rows, each cut at the holes' edges.
     */
    fun groundPieces(x0: Double, y0: Double, x1: Double, y1: Double, holes: List<List<P>>): List<List<P>> {
        fun rect(ax: Double, ay: Double, bx: Double, by: Double) = listOf(P(ax, ay), P(bx, ay), P(bx, by), P(ax, by))
        val hs = holes.filter { it.size >= 3 }
        if (hs.isEmpty()) return listOf(rect(x0, y0, x1, y1))
        val hy0 = hs.minOf { h -> h.minOf { it.y } }.coerceIn(y0, y1); val hy1 = hs.maxOf { h -> h.maxOf { it.y } }.coerceIn(y0, y1)
        val out = ArrayList<List<P>>()
        if (hy0 > y0) out += rect(x0, y0, x1, hy0)
        if (hy1 < y1) out += rect(x0, hy1, x1, y1)
        // row edges: every corner's y (so level edges are exact), and in between no taller than ROW
        val cuts = (hs.flatMap { h -> h.map { it.y } } + listOf(hy0, hy1)).filter { it in hy0..hy1 }.distinct().sorted()
        val ys = ArrayList<Double>()
        for (k in cuts.indices) {
            ys += cuts[k]
            if (k + 1 < cuts.size) { val n = Math.ceil((cuts[k + 1] - cuts[k]) / ROW).toInt(); for (i in 1 until n) ys += cuts[k] + (cuts[k + 1] - cuts[k]) * i / n }
        }
        for (k in 0 until ys.size - 1) {
            val a = ys[k]; val b = ys[k + 1]
            if (b - a < 0.5) continue
            val inside = union(hs.flatMap { spans(it, (a + b) / 2) })
            var x = x0
            for ((s0, s1) in inside) {
                if (s0 > x) out += rect(x, a, minOf(s0, x1), b)
                x = maxOf(x, s1)
            }
            if (x < x1) out += rect(x, a, x1, b)
        }
        return out
    }

    /**
     * The polygon [poly] (a room's floor) without the [holes] that cross it, as rectangles in rows; null when no hole
     * touches it (it is filled whole as before).
     */
    fun cut(poly: List<P>, holes: List<List<P>>): List<List<P>>? {
        if (poly.size < 3) return null
        val y0 = poly.minOf { it.y }; val y1 = poly.maxOf { it.y }; val x0 = poly.minOf { it.x }; val x1 = poly.maxOf { it.x }
        val hs = holes.filter { h -> h.size >= 3 && h.maxOf { it.x } > x0 && h.minOf { it.x } < x1 && h.maxOf { it.y } > y0 && h.minOf { it.y } < y1 &&
            (h.any { Geo.inside(it, poly) } || poly.any { Geo.inside(it, h) } || h.indices.any { k -> poly.indices.any { j ->
                Geo.intersect(h[k], h[(k + 1) % h.size], poly[j], poly[(j + 1) % poly.size]) != null } }) }
        if (hs.isEmpty()) return null
        val cuts = (poly.map { it.y } + hs.flatMap { h -> h.map { it.y } }).filter { it in y0..y1 }.distinct().sorted()
        val ys = ArrayList<Double>()
        for (k in cuts.indices) {
            ys += cuts[k]
            if (k + 1 < cuts.size) { val n = Math.ceil((cuts[k + 1] - cuts[k]) / ROW).toInt(); for (i in 1 until n) ys += cuts[k] + (cuts[k + 1] - cuts[k]) * i / n }
        }
        val out = ArrayList<List<P>>()
        for (k in 0 until ys.size - 1) {
            val a = ys[k]; val b = ys[k + 1]
            if (b - a < 0.5) continue
            val mid = (a + b) / 2
            val holeIv = union(hs.flatMap { spans(it, mid) })
            for ((s0, s1) in spans(poly, mid)) {
                var x = s0
                for ((h0, h1) in holeIv) {
                    if (h1 <= x || h0 >= s1) continue
                    if (h0 > x) out += listOf(P(x, a), P(h0, a), P(h0, b), P(x, b))
                    x = maxOf(x, h1)
                }
                if (x < s1) out += listOf(P(x, a), P(s1, a), P(s1, b), P(x, b))
            }
        }
        return out
    }
}
