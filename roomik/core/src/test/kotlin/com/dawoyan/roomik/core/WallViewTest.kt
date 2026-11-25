package com.dawoyan.roomik.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WallViewTest {
    private val empty = Plan("t", "t")

    /** A room 4 × 3 m with a board and a socket on its right wall (x = 4000), joined by a cable along it. */
    private fun room(): Plan {
        var p = PlanOps.addRect(empty, 0, 0, 4000, 3000, 200)
        p = PlanOps.addPoint(p, PointKind.BOARD, P(3950.0, 500.0), 500.0)!!
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(3950.0, 2500.0), 500.0)!!
        val (b, s) = p.points.map { it.id }
        return PlanOps.addRoute(p, b, s, emptyList(), RouteLevel.CEILING)
    }

    private fun rightWall(p: Plan) = p.walls.first { w -> listOf(w.a, w.b).all { p.node(it)!!.x == 4000 } }

    @Test fun faceShowsDevicesAndCableFromInside() {
        val p = room()
        val w = rightWall(p)
        // the inside of the right wall faces -x
        val side = if (dot((p.pos(w.b)!! - p.pos(w.a)!!).norm().left(), P(-1.0, 0.0)) > 0) 1 else -1
        val f = assertNotNull(WallView.face(p, w.id, side))
        val v = WallView.build(p, f)
        assertEquals(2, v.devices.count { !it.behind })
        val socket = v.devices.first { it.point.kind == PointKind.SOCKET }
        val board = v.devices.first { it.point.kind == PointKind.BOARD }
        // looking at the wall from inside (towards +x), plan y = 0 is on the left: the board (y 500) left of the socket
        assertTrue(board.u < socket.u, "board ${board.u} socket ${socket.u}")
        assertEquals(socket.point.height.toDouble(), socket.z)
        // the cable: up from the board, along under the ceiling, down to the socket
        val runs = v.cables.filter { !it.behind && !it.stub }
        assertTrue(runs.any { kotlin.math.abs(it.u0 - it.u1) < 1 && it.z0 != it.z1 }, "vertical drop")
        assertTrue(runs.any { kotlin.math.abs(it.z0 - it.z1) < 1 && kotlin.math.abs(it.u1 - it.u0) > 1500 }, "run along")
        assertTrue(WallView.hasAnything(v))
        // from outside the same things are behind
        val out = WallView.build(p, WallView.face(p, w.id, -side)!!)
        assertTrue(out.devices.isEmpty())
        assertTrue(!WallView.hasAnything(out))
    }

    @Test fun movingUpAndAlongKeepsTheCable() {
        var p = room()
        val w = rightWall(p)
        val f = WallView.face(p, w.id, 1)!!
        val s = p.points.first { it.kind == PointKind.SOCKET }
        p = WallView.setHeight(p, f, s.id, 1100)
        assertEquals(1100, p.points.first { it.id == s.id }.height)
        p = WallView.setHeight(p, f, s.id, 99999)
        assertEquals(f.height - 50, p.points.first { it.id == s.id }.height)
        val before = WallView.build(p, f).devices.first { it.point.id == s.id }.u
        p = WallView.slide(p, f, s.id, before - 700)
        val moved = p.points.first { it.id == s.id }
        assertEquals(4000, moved.x)
        assertEquals(before - 700, WallView.build(p, f).devices.first { it.point.id == s.id }.u, 1.0)
        assertEquals(1, p.routes.size)
    }

    @Test fun tagsNumberPiecesFromTheBoard() {
        var p = room()
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(2000.0, 2950.0), 500.0)!!
        val (_, s1, s2) = p.points.map { it.id }
        p = PlanOps.addRoute(p, s1, s2, emptyList(), RouteLevel.CEILING)
        val tags = CableTags.of(p, 0)
        assertEquals(setOf("1-1a", "1-1b"), tags.values.toSet())
        assertEquals("1-1a", tags[p.routes.first().id])
    }

    @Test fun aRoomSideOfTwoWallsIsOneFace() {
        var p = PlanOps.addRect(empty, 0, 0, 4000, 3000, 200)
        // a wall going off the right side splits it into two pieces
        p = PlanOps.addWall(p, 4000, 1500, 6000, 1500, 200)
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(3950.0, 500.0), 500.0)!!
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(3950.0, 2500.0), 500.0)!!
        val room = Rooms.detect(p).single()
        val faces = WallView.roomFaces(p, room)
        assertEquals(4, faces.size)
        val right = faces.single { it.walls.size == 2 }
        // from inner corner to inner corner
        assertEquals(2800.0, right.length, 1.0)
        val v = WallView.build(p, right)
        assertEquals(2, v.devices.count { !it.behind && it.point.kind == PointKind.SOCKET })
        // outside: the right side is two faces (the wall going off is between them), plus that wall's two sides
        val out = WallView.outsideFaces(p)
        assertTrue(out.none { f -> f.walls.containsAll(right.walls) })
        assertTrue(WallView.faces(p).any { it.face.walls.size == 2 })
    }

    @Test fun cablesSharingARunGetTheirOwnLanes() {
        var p = room()
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(3950.0, 2000.0), 500.0)!!
        val (b, _, s2) = p.points.map { it.id }
        p = PlanOps.addRoute(p, b, s2, emptyList(), RouteLevel.CEILING)
        val w = rightWall(p)
        val side = if (dot((p.pos(w.b)!! - p.pos(w.a)!!).norm().left(), P(-1.0, 0.0)) > 0) 1 else -1
        val v = WallView.build(p, WallView.face(p, w.id, side)!!)
        val ceiling = v.cables.withIndex().filter { !it.value.behind && !it.value.stub && kotlin.math.abs(it.value.z0 - it.value.z1) < 1 }
        assertEquals(2, ceiling.map { it.value.id }.distinct().size)
        val lanes = WallView.lanes(v.cables)
        assertEquals(setOf(0, 1), ceiling.map { lanes[it.index] }.toSet())
        // the board's two drops overlap too
        val drops = v.cables.withIndex().filter { !it.value.stub && !it.value.behind && kotlin.math.abs(it.value.u0 - it.value.u1) < 1 && it.value.u0 < 1000 }
        assertEquals(2, drops.map { lanes[it.index] }.toSet().size)
    }

    @Test fun aWallEndingOnTheFaceSplitsIt() {
        // a long wall, and a short one ending on its face (not at a shared corner)
        var p = PlanOps.addWall(empty, 0, 0, 0, 6000, 200)
        p = PlanOps.addWall(p, 100, 3000, 2000, 3000, 200)
        val long = p.walls.first { w -> p.node(w.a)!!.x == 0 && p.node(w.b)!!.x == 0 }
        val f = WallView.faceOf(p, p.walls.filter { w -> p.node(w.a)!!.x == 0 && p.node(w.b)!!.x == 0 }.map { it.id }, P(1.0, 0.0))!!
        val pieces = WallView.split(p, f)
        assertEquals(2, pieces.size, "split at the short wall")
        assertTrue(pieces.all { it.length in 2500.0..3100.0 }, pieces.map { it.length }.toString())
        // from the other side nothing meets it: one face
        assertEquals(1, WallView.split(p, WallView.faceOf(p, listOf(long.id), P(-1.0, 0.0))!!).size)
    }

    @Test fun aFarAwayPointDoesNotSendCablesOutAndBack() {
        var p = PlanOps.addRect(empty, 0, 0, 4000, 3000, 200)
        p = PlanOps.addPoint(p, PointKind.BOARD, P(3950.0, 500.0), 500.0)!!
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(50.0, 2500.0), 500.0)!!
        // something left 150 m away on the plan
        p = p.copy(points = p.points + ElPoint(99, PointKind.LAMP, 150000, 150000))
        val s = p.points.first { it.kind == PointKind.SOCKET }
        val (after, laid) = Autoroute.join(p, listOf(s.id), RouteLevel.FLOOR)
        assertEquals(1, laid)
        val r = after.routes.single()
        val len = Cables.planLength(after, r)
        assertTrue(len < 10000, "cable is ${len} mm on the plan")
        assertTrue(Cables.plan(after, r)!!.all { it.x in -1500.0..5500.0 && it.y in -1500.0..4500.0 })
    }

    @Test fun newLightCablesTakeTheWiresLastSet() {
        var p = PlanOps.addRect(empty, 0, 0, 4000, 3000, 200).copy(lightCores = 2)
        p = PlanOps.addPoint(p, PointKind.BOARD, P(3950.0, 500.0), 500.0)!!
        p = PlanOps.addPoint(p, PointKind.LAMP, P(2000.0, 1500.0), 500.0)!!
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(50.0, 2500.0), 500.0)!!
        val (after, _) = Autoroute.join(p, p.points.filter { it.kind != PointKind.BOARD }.map { it.id }, RouteLevel.FLOOR)
        val lamp = after.points.first { it.kind == PointKind.LAMP }; val socket = after.points.first { it.kind == PointKind.SOCKET }
        assertEquals(2, after.routes.first { it.from == lamp.id || it.to == lamp.id }.cores)
        assertEquals(3, after.routes.first { it.from == socket.id || it.to == socket.id }.cores)
    }

    @Test fun spikesAreCut() {
        val p = PlanOps.addRect(empty, 0, 0, 8000, 6000, 200)
        // out 3 m, across 1 m, back 3 m: nothing in the way, so straight across
        val spiky = listOf(P(1000.0, 1000.0), P(1000.0, 4000.0), P(2000.0, 4000.0), P(2000.0, 1000.0))
        val clean = Autoroute.despike(p, spiky)
        assertEquals(listOf(P(1000.0, 1000.0), P(2000.0, 1000.0)), clean)
        // a short step beside a wall is kept
        val step = listOf(P(1000.0, 1000.0), P(1000.0, 1100.0), P(3000.0, 1100.0), P(3000.0, 1000.0))
        assertEquals(step, Autoroute.despike(p, step))
    }

    @Test fun aSourcePickedIsReachedAlongTheWalls() {
        var p = PlanOps.addRect(empty, 0, 0, 4000, 3000, 200)
        p = PlanOps.addWall(p, 2000, 0, 2000, 3000, 100)
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(1950.0, 2500.0), 500.0)!!
        p = PlanOps.addPoint(p, PointKind.SOCKET, P(3950.0, 2500.0), 500.0)!!
        p = p.copy(points = p.points + ElPoint(50, PointKind.JUNCTION, 1000, 1500, height = 2550))
        val s = p.points.first { it.kind == PointKind.SOCKET && it.x > 3000 }
        val after = PlanOps.setPointSource(p, s.id, 50, RouteLevel.CEILING)
        val r = after.routes.single()
        // laid with turns, not a straight diagonal line through the wall
        assertTrue(r.via.isNotEmpty())
        val pts = Cables.plan(after, r)!!
        assertTrue(pts.zipWithNext().all { (a, b) -> kotlin.math.abs(a.x - b.x) < 1 || kotlin.math.abs(a.y - b.y) < 1 })
    }

    @Test fun theGroundHasAHoleWhereAnAreaIsLower() {
        val hole = listOf(P(1000.0, 1000.0), P(3000.0, 1000.0), P(3000.0, 2000.0), P(1000.0, 2000.0))
        val pieces = Terrain.groundPieces(0.0, 0.0, 5000.0, 4000.0, listOf(hole))
        fun area(q: List<P>) = (q[1].x - q[0].x) * (q[2].y - q[1].y)
        // all of the ground but the hole
        assertEquals(5000.0 * 4000 - 2000.0 * 1000, pieces.sumOf { area(it) }, 1.0)
        // nothing over the hole
        assertTrue(pieces.none { q -> Geo.inside(P(2000.0, 1500.0), q) })
        // a slanted (triangular) hole: area within the row steps
        val tri = listOf(P(1000.0, 1000.0), P(3000.0, 1000.0), P(1000.0, 3000.0))
        val p2 = Terrain.groundPieces(0.0, 0.0, 5000.0, 4000.0, listOf(tri))
        assertEquals(5000.0 * 4000 - 2000.0 * 2000 / 2, p2.sumOf { area(it) }, 5000.0 * 4000 * 0.002)
    }

    @Test fun stairsAlongTheWallShowTheirSteps() {
        var p = PlanOps.addRect(empty, 0, 0, 5000, 3000, 200)
        // a straight flight up along the bottom wall (y = 3000), close to it
        p = p.copy(stairs = listOf(Stair(1, StairKind.STRAIGHT, x = 600, y = 2400, rot = 0, width = 900, length = 3000)))
        val room = Rooms.detect(p).single()
        val face = WallView.roomFaces(p, room).maxBy { f -> f.at(f.length / 2).y }
        val shapes = WallView.build(p, face).shapes
        val st = shapes.single { it.part == WallView.Part.STAIRS }
        // a stepped outline: many corners, going up to the floor above
        assertTrue(st.outline.size > 10, "${st.outline.size} corners")
        assertEquals((p.wallHeight + SLAB).toDouble(), st.outline.maxOf { it.second }, 1.0)
        // the far wall (top) sees nothing
        val top = WallView.roomFaces(p, room).minBy { f -> f.at(f.length / 2).y }
        assertTrue(WallView.build(p, top).shapes.isEmpty())
    }

    @Test fun aDipInsideARoomCutsItsFloor() {
        val room = listOf(P(0.0, 0.0), P(10000.0, 0.0), P(10000.0, 8000.0), P(0.0, 8000.0))
        val dip = listOf(P(2000.0, 2000.0), P(5000.0, 2000.0), P(5000.0, 4000.0), P(2000.0, 4000.0))
        val pieces = Terrain.cut(room, listOf(dip))!!
        fun area(q: List<P>) = (q[1].x - q[0].x) * (q[2].y - q[1].y)
        assertEquals(10000.0 * 8000 - 3000.0 * 2000, pieces.sumOf { area(it) }, 1.0)
        assertTrue(pieces.none { Geo.inside(P(3500.0, 3000.0), it) })
        // a dip elsewhere leaves the floor whole
        assertEquals(null, Terrain.cut(room, listOf(dip.map { P(it.x + 20000, it.y) })))
    }
}
