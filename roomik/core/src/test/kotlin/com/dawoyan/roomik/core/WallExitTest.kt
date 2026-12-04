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
