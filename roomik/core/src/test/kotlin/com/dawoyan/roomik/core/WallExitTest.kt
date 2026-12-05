package com.dawoyan.roomik.core

import kotlin.test.Test
import kotlin.test.assertEquals

class WallExitTest {
    @Test fun runDownTheWallIsLaidAgainstIt() {
        // a wall along y at x = 1000, 200 thick; a socket on its left face (normal -x)
        var p = PlanOps.addWall(Plan("t", "t"), 1000, 0, 1000, 3000, 200)
        p = p.copy(points = p.points + ElPoint(1, PointKind.SOCKET, 1000, 1000, nx = -1.0, ny = 0.0))
        // drawn: out of the wall to x = 780 (beyond the icon), then down to y = 2000
        val pts = listOf(P(1000.0, 1000.0), P(780.0, 1000.0), P(780.0, 2000.0))
        val s = WallExit.snap(p, 1, pts)
        // face at 900, lane 80 off it
        assertEquals(820.0, s[1].x, 0.5); assertEquals(820.0, s[2].x, 0.5); assertEquals(1000.0, s[1].y, 0.5)
    }

    @Test fun runOutIntoTheRoomStays() {
        var p = PlanOps.addWall(Plan("t", "t"), 1000, 0, 1000, 3000, 200)
        p = p.copy(points = p.points + ElPoint(1, PointKind.SOCKET, 1000, 1000, nx = -1.0, ny = 0.0))
        val pts = listOf(P(1000.0, 1000.0), P(-500.0, 1000.0), P(-500.0, 2000.0))
        assertEquals(pts, WallExit.snap(p, 1, pts))
    }
}

class WallExitLeanTest {
    @Test fun leaningWallStillLaidAgainst() {
        // a wall leaning slightly: x 1000 at y 0, x 1020 at y 3000
        var p = PlanOps.addWall(Plan("t", "t"), 1000, 0, 1020, 3000, 200)
        val n = P(-3000.0, 20.0).norm()
        p = p.copy(points = p.points + ElPoint(1, PointKind.SOCKET, 1007, 1000, nx = n.x, ny = n.y))
        val pts = listOf(P(1007.0, 1000.0), P(780.0, 1000.0), P(780.0, 2000.0))
        val s = WallExit.snap(p, 1, pts)
        assertEquals(s[1].x, s[2].x, 0.5)
        kotlin.test.assertTrue(s[1].x > 800, "moved against the wall: ${s[1]}")
    }

    @Test fun tidyFixesSavedCableAndSlidesBox() {
        var p = PlanOps.addWall(Plan("t", "t"), 1000, 0, 1000, 3000, 200)
        p = p.copy(points = p.points + ElPoint(1, PointKind.SOCKET, 1000, 1000, nx = -1.0) + ElPoint(2, PointKind.SOCKET, 1000, 2000, nx = -1.0) +
            ElPoint(3, PointKind.SOCKET, 0, 2000, nx = 1.0))
        // a cable along y = 2000 from socket 3 to a box at x 780, the box on to socket 2; the new one from socket 1 down to the box
        p = p.copy(points = p.points + ElPoint(4, PointKind.JUNCTION, 780, 2000))
        p = PlanOps.addRoute(p, 3, 4, emptyList(), RouteLevel.CEILING)
        p = PlanOps.addRoute(p, 4, 2, emptyList(), RouteLevel.CEILING)
        p = PlanOps.addRoute(p, 1, 4, listOf(P(780.0, 1000.0)), RouteLevel.CEILING)
        val t = WallExit.tidy(p)
        val box = t.points.first { it.id == 4 }
        assertEquals(820, box.x)
        assertEquals(820, t.routes.first { it.from == 1 }.via[0].x)
    }
}

class WallExitSquareTest {
    @Test fun slantsGetTurnsAndLeaveTheWallStraight() {
        // a socket facing +x at (0,0); next turn ahead and below: out along x first, then down
        val s = WallExit.square(listOf(P(0.0, 0.0), P(500.0, 300.0), P(600.0, 1000.0)), P(1.0, 0.0), null)
        assertEquals(listOf(P(0.0, 0.0), P(500.0, 0.0), P(500.0, 1000.0), P(600.0, 1000.0)), s)
        for ((a, b) in s.zipWithNext()) kotlin.test.assertTrue(kotlin.math.abs(a.x - b.x) < 1 || kotlin.math.abs(a.y - b.y) < 1)
    }
}
