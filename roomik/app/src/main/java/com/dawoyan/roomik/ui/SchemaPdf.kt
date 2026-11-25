package com.dawoyan.roomik.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import com.dawoyan.roomik.R
import com.dawoyan.roomik.core.CableTags
import com.dawoyan.roomik.core.Cables
import com.dawoyan.roomik.core.Geo
import com.dawoyan.roomik.core.OpeningKind
import com.dawoyan.roomik.core.Plan
import com.dawoyan.roomik.core.PointKind
import com.dawoyan.roomik.core.Rooms
import com.dawoyan.roomik.core.SITE
import com.dawoyan.roomik.core.WallView
import com.dawoyan.roomik.core.floor
import com.dawoyan.roomik.core.levels
import java.io.OutputStream

/**
 * The electrics schema: for each floor with cables, the plan from above with every cable tagged (board-line-piece) and
 * an arrow at each wall that has electrics; then each of those walls seen straight on, with its devices at their
 * heights and the cables on it under the same tags; then the cable list.
 */
object SchemaPdf {
    private const val W = 595; private const val H = 842
    private const val M = 36f

    fun write(context: Context, root: Plan, out: OutputStream) {
        val s = context.resources
        unitCm = s.getString(R.string.cm)
        val doc = PdfDocument()
        var pageNo = 1
        val rows = ArrayList<Array<String>>() // tag, floor, size, name, from → to, length
        for (fi in root.levels.reversed()) {
            val f = root.floor(fi)
            if (f.routes.isEmpty() && f.points.none { it.kind != PointKind.RISER }) continue
            val tags = CableTags.of(root, fi)
            val floorTitle = floorTitle(context, root, fi)
            val faces = WallView.faces(f)
            val prefix = if (root.levels.size > 1) "${floorShort(fi)}." else ""
            val marks = faces.mapIndexed { i, v -> v.face to "$prefix${i + 1}" }
            // the plan from above
            val landscape = f.nodes.isNotEmpty() && (f.nodes.maxOf { it.x } - f.nodes.minOf { it.x }) > (f.nodes.maxOf { it.y } - f.nodes.minOf { it.y })
            val pw = if (landscape) H else W; val ph = if (landscape) W else H
            val pg = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo++).create())
            PlanPdf.drawPlan(context, f.copy(name = root.name + " — " + s.getString(R.string.schema_title) + floorTitle), pg.canvas, pw.toFloat(), ph.toFloat(), tags = tags, marks = marks)
            doc.finishPage(pg)
            // the walls, two to a page
            val rooms = Rooms.detect(f)
            for (chunk in faces.indices.chunked(2)) {
                val wp = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo++).create())
                val c = wp.canvas
                c.drawText(root.name + " — " + s.getString(R.string.schema_title) + floorTitle, M, M, PlanPdf.paint(Color.BLACK, 12f, bold = true))
                val boxH = (H - 2 * M - 20f) / 2
                for ((k, i) in chunk.withIndex()) {
                    val v = faces[i]
                    val top = M + 20f + k * boxH
                    val q = v.face.at(v.face.length / 2) + v.face.toViewer * (v.face.thickness / 2.0 + 250.0)
                    val side = rooms.firstOrNull { Geo.inside(q, it.polygon) }?.let { r ->
                        r.info?.name?.takeIf { it.isNotBlank() } ?: r.info?.type?.label(context.resources.configuration.locales[0].language) ?: (s.getString(R.string.wv_room) + " " + num(r.area, 1) + " " + s.getString(R.string.m2))
                    } ?: s.getString(R.string.wv_outside)
                    c.drawText(s.getString(R.string.schema_wall, marks[i].second, side, num(v.face.length / 1000, 2)), M, top + 14f, PlanPdf.paint(0xFF2F6B8A.toInt(), 11f, bold = true))
                    elevation(c, f, v, tags, RectF(M, top + 22f, W - M, top + boxH - 8f))
                }
                doc.finishPage(wp)
            }
            for (r in f.routes.sortedWith(compareBy({ tags[it.id]?.substringBefore('-') }, { tags[it.id]?.substringAfter('-')?.takeWhile { ch -> ch.isDigit() }?.toIntOrNull() ?: 0 }, { tags[it.id] }))) {
                fun nm(id: Int) = f.points.firstOrNull { it.id == id }?.let { p -> p.name.ifBlank { kindName(context, p.kind) } } ?: "?"
                rows += arrayOf(tags[r.id] ?: "", floorTitle.removePrefix(" — "), "${r.cores}×${size(r.mm2)}", r.label, nm(r.from) + " → " + nm(r.to), num(Cables.length(f, r) / 1000, 1))
            }
        }
        // the cable list
        var i = 0
        while (i < rows.size || i == 0) {
            val pg = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo++).create())
            val c = pg.canvas
            var y = M + 4f
            c.drawText(root.name + " — " + s.getString(R.string.schema_cables), M, y, PlanPdf.paint(Color.BLACK, 14f, bold = true)); y += 14f
            for (line in wrap(s.getString(R.string.schema_note), 105)) { c.drawText(line, M, y, PlanPdf.paint(Color.DKGRAY, 7.5f)); y += 10f }
            y += 8f
            val cols = floatArrayOf(M, M + 52f, M + 120f, M + 160f, M + 290f, W - M)
            while (i < rows.size && y < H - M) {
                val r = rows[i]
                PlanPdf.tag(c, r[0], cols[0] + 20f, y - 2.5f, 0xFF555B66.toInt(), 8f)
                c.drawText(r[1], cols[1], y, PlanPdf.paint(Color.DKGRAY, 8f))
                c.drawText(r[2], cols[2], y, PlanPdf.paint(Color.BLACK, 8.5f, bold = true))
                c.drawText(r[3].take(24), cols[3], y, PlanPdf.paint(Color.BLACK, 8.5f))
                c.drawText(r[4].take(38), cols[4], y, PlanPdf.paint(Color.BLACK, 8.5f))
                c.drawText(r[5] + " " + s.getString(R.string.m), cols[5], y, PlanPdf.paint(Color.BLACK, 8.5f, bold = true).apply { textAlign = Paint.Align.RIGHT })
                c.drawLine(M, y + 4f, W - M, y + 4f, PlanPdf.paint(0xFFDDDDDD.toInt(), stroke = 0.5f))
                y += 15f; i++
            }
            doc.finishPage(pg)
            if (rows.isEmpty()) break
        }
        doc.writeTo(out)
        doc.close()
    }

    /** [text] in lines of at most [n] characters, broken between words. */
    private fun wrap(text: String, n: Int): List<String> = text.split(' ').fold(mutableListOf("")) { acc, w ->
        if (acc.last().isEmpty()) acc[acc.size - 1] = w else if (acc.last().length + 1 + w.length <= n) acc[acc.size - 1] += " $w" else acc += w
        acc
    }

    private fun floorShort(fi: Int): String = when { fi == SITE -> "G"; fi >= 0 -> (fi + 1).toString(); else -> "B${-fi}" }

    private fun floorTitle(context: Context, root: Plan, fi: Int): String {
        if (root.levels.size <= 1) return ""
        val s = context.resources
        return " — " + when { fi == SITE -> s.getString(R.string.wv_outside); fi == 0 -> s.getString(R.string.floor_ground); fi > 0 -> s.getString(R.string.floor_plus, fi)
            fi == -1 -> s.getString(R.string.floor_basement, 1); else -> s.getString(R.string.floor_basement_n, -fi) }
    }

    private fun kindName(context: Context, k: PointKind): String = context.getString(when (k) {
        PointKind.SOCKET -> R.string.socket; PointKind.SWITCH -> R.string.switch_; PointKind.LAMP -> R.string.lamp
        PointKind.APPLIANCE -> R.string.appliance; PointKind.BOARD -> R.string.board; else -> R.string.junction
    })

    /** Wall [v] seen straight on, fitted into [box]: heights on the left, length under it. */
    private var unitCm = "cm"

    private fun elevation(c: Canvas, plan: Plan, v: WallView.View, tags: Map<Int, String>, box: RectF) {
        val f = v.face
        val k = minOf((box.width() - 30f) / f.length.toFloat(), (box.height() - 20f) / f.height.toFloat())
        val x0 = box.left + 24f + (box.width() - 30f - f.length.toFloat() * k) / 2
        val y0 = box.bottom - 14f
        fun x(u: Double) = x0 + (u * k).toFloat()
        fun y(z: Double) = y0 - (z * k).toFloat()
        val ink = 0xFF3A3F4B.toInt()
        c.drawRect(x(0.0), y(f.height.toDouble()), x(f.length), y(0.0), PlanPdf.paint(0xFFEEEAE2.toInt()))
        c.drawRect(x(0.0), y(f.height.toDouble()), x(f.length), y(0.0), PlanPdf.paint(ink, stroke = 0.8f))
        c.drawLine(x(0.0) - 8f, y(0.0), x(f.length) + 8f, y(0.0), PlanPdf.paint(ink, stroke = 1.6f))
        val small = PlanPdf.paint(Color.DKGRAY, 6f)
        for (z in 0..f.height step 500) {
            c.drawLine(x(0.0), y(z.toDouble()), x(f.length), y(z.toDouble()), PlanPdf.paint(0x22000000, stroke = 0.3f))
            c.drawText(cm(z.toDouble()), x(0.0) - 3f, y(z.toDouble()) + 2f, PlanPdf.paint(Color.DKGRAY, 6f).apply { textAlign = Paint.Align.RIGHT })
        }
        c.drawText(cm(f.length) + " " + unitCm, (x(0.0) + x(f.length)) / 2, y(0.0) + 10f, PlanPdf.paint(Color.DKGRAY, 7f).apply { textAlign = Paint.Align.CENTER })
        for (h in v.holes) {
            val r = RectF(x(h.u0), y(h.z1), x(h.u1), y(h.z0))
            c.drawRect(r, PlanPdf.paint(if (h.opening.kind == OpeningKind.WINDOW) 0xFFCFE6F5.toInt() else Color.WHITE))
            c.drawRect(r, PlanPdf.paint(0xFF8A6440.toInt(), stroke = 0.8f))
        }
        // stairs, landings, pillars and things at the wall
        for (sh in v.shapes) {
            val pth = android.graphics.Path().apply { sh.outline.forEachIndexed { i, (u, z) -> if (i == 0) moveTo(x(u), y(z)) else lineTo(x(u), y(z)) }; close() }
            val (fill, edge) = when (sh.part) {
                WallView.Part.STAIRS, WallView.Part.LANDING -> 0xFFE6D6BE.toInt() to 0xFF705030.toInt()
                WallView.Part.PILLAR -> 0xFFBFC3C9.toInt() to 0xFF5A5F69.toInt()
                WallView.Part.THING -> 0x33808890 to 0xFF6B6F78.toInt()
            }
            c.drawPath(pth, PlanPdf.paint(fill)); c.drawPath(pth, PlanPdf.paint(edge, stroke = 0.6f))
        }
        val pipes = plan.pipes.associateBy { it.id }
        val routes = plan.routes.associateBy { it.id }
        fun run(r: WallView.Run, col: Int, w: Float, lane: Int = 0) {
            // cables on top of one another drawn side by side
            val st = WallView.laneStep(lane) * 1.8f
            val dx = if (Math.abs(r.z1 - r.z0) < 1) 0f else st; val dy = if (Math.abs(r.z1 - r.z0) < 1) st else 0f
            fun x(u: Double) = x0 + (u * k).toFloat() + dx
            fun y(z: Double) = y0 - (z * k).toFloat() + dy
            val alpha = if (r.behind) 0x55000000 else 0xFF000000.toInt()
            val cc = (col and 0x00FFFFFF) or alpha
            if (r.stub) {
                c.drawCircle(x(r.u0), y(r.z0), 2.6f, PlanPdf.paint(cc, stroke = 0.9f))
                c.drawCircle(x(r.u0), y(r.z0), 1f, PlanPdf.paint(cc))
            } else c.drawLine(x(r.u0), y(r.z0), x(r.u1), y(r.z1), PlanPdf.paint(cc, stroke = w).apply { if (r.behind) pathEffect = DashPathEffect(floatArrayOf(3f, 2f), 0f) })
        }
        for (r in v.pipes) pipes[r.id]?.let { run(r, 0xFF000000.toInt() or it.system.color, 1.6f) }
        val lanes = WallView.lanes(v.cables)
        v.cables.forEachIndexed { i, r -> routes[r.id]?.let { run(r, PlanPdf.cableInk(it), 1.2f, lanes[i]) } }
        // devices with their heights
        for (d in v.devices) {
            val cx = x(d.u); val cy = y(d.z)
            if (d.behind) {
                c.drawCircle(cx, cy, 3.5f, PlanPdf.paint(0x55888888, stroke = 0.6f).apply { pathEffect = DashPathEffect(floatArrayOf(1.5f, 1f), 0f) })
                continue
            }
            if (d.point.kind == PointKind.BOARD || d.point.kind == PointKind.LOW_CURRENT_BOARD) {
                val w = 300 * k / 2; val h = 400 * k / 2
                c.drawRect(cx - w, cy - h, cx + w, cy + h, PlanPdf.paint(0xFF8D97A5.toInt()))
                c.drawRect(cx - w, cy - h, cx + w, cy + h, PlanPdf.paint(ink, stroke = 0.7f))
            } else PlanPdf.symbol(c, d.point.kind, cx, cy, 4f)
            if (!d.free) c.drawText("↕" + Math.round(d.z / 10) + " ↔" + Math.round(d.u / 10), cx + 5.5f, cy - 4.5f, small)
        }
        for ((id, rs) in v.cables.filter { !it.behind && !it.stub }.groupBy { it.id }) {
            val b = rs.maxBy { it.len }
            val r = routes[id] ?: continue
            PlanPdf.tag(c, tags[id] ?: "?", x((b.u0 + b.u1) / 2), y((b.z0 + b.z1) / 2), PlanPdf.cableInk(r), 6f)
        }
    }
}
