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
        val s1 = SheetB(listOf(12, 7, 8, 12, 8, 9, 13))
        s1.row(Txt("Date", 1), Txt("Day", 1), Txt("In", 1), Txt("Out date", 1), Txt("Out", 1), Txt("Hours", 1), Txt("Hours (h:mm)", 1))
        var sumH = 0.0
        var sumF = 0.0
        for (s in shifts) {
            val endMs = s.end ?: now
            val dur = maxOf(0L, endMs - s.start)
            s1.row(
                Num(dateSerial(s.start), 2), Txt(dayName(s.start)), Num(timeFrac(s.start), 3),
                Num(dateSerial(endMs), 2),
                if (s.end == null) Txt("running") else Num(timeFrac(endMs), 3),
                Num(dur / 3600000.0, 4), Num(dur / 86400000.0, 5)
            )
            sumH += dur / 3600000.0
            sumF += dur / 86400000.0
        }
        val last1 = s1.rows
        s1.row(
            Txt("TOTAL", 8), Txt(""), Txt(""), Txt(""), Txt(""),
            Frm("SUM(F2:F$last1)", sumH, 6), Frm("SUM(G2:G$last1)", sumF, 7)
        )

        // ---- sheet 2: one line per day
        val s2 = SheetB(listOf(12, 7, 8, 9, 13, 10, 11))
        s2.row(Txt("Date", 1), Txt("Day", 1), Txt("Shifts", 1), Txt("Hours", 1), Txt("Hours (h:mm)", 1), Txt("Expected", 1), Txt("Difference", 1))
        val byDay = HashMap<Long, MutableList<Shift>>()
        for (s in shifts) byDay.getOrPut(Reports.trunc(Period.DAY, s.start, 1).timeInMillis) { ArrayList() }.add(s)
        val todayEnd = Reports.endOf(Period.DAY, Reports.trunc(Period.DAY, now, 1).timeInMillis)
        val limit = minOf(to, todayEnd)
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
                val r = s2.rows + 1
                s2.row(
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
        val last2 = s2.rows
        s2.row(
            Txt("TOTAL", 8), Txt(""), Num(tCount, 8),
            Frm("SUM(D2:D$last2)", tH, 6), Frm("SUM(E2:E$last2)", tF, 7),
            Frm("SUM(F2:F$last2)", tE, 6), Frm("SUM(G2:G$last2)", tH - tE, 6)
        )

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
                    "<sheets><sheet name=\"Shifts\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Daily\" sheetId=\"2\" r:id=\"rId2\"/></sheets></workbook>"
            )
            put(
                "xl/_rels/workbook.xml.rels",
                head + "<Relationships $ns>" +
                    "<Relationship Id=\"rId1\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
                    "<Relationship Id=\"rId2\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet2.xml\"/>" +
                    "<Relationship Id=\"rId3\" Type=\"$rel/styles\" Target=\"styles.xml\"/></Relationships>"
            )
            put("xl/styles.xml", STYLES)
            put("xl/worksheets/sheet1.xml", s1.xml(last1))
            put("xl/worksheets/sheet2.xml", s2.xml(last2))
        }
    }
}
