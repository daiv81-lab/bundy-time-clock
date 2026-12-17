package app.bundy

import android.content.Context
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun esc(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun num(v: Double): String =
    String.format(Locale.US, "%.8f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }

private abstract class Cell {
    abstract fun xml(ref: String): String
}

private class Txt(val v: String, val s: Int = 0) : Cell() {
    override fun xml(ref: String): String =
        "<c r=\"$ref\" s=\"$s\" t=\"inlineStr\"><is><t>" + esc(v) + "</t></is></c>"
}

private class Num(val v: Double, val s: Int) : Cell() {
    override fun xml(ref: String): String = "<c r=\"$ref\" s=\"$s\"><v>" + num(v) + "</v></c>"
}

private class Frm(val f: String, val v: Double, val s: Int) : Cell() {
    override fun xml(ref: String): String =
        "<c r=\"$ref\" s=\"$s\"><f>" + esc(f) + "</f><v>" + num(v) + "</v></c>"
}

private class SheetB(private val widths: List<Int>) {
    private val sb = StringBuilder()
    var rows = 0
        private set

    fun row(vararg cells: Cell) {
        rows++
        sb.append("<row r=\"").append(rows).append("\">")
        for ((i, c) in cells.withIndex()) sb.append(c.xml(('A' + i).toString() + rows))
        sb.append("</row>")
    }

    fun xml(filterLastRow: Int): String {
        val cols = StringBuilder()
        for ((i, w) in widths.withIndex()) {
            cols.append("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$w\" customWidth=\"1\"/>")
        }
        val lastCol = 'A' + (widths.size - 1)
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>" +
            "<cols>$cols</cols><sheetData>$sb</sheetData>" +
            "<autoFilter ref=\"A1:$lastCol$filterLastRow\"/></worksheet>"
    }
}

/** Writes a real .xlsx (zip of XML) with no libraries. */
object Exporter {

    private fun dateSerial(ms: Long): Double {
        val off = TimeZone.getDefault().getOffset(ms)
        return Math.floor((ms + off) / 86400000.0) + 25569.0
    }

    private fun timeFrac(ms: Long): Double {
        val off = TimeZone.getDefault().getOffset(ms)
        return Math.floorMod(ms + off, 86400000L) / 86400000.0
    }

    private fun dayName(ms: Long): String = SimpleDateFormat("EEE", Locale.getDefault()).format(Date(ms))

    private fun todayEnd(now: Long): Long =
        Reports.endOf(Period.DAY, Reports.trunc(Period.DAY, now, 1).timeInMillis)

    /** Fills a per-day sheet (header, rows, TOTAL) and returns the last data row for the filter. */
    private fun dailySheet(sh: SheetB, prefs: Prefs, shifts: List<Shift>, from: Long, limit: Long, includeEmpty: Boolean, now: Long): Int {
        sh.row(Txt("Date", 1), Txt("Day", 1), Txt("Shifts", 1), Txt("Hours", 1), Txt("Hours (h:mm)", 1), Txt("Expected", 1), Txt("Difference", 1))
        val byDay = HashMap<Long, MutableList<Shift>>()
        for (s in shifts) byDay.getOrPut(Reports.trunc(Period.DAY, s.start, 1).timeInMillis) { ArrayList() }.add(s)
        var tCount = 0.0
        var tH = 0.0
        var tF = 0.0
        var tE = 0.0
        val cal = Calendar.getInstance()
        cal.timeInMillis = from
        while (cal.timeInMillis < limit) {
            val d = cal.timeInMillis
            val list = byDay[d] ?: emptyList<Shift>()
            if (list.isNotEmpty() || includeEmpty) {
                var dur = 0L
                for (s in list) dur += Totals.dur(s, now)
                val h = dur / 3600000.0
                val exp = if (prefs.isWorkDay(cal.get(Calendar.DAY_OF_WEEK))) prefs.shiftMs / 3600000.0 else 0.0
                val r = sh.rows + 1
                sh.row(
                    Num(dateSerial(d), 2), Txt(dayName(d)), Num(list.size.toDouble(), 0),
                    Num(h, 4), Num(dur / 86400000.0, 5), Num(exp, 4), Frm("D$r-F$r", h - exp, 4)
                )
                tCount += list.size
                tH += h
                tF += dur / 86400000.0
                tE += exp
            }
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        val last = sh.rows
        sh.row(
            Txt("TOTAL", 8), Txt(""), Num(tCount, 8),
            Frm("SUM(D2:D$last)", tH, 6), Frm("SUM(E2:E$last)", tF, 7),
            Frm("SUM(F2:F$last)", tE, 6), Frm("SUM(G2:G$last)", tH - tE, 6)
        )
        return last
    }

    private const val STYLES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
        "<numFmts count=\"4\">" +
        "<numFmt numFmtId=\"164\" formatCode=\"yyyy\\-mm\\-dd\"/>" +
        "<numFmt numFmtId=\"165\" formatCode=\"hh:mm\"/>" +
        "<numFmt numFmtId=\"166\" formatCode=\"[h]:mm\"/>" +
        "<numFmt numFmtId=\"167\" formatCode=\"0.00\"/>" +
        "</numFmts>" +
        "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
        "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" +
        "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFFC400\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>" +
        "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
        "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
        "<cellXfs count=\"9\">" +
        "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
        "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/>" +
        "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>" +
        "<xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>" +
        "<xf numFmtId=\"167\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>" +
        "<xf numFmtId=\"166\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>" +
        "<xf numFmtId=\"167\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\"/>" +
        "<xf numFmtId=\"166\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\"/>" +
        "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>" +
        "</cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
        "</styleSheet>"

    /**
     * @param from inclusive day start, @param to exclusive.
     * @param includeEmpty list days with no shifts too (keeps the Expected column complete).
     */
    fun write(ctx: Context, out: OutputStream, from: Long, to: Long, includeEmpty: Boolean) {
        val db = Db.get(ctx)
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        val shifts = db.startedBetween(from, to)

        // ---- sheet 1: every shift
        val s1 = SheetB(listOf(12, 7, 8, 12, 8, 9, 13, 20))
        s1.row(Txt("Date", 1), Txt("Day", 1), Txt("In", 1), Txt("Out date", 1), Txt("Out", 1), Txt("Hours", 1), Txt("Hours (h:mm)", 1), Txt("Order", 1))
        var sumH = 0.0
        var sumF = 0.0
        for (s in shifts) {
            val endMs = s.end ?: now
            val dur = maxOf(0L, endMs - s.start)
            s1.row(
                Num(dateSerial(s.start), 2), Txt(dayName(s.start)), Num(timeFrac(s.start), 3),
                Num(dateSerial(endMs), 2),
                if (s.end == null) Txt("running") else Num(timeFrac(endMs), 3),
                Num(dur / 3600000.0, 4), Num(dur / 86400000.0, 5), Txt(s.note)
            )
            sumH += dur / 3600000.0
            sumF += dur / 86400000.0
        }
        val last1 = s1.rows
        s1.row(
            Txt("TOTAL", 8), Txt(""), Txt(""), Txt(""), Txt(""),
            Frm("SUM(F2:F$last1)", sumH, 6), Frm("SUM(G2:G$last1)", sumF, 7), Txt("")
        )

        // ---- sheet 2: one line per day (selected range)
        val s2 = SheetB(listOf(12, 7, 8, 9, 13, 10, 11))
        val last2 = dailySheet(s2, prefs, shifts, from, minOf(to, todayEnd(now)), includeEmpty, now)

        // ---- sheets 3 and 4: month to date / year to date, always relative to today
        val cal0 = Calendar.getInstance()
        cal0.timeInMillis = Reports.trunc(Period.DAY, now, 1).timeInMillis
        cal0.set(Calendar.DAY_OF_MONTH, 1)
        val monthStart = cal0.timeInMillis
        cal0.set(Calendar.MONTH, Calendar.JANUARY)
        val yearStart = cal0.timeInMillis
        val s3 = SheetB(listOf(12, 7, 8, 9, 13, 10, 11))
        val last3 = dailySheet(s3, prefs, db.startedBetween(monthStart, todayEnd(now)), monthStart, todayEnd(now), true, now)
        val s4 = SheetB(listOf(12, 7, 8, 9, 13, 10, 11))
        val last4 = dailySheet(s4, prefs, db.startedBetween(yearStart, todayEnd(now)), yearStart, todayEnd(now), true, now)

        // ---- sheet 5: hours per order (selected range)
        val s5 = SheetB(listOf(22, 8, 9, 13, 12, 12))
        s5.row(Txt("Order", 1), Txt("Shifts", 1), Txt("Hours", 1), Txt("Hours (h:mm)", 1), Txt("First", 1), Txt("Last", 1))
        val groups = LinkedHashMap<String, MutableList<Shift>>()
        for (sh in shifts.filter { it.note.isNotBlank() }.sortedBy { it.note.lowercase() }) groups.getOrPut(sh.note) { ArrayList() }.add(sh)
        val plain = shifts.filter { it.note.isBlank() }
        var oH = 0.0
        var oF = 0.0
        var oN = 0.0
        fun orderRow(name: String, list: List<Shift>) {
            var dur = 0L
            for (x in list) dur += Totals.dur(x, now)
            s5.row(
                Txt(name), Num(list.size.toDouble(), 0), Num(dur / 3600000.0, 4), Num(dur / 86400000.0, 5),
                if (list.isEmpty()) Txt("") else Num(dateSerial(list.minOf { it.start }), 2),
                if (list.isEmpty()) Txt("") else Num(dateSerial(list.maxOf { it.start }), 2)
            )
            oH += dur / 3600000.0
            oF += dur / 86400000.0
            oN += list.size
        }
        for ((k, v) in groups) orderRow(k, v)
        orderRow("(no order)", plain)
        val last5 = s5.rows
        s5.row(Txt("TOTAL", 8), Num(oN, 8), Frm("SUM(C2:C$last5)", oH, 6), Frm("SUM(D2:D$last5)", oF, 7), Txt(""), Txt(""))

        val ns = "xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\""
        val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"

        ZipOutputStream(out).use { z ->
            fun put(name: String, text: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            put(
                "[Content_Types].xml",
                head + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                    "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                    "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                    "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
                    "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
                    "<Override PartName=\"/xl/worksheets/sheet2.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
                    "<Override PartName=\"/xl/worksheets/sheet3.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
                    "<Override PartName=\"/xl/worksheets/sheet4.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
                    "<Override PartName=\"/xl/worksheets/sheet5.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
                    "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
                    "</Types>"
            )
            put(
                "_rels/.rels",
                head + "<Relationships $ns><Relationship Id=\"rId1\" Type=\"$rel/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>"
            )
            put(
                "xl/workbook.xml",
                head + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$rel\">" +
                    "<sheets><sheet name=\"Shifts\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Daily\" sheetId=\"2\" r:id=\"rId2\"/>" +
                    "<sheet name=\"Month to date\" sheetId=\"3\" r:id=\"rId4\"/><sheet name=\"Year to date\" sheetId=\"4\" r:id=\"rId5\"/><sheet name=\"Orders\" sheetId=\"5\" r:id=\"rId6\"/></sheets></workbook>"
            )
            put(
                "xl/_rels/workbook.xml.rels",
                head + "<Relationships $ns>" +
                    "<Relationship Id=\"rId1\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
                    "<Relationship Id=\"rId2\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet2.xml\"/>" +
                    "<Relationship Id=\"rId4\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet3.xml\"/>" +
                    "<Relationship Id=\"rId5\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet4.xml\"/>" +
                    "<Relationship Id=\"rId6\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet5.xml\"/>" +
                    "<Relationship Id=\"rId3\" Type=\"$rel/styles\" Target=\"styles.xml\"/></Relationships>"
            )
            put("xl/styles.xml", STYLES)
            put("xl/worksheets/sheet1.xml", s1.xml(last1))
            put("xl/worksheets/sheet2.xml", s2.xml(last2))
            put("xl/worksheets/sheet3.xml", s3.xml(last3))
            put("xl/worksheets/sheet4.xml", s4.xml(last4))
            put("xl/worksheets/sheet5.xml", s5.xml(last5))
        }
    }
}
