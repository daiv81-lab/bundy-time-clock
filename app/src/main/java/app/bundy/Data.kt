package app.bundy

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Calendar

/** One work shift. end == null means the shift is still running. */
data class Shift(val id: Long, val start: Long, val end: Long?, val note: String = "")

class Db private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext, "bundy.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE shifts (id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER, note TEXT)")
        db.execSQL("CREATE INDEX idx_start ON shifts(start_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE shifts ADD COLUMN note TEXT")
    }

    private fun list(sql: String, args: Array<String>): List<Shift> =
        readableDatabase.rawQuery(sql, args).use { c ->
            val out = ArrayList<Shift>()
            while (c.moveToNext()) {
                out.add(Shift(c.getLong(0), c.getLong(1), if (c.isNull(2)) null else c.getLong(2), c.getString(3) ?: ""))
            }
            out
        }

    fun open(): Shift? =
        list("SELECT id,start_ms,end_ms,note FROM shifts WHERE end_ms IS NULL ORDER BY start_ms DESC LIMIT 1", emptyArray()).firstOrNull()

    fun recent(limit: Int): List<Shift> =
        list("SELECT id,start_ms,end_ms,note FROM shifts ORDER BY start_ms DESC LIMIT $limit", emptyArray())

    /** Shifts that STARTED in [from, to). Hours are credited to the day a shift starts. */
    fun startedBetween(from: Long, to: Long): List<Shift> =
        list(
            "SELECT id,start_ms,end_ms,note FROM shifts WHERE start_ms >= ? AND start_ms < ? ORDER BY start_ms",
            arrayOf(from.toString(), to.toString())
        )

    /** Shifts that overlap [from, to] (running shifts count as open-ended). */
    fun overlapping(from: Long, to: Long, excludeId: Long): List<Shift> =
        list(
            "SELECT id,start_ms,end_ms,note FROM shifts WHERE start_ms < ? AND (end_ms IS NULL OR end_ms > ?) AND id != ? ORDER BY start_ms",
            arrayOf(to.toString(), from.toString(), excludeId.toString())
        )

    fun firstStart(): Long? =
        readableDatabase.rawQuery("SELECT MIN(start_ms) FROM shifts", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }

    fun hasStartedSince(t: Long): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM shifts WHERE start_ms >= ? LIMIT 1", arrayOf(t.toString())).use { it.moveToFirst() }

    fun clockIn(at: Long): Long = insert(at, null)

    fun clockOut(id: Long, at: Long) {
        val v = ContentValues().apply { put("end_ms", at) }
        writableDatabase.update("shifts", v, "id = ?", arrayOf(id.toString()))
    }

    /** Most recently used distinct order tags, newest first. */
    fun recentNotes(limit: Int): List<String> =
        readableDatabase.rawQuery(
            "SELECT note FROM shifts WHERE note IS NOT NULL AND note != '' GROUP BY note ORDER BY MAX(start_ms) DESC LIMIT $limit", null
        ).use { c ->
            val out = ArrayList<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }

    fun insert(start: Long, end: Long?, note: String = ""): Long {
        val v = ContentValues().apply {
            put("note", note)
            put("start_ms", start)
            if (end == null) putNull("end_ms") else put("end_ms", end)
        }
        return writableDatabase.insert("shifts", null, v)
    }

    fun update(id: Long, start: Long, end: Long?, note: String? = null) {
        val v = ContentValues().apply {
            if (note != null) put("note", note)
            put("start_ms", start)
            if (end == null) putNull("end_ms") else put("end_ms", end)
        }
        writableDatabase.update("shifts", v, "id = ?", arrayOf(id.toString()))
    }

    fun delete(id: Long) {
        writableDatabase.delete("shifts", "id = ?", arrayOf(id.toString()))
    }

    companion object {
        @Volatile
        private var inst: Db? = null
        fun get(ctx: Context): Db =
            inst ?: synchronized(this) { inst ?: Db(ctx).also { inst = it } }
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("bundy", Context.MODE_PRIVATE)

    /** Standard shift start, minutes after midnight. */
    var startMin: Int
        get() = sp.getInt("startMin", 8 * 60)
        set(v) = sp.edit().putInt("startMin", v).apply()

    var endMin: Int
        get() = sp.getInt("endMin", 17 * 60)
        set(v) = sp.edit().putInt("endMin", v).apply()

    /** Bit (Calendar.DAY_OF_WEEK - 1) set = work day. Default Sun-Thu. */
    var days: Int
        get() = sp.getInt("days", 31)
        set(v) = sp.edit().putInt("days", v).apply()

    /** Minutes after the expected time before a reminder fires. */
    var grace: Int
        get() = sp.getInt("grace", 10)
        set(v) = sp.edit().putInt("grace", v).apply()

    var remind: Boolean
        get() = sp.getBoolean("remind", true)
        set(v) = sp.edit().putBoolean("remind", v).apply()

    var weekStart: Int
        get() = sp.getInt("weekStart", Calendar.SUNDAY)
        set(v) = sp.edit().putInt("weekStart", v).apply()

    var decimal: Boolean
        get() = sp.getBoolean("decimal", false)
        set(v) = sp.edit().putBoolean("decimal", v).apply()

    // ---- emailed reports
    var mailOn: Boolean
        get() = sp.getBoolean("mailOn", false)
        set(v) = sp.edit().putBoolean("mailOn", v).apply()
    var mailWeekly: Boolean
        get() = sp.getBoolean("mailWeekly", true)
        set(v) = sp.edit().putBoolean("mailWeekly", v).apply()
    var mailMonthly: Boolean
        get() = sp.getBoolean("mailMonthly", true)
        set(v) = sp.edit().putBoolean("mailMonthly", v).apply()
    var mailUser: String
        get() = sp.getString("mailUser", "") ?: ""
        set(v) = sp.edit().putString("mailUser", v).apply()
    var mailTo: String
        get() = sp.getString("mailTo", "") ?: ""
        set(v) = sp.edit().putString("mailTo", v).apply()
    var mailHost: String
        get() = sp.getString("mailHost", "smtp.gmail.com") ?: "smtp.gmail.com"
        set(v) = sp.edit().putString("mailHost", v).apply()
    var mailPort: Int
        get() = sp.getInt("mailPort", 465)
        set(v) = sp.edit().putInt("mailPort", v).apply()
    var mailPassEnc: String
        get() = sp.getString("mailPassEnc", "") ?: ""
        set(v) = sp.edit().putString("mailPassEnc", v).apply()
    var mailEnabledAt: Long
        get() = sp.getLong("mailEnabledAt", 0L)
        set(v) = sp.edit().putLong("mailEnabledAt", v).apply()
    var sentWeek: Long
        get() = sp.getLong("sentWeek", 0L)
        set(v) = sp.edit().putLong("sentWeek", v).apply()
    var sentMonth: Long
        get() = sp.getLong("sentMonth", 0L)
        set(v) = sp.edit().putLong("sentMonth", v).apply()
    var mailStatus: String
        get() = sp.getString("mailStatus", "") ?: ""
        set(v) = sp.edit().putString("mailStatus", v).apply()

    fun mailPass(): String = Secret.dec(mailPassEnc)
    fun mailReady(): Boolean = mailUser.isNotBlank() && mailPassEnc.isNotBlank()
    fun toAddr(): String = if (mailTo.isBlank()) mailUser else mailTo
    fun sentFor(p: Period): Long = if (p == Period.WEEK) sentWeek else sentMonth

    val shiftMs: Long
        get() {
            var d = endMin - startMin
            if (d <= 0) d += 1440
            return d * 60000L
        }

    fun isWorkDay(calendarDow: Int): Boolean = (days and (1 shl (calendarDow - 1))) != 0
}
