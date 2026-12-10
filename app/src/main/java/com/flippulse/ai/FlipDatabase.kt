package com.flippulse.ai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class FlipDatabase(private val context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private var telemetryInsertCounter = 0

    init {
        try {
            setWriteAheadLoggingEnabled(true)
        } catch (_: Exception) {
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS real_trades (
                id TEXT PRIMARY KEY,
                symbol TEXT NOT NULL,
                direction TEXT NOT NULL,
                entry_price REAL NOT NULL,
                stop_loss REAL NOT NULL,
                initial_sl REAL NOT NULL,
                tp1 REAL NOT NULL,
                tp2 REAL NOT NULL,
                margin_usdt REAL NOT NULL,
                notional_usdt REAL NOT NULL,
                leverage INTEGER NOT NULL,
                ai_score INTEGER NOT NULL,
                grade TEXT NOT NULL,
                status TEXT NOT NULL,
                be_moved INTEGER NOT NULL DEFAULT 0,
                current_price REAL NOT NULL DEFAULT 0,
                exit_price REAL NOT NULL DEFAULT 0,
                close_reason TEXT NOT NULL DEFAULT '',
                pnl_usdt REAL NOT NULL DEFAULT 0,
                pnl_pct REAL NOT NULL DEFAULT 0,
                r_multiple REAL NOT NULL DEFAULT 0,
                advice_code TEXT NOT NULL DEFAULT 'HOLD',
                advice_text TEXT NOT NULL DEFAULT '',
                features_json TEXT NOT NULL DEFAULT '[]',
                opened_at INTEGER NOT NULL,
                closed_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS watching_limits (
                id TEXT PRIMARY KEY,
                symbol TEXT NOT NULL,
                direction TEXT NOT NULL,
                limit_price REAL NOT NULL,
                stop_loss REAL NOT NULL,
                tp1 REAL NOT NULL,
                tp2 REAL NOT NULL,
                init_wall_usd REAL NOT NULL DEFAULT 0,
                cur_wall_usd REAL NOT NULL DEFAULT 0,
                margin_usdt REAL NOT NULL DEFAULT 0,
                notional_usdt REAL NOT NULL DEFAULT 0,
                leverage INTEGER NOT NULL DEFAULT 5,
                ai_score INTEGER NOT NULL DEFAULT 0,
                verdict TEXT NOT NULL DEFAULT 'WAIT',
                verdict_reason TEXT NOT NULL DEFAULT '',
                dist_pct REAL NOT NULL DEFAULT 0,
                init_price REAL NOT NULL DEFAULT 0,
                min_dist_pct REAL NOT NULL DEFAULT 999,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'ACTIVE',
                last_notified_verdict TEXT NOT NULL DEFAULT '',
                features_json TEXT NOT NULL DEFAULT '[]'
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sim_trades (
                id TEXT PRIMARY KEY,
                symbol TEXT NOT NULL,
                direction TEXT NOT NULL,
                entry_price REAL NOT NULL,
                stop_loss REAL NOT NULL,
                initial_sl REAL NOT NULL,
                tp1 REAL NOT NULL,
                tp2 REAL NOT NULL,
                leverage INTEGER NOT NULL,
                ai_score INTEGER NOT NULL,
                filled INTEGER NOT NULL DEFAULT 0,
                be_moved INTEGER NOT NULL DEFAULT 0,
                current_price REAL NOT NULL DEFAULT 0,
                exit_price REAL NOT NULL DEFAULT 0,
                close_reason TEXT NOT NULL DEFAULT '',
                pnl_pct REAL NOT NULL DEFAULT 0,
                r_multiple REAL NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'OPEN',
                opened_at INTEGER NOT NULL,
                closed_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS market_telemetry (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                symbol TEXT NOT NULL,
                ts_ms INTEGER NOT NULL,
                last_price REAL NOT NULL,
                open_interest REAL NOT NULL,
                bid_wall_usd REAL NOT NULL,
                ask_wall_usd REAL NOT NULL,
                spread_pct REAL NOT NULL,
                close_ratio REAL NOT NULL,
                atr_pct REAL NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tel_sym_ts ON market_telemetry(symbol, ts_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
        if (oldVersion < 2) {
            try { db.execSQL("ALTER TABLE watching_limits ADD COLUMN init_price REAL NOT NULL DEFAULT 0") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE watching_limits ADD COLUMN min_dist_pct REAL NOT NULL DEFAULT 999") } catch (_: Exception) {}
        }
    }

    // ==================== REAL TRADES ====================

    @Synchronized
    fun upsertRealTrade(t: JSONObject) {
        val cv = ContentValues().apply {
            put("id", t.optString("id"))
            put("symbol", t.optString("symbol"))
            put("direction", t.optString("direction"))
            put("entry_price", t.optDouble("entryPrice", 0.0))
            put("stop_loss", t.optDouble("stopLoss", 0.0))
            put("initial_sl", t.optDouble("initialSl", t.optDouble("stopLoss", 0.0)))
            put("tp1", t.optDouble("tp1", 0.0))
            put("tp2", t.optDouble("tp2", 0.0))
            put("margin_usdt", t.optDouble("marginUsdt", 0.0))
            put("notional_usdt", t.optDouble("notionalUsdt", 0.0))
            put("leverage", t.optInt("leverage", 5))
            put("ai_score", t.optInt("aiScore", 0))
            put("grade", t.optString("grade", "A"))
            put("status", t.optString("status", "OPEN"))
            put("be_moved", if (t.optBoolean("beMoved", false)) 1 else 0)
            put("current_price", t.optDouble("currentPrice", 0.0))
            put("exit_price", t.optDouble("exitPrice", 0.0))
            put("close_reason", t.optString("closeReason", ""))
            put("pnl_usdt", t.optDouble("pnlUsdt", 0.0))
            put("pnl_pct", t.optDouble("pnlPct", 0.0))
            put("r_multiple", t.optDouble("rMultiple", 0.0))
            put("advice_code", t.optString("adviceCode", "HOLD"))
            put("advice_text", t.optString("adviceText", ""))
            put("features_json", t.optJSONArray("features")?.toString() ?: "[]")
            put("opened_at", t.optLong("openedAt", System.currentTimeMillis()))
            put("closed_at", t.optLong("closedAt", 0L))
        }
        writableDatabase.insertWithOnConflict("real_trades", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun loadRealTrades(status: String, limit: Int = 100): MutableList<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val orderCol = if (status == "OPEN") "opened_at DESC" else "closed_at DESC"
        readableDatabase.rawQuery(
            "SELECT * FROM real_trades WHERE status = ? ORDER BY $orderCol LIMIT ?",
            arrayOf(status, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val obj = JSONObject().apply {
                    put("id", c.getString(c.getColumnIndexOrThrow("id")))
                    put("symbol", c.getString(c.getColumnIndexOrThrow("symbol")))
                    put("direction", c.getString(c.getColumnIndexOrThrow("direction")))
                    put("entryPrice", c.getDouble(c.getColumnIndexOrThrow("entry_price")))
                    put("stopLoss", c.getDouble(c.getColumnIndexOrThrow("stop_loss")))
                    put("initialSl", c.getDouble(c.getColumnIndexOrThrow("initial_sl")))
                    put("tp1", c.getDouble(c.getColumnIndexOrThrow("tp1")))
                    put("tp2", c.getDouble(c.getColumnIndexOrThrow("tp2")))
                    put("marginUsdt", c.getDouble(c.getColumnIndexOrThrow("margin_usdt")))
                    put("notionalUsdt", c.getDouble(c.getColumnIndexOrThrow("notional_usdt")))
                    put("leverage", c.getInt(c.getColumnIndexOrThrow("leverage")))
                    put("aiScore", c.getInt(c.getColumnIndexOrThrow("ai_score")))
                    put("grade", c.getString(c.getColumnIndexOrThrow("grade")))
                    put("status", c.getString(c.getColumnIndexOrThrow("status")))
                    put("beMoved", c.getInt(c.getColumnIndexOrThrow("be_moved")) == 1)
                    put("currentPrice", c.getDouble(c.getColumnIndexOrThrow("current_price")))
                    put("exitPrice", c.getDouble(c.getColumnIndexOrThrow("exit_price")))
                    put("closeReason", c.getString(c.getColumnIndexOrThrow("close_reason")))
                    put("pnlUsdt", c.getDouble(c.getColumnIndexOrThrow("pnl_usdt")))
                    put("pnlPct", c.getDouble(c.getColumnIndexOrThrow("pnl_pct")))
                    put("rMultiple", c.getDouble(c.getColumnIndexOrThrow("r_multiple")))
                    put("adviceCode", c.getString(c.getColumnIndexOrThrow("advice_code")))
                    put("adviceText", c.getString(c.getColumnIndexOrThrow("advice_text")))
                    put("features", try { JSONArray(c.getString(c.getColumnIndexOrThrow("features_json"))) } catch (_: Exception) { JSONArray() })
                    put("openedAt", c.getLong(c.getColumnIndexOrThrow("opened_at")))
                    put("closedAt", c.getLong(c.getColumnIndexOrThrow("closed_at")))
                }
                out.add(obj)
            }
        }
        return out
    }

    // ==================== WATCHING LIMITS ====================

    @Synchronized
    fun upsertWatchingLimit(w: JSONObject) {
        val cv = ContentValues().apply {
            put("id", w.optString("id"))
            put("symbol", w.optString("symbol"))
            put("direction", w.optString("direction"))
            put("limit_price", w.optDouble("limitPrice", 0.0))
            put("stop_loss", w.optDouble("stopLoss", 0.0))
            put("tp1", w.optDouble("tp1", 0.0))
            put("tp2", w.optDouble("tp2", 0.0))
            put("init_wall_usd", w.optDouble("initWallUsd", 0.0))
            put("cur_wall_usd", w.optDouble("curWallUsd", 0.0))
            put("margin_usdt", w.optDouble("marginUsdt", 0.0))
            put("notional_usdt", w.optDouble("notionalUsdt", 0.0))
            put("leverage", w.optInt("leverage", 5))
            put("ai_score", w.optInt("aiScore", 0))
            put("verdict", w.optString("verdict", "WAIT"))
            put("verdict_reason", w.optString("verdictReason", ""))
            put("dist_pct", w.optDouble("distPct", 0.0))
            put("init_price", w.optDouble("initPrice", 0.0))
            put("min_dist_pct", w.optDouble("minDistPct", 999.0))
            put("created_at", w.optLong("createdAt", System.currentTimeMillis()))
            put("expires_at", w.optLong("expiresAt", System.currentTimeMillis() + 1_200_000L))
            put("status", w.optString("status", "ACTIVE"))
            put("last_notified_verdict", w.optString("lastNotifiedVerdict", ""))
            put("features_json", w.optJSONArray("features")?.toString() ?: "[]")
        }
        writableDatabase.insertWithOnConflict("watching_limits", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun loadActiveWatchingLimits(): MutableList<JSONObject> {
        val out = mutableListOf<JSONObject>()
        readableDatabase.rawQuery(
            "SELECT * FROM watching_limits WHERE status = 'ACTIVE' ORDER BY created_at DESC LIMIT 30",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val obj = JSONObject().apply {
                    put("id", c.getString(c.getColumnIndexOrThrow("id")))
                    put("symbol", c.getString(c.getColumnIndexOrThrow("symbol")))
                    put("direction", c.getString(c.getColumnIndexOrThrow("direction")))
                    put("limitPrice", c.getDouble(c.getColumnIndexOrThrow("limit_price")))
                    put("stopLoss", c.getDouble(c.getColumnIndexOrThrow("stop_loss")))
                    put("tp1", c.getDouble(c.getColumnIndexOrThrow("tp1")))
                    put("tp2", c.getDouble(c.getColumnIndexOrThrow("tp2")))
                    put("initWallUsd", c.getDouble(c.getColumnIndexOrThrow("init_wall_usd")))
                    put("curWallUsd", c.getDouble(c.getColumnIndexOrThrow("cur_wall_usd")))
                    put("marginUsdt", c.getDouble(c.getColumnIndexOrThrow("margin_usdt")))
                    put("notionalUsdt", c.getDouble(c.getColumnIndexOrThrow("notional_usdt")))
                    put("leverage", c.getInt(c.getColumnIndexOrThrow("leverage")))
                    put("aiScore", c.getInt(c.getColumnIndexOrThrow("ai_score")))
                    put("verdict", c.getString(c.getColumnIndexOrThrow("verdict")))
                    put("verdictReason", c.getString(c.getColumnIndexOrThrow("verdict_reason")))
                    put("distPct", c.getDouble(c.getColumnIndexOrThrow("dist_pct")))
                    put("initPrice", c.getDouble(c.getColumnIndexOrThrow("init_price")))
                    put("minDistPct", c.getDouble(c.getColumnIndexOrThrow("min_dist_pct")))
                    put("createdAt", c.getLong(c.getColumnIndexOrThrow("created_at")))
                    put("expiresAt", c.getLong(c.getColumnIndexOrThrow("expires_at")))
                    put("status", c.getString(c.getColumnIndexOrThrow("status")))
                    put("lastNotifiedVerdict", c.getString(c.getColumnIndexOrThrow("last_notified_verdict")))
                    put("features", try { JSONArray(c.getString(c.getColumnIndexOrThrow("features_json"))) } catch (_: Exception) { JSONArray() })
                }
                out.add(obj)
            }
        }
        return out
    }

    // ==================== ISOLATED SIMULATOR TRADES ====================

    @Synchronized
    fun upsertSimTrade(t: JSONObject) {
        val cv = ContentValues().apply {
            put("id", t.optString("id"))
            put("symbol", t.optString("symbol"))
            put("direction", t.optString("direction"))
            put("entry_price", t.optDouble("entryPrice", 0.0))
            put("stop_loss", t.optDouble("stopLoss", 0.0))
            put("initial_sl", t.optDouble("initialSl", t.optDouble("stopLoss", 0.0)))
            put("tp1", t.optDouble("tp1", 0.0))
            put("tp2", t.optDouble("tp2", 0.0))
            put("leverage", t.optInt("leverage", 5))
            put("ai_score", t.optInt("aiScore", 0))
            put("filled", if (t.optBoolean("filled", false)) 1 else 0)
            put("be_moved", if (t.optBoolean("beMoved", false)) 1 else 0)
            put("current_price", t.optDouble("currentPrice", 0.0))
            put("exit_price", t.optDouble("exitPrice", 0.0))
            put("close_reason", t.optString("closeReason", ""))
            put("pnl_pct", t.optDouble("pnlPct", 0.0))
            put("r_multiple", t.optDouble("rMultiple", 0.0))
            put("status", t.optString("status", "OPEN"))
            put("opened_at", t.optLong("openedAt", System.currentTimeMillis()))
            put("closed_at", t.optLong("closedAt", 0L))
        }
        writableDatabase.insertWithOnConflict("sim_trades", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun loadSimTrades(status: String, limit: Int = 50): MutableList<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val orderCol = if (status == "OPEN") "opened_at DESC" else "closed_at DESC"
        readableDatabase.rawQuery(
            "SELECT * FROM sim_trades WHERE status = ? ORDER BY $orderCol LIMIT ?",
            arrayOf(status, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val obj = JSONObject().apply {
                    put("id", c.getString(c.getColumnIndexOrThrow("id")))
                    put("symbol", c.getString(c.getColumnIndexOrThrow("symbol")))
                    put("direction", c.getString(c.getColumnIndexOrThrow("direction")))
                    put("entryPrice", c.getDouble(c.getColumnIndexOrThrow("entry_price")))
                    put("stopLoss", c.getDouble(c.getColumnIndexOrThrow("stop_loss")))
                    put("initialSl", c.getDouble(c.getColumnIndexOrThrow("initial_sl")))
                    put("tp1", c.getDouble(c.getColumnIndexOrThrow("tp1")))
                    put("tp2", c.getDouble(c.getColumnIndexOrThrow("tp2")))
                    put("leverage", c.getInt(c.getColumnIndexOrThrow("leverage")))
                    put("aiScore", c.getInt(c.getColumnIndexOrThrow("ai_score")))
                    put("filled", c.getInt(c.getColumnIndexOrThrow("filled")) == 1)
                    put("beMoved", c.getInt(c.getColumnIndexOrThrow("be_moved")) == 1)
                    put("currentPrice", c.getDouble(c.getColumnIndexOrThrow("current_price")))
                    put("exitPrice", c.getDouble(c.getColumnIndexOrThrow("exit_price")))
                    put("closeReason", c.getString(c.getColumnIndexOrThrow("close_reason")))
                    put("pnlPct", c.getDouble(c.getColumnIndexOrThrow("pnl_pct")))
                    put("rMultiple", c.getDouble(c.getColumnIndexOrThrow("r_multiple")))
                    put("status", c.getString(c.getColumnIndexOrThrow("status")))
                    put("openedAt", c.getLong(c.getColumnIndexOrThrow("opened_at")))
                    put("closedAt", c.getLong(c.getColumnIndexOrThrow("closed_at")))
                }
                out.add(obj)
            }
        }
        return out
    }

    @Synchronized
    fun pruneOldHistory() {
        val cutoff7d = System.currentTimeMillis() - 7L * 86_400_000L
        try {
            writableDatabase.delete("watching_limits", "status != 'ACTIVE' AND created_at < ?", arrayOf(cutoff7d.toString()))
            writableDatabase.execSQL(
                "DELETE FROM sim_trades WHERE status != 'OPEN' AND id NOT IN (SELECT id FROM sim_trades ORDER BY closed_at DESC LIMIT 200)"
            )
            writableDatabase.execSQL(
                "DELETE FROM market_telemetry WHERE id NOT IN (SELECT id FROM market_telemetry ORDER BY id DESC LIMIT 4500)"
            )
            // Truncate WAL file so flash footprint stays < 1 MB even after 850k monthly telemetry inserts!
            writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun clearSimTrades() {
        writableDatabase.delete("sim_trades", null, null)
    }

    // ==================== PERSISTENT TELEMETRY (OI + REAL L2 WALL HISTORY) ====================

    @Synchronized
    fun logTelemetry(
        symbol: String,
        tsMs: Long,
        lastPrice: Double,
        openInterest: Double,
        bidWallUsd: Double,
        askWallUsd: Double,
        spreadPct: Double,
        closeRatio: Double,
        atrPct: Double
    ) {
        val cv = ContentValues().apply {
            put("symbol", symbol)
            put("ts_ms", tsMs)
            put("last_price", if (lastPrice.isFinite()) lastPrice else 0.0)
            put("open_interest", if (openInterest.isFinite()) openInterest else 0.0)
            put("bid_wall_usd", if (bidWallUsd.isFinite()) bidWallUsd else 0.0)
            put("ask_wall_usd", if (askWallUsd.isFinite()) askWallUsd else 0.0)
            put("spread_pct", if (spreadPct.isFinite()) spreadPct else 0.0)
            put("close_ratio", if (closeRatio.isFinite()) closeRatio else 0.0)
            put("atr_pct", if (atrPct.isFinite()) atrPct else 0.0)
        }
        writableDatabase.insert("market_telemetry", null, cv)
        // Deterministic prune every 100 inserts (keeps last 4,500 real snapshots compact & fast)
        telemetryInsertCounter++
        if (telemetryInsertCounter >= 100) {
            telemetryInsertCounter = 0
            writableDatabase.execSQL(
                "DELETE FROM market_telemetry WHERE id NOT IN (SELECT id FROM market_telemetry ORDER BY id DESC LIMIT 4500)"
            )
        }
    }

    @Synchronized
    fun loadRecentOiSamples(symbol: String, limit: Int = 60): MutableList<Pair<Long, Double>> {
        val out = mutableListOf<Pair<Long, Double>>()
        readableDatabase.rawQuery(
            "SELECT ts_ms, open_interest FROM market_telemetry WHERE symbol = ? AND open_interest > 0 ORDER BY ts_ms DESC LIMIT ?",
            arrayOf(symbol, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(c.getLong(0) to c.getDouble(1))
            }
        }
        out.reverse()
        return out
    }

    @Synchronized
    fun getStatsJson(): JSONObject {
        fun count(sql: String): Int = readableDatabase.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val dbFile: File = context.getDatabasePath(DB_NAME)
        val sizeKb = if (dbFile.exists()) (dbFile.length() / 1024.0) else 0.0
        return JSONObject().apply {
            put("realOpenCount", count("SELECT COUNT(*) FROM real_trades WHERE status='OPEN'"))
            put("realClosedCount", count("SELECT COUNT(*) FROM real_trades WHERE status='CLOSED'"))
            put("watchingCount", count("SELECT COUNT(*) FROM watching_limits WHERE status='ACTIVE'"))
            put("simCount", count("SELECT COUNT(*) FROM sim_trades"))
            put("telemetryCount", count("SELECT COUNT(*) FROM market_telemetry"))
            put("dbSizeKb", sizeKb)
        }
    }

    @Synchronized
    fun getRollingRealPnlUsdt(days: Int): Double {
        val cutoff = System.currentTimeMillis() - days.toLong() * 86_400_000L
        return readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(pnl_usdt), 0.0) FROM real_trades WHERE status='CLOSED' AND closed_at >= ?",
            arrayOf(cutoff.toString())
        ).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }
    }

    @Synchronized
    fun getRollingRealR(days: Int): Double {
        val cutoff = System.currentTimeMillis() - days.toLong() * 86_400_000L
        return readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(r_multiple), 0.0) FROM real_trades WHERE status='CLOSED' AND closed_at >= ?",
            arrayOf(cutoff.toString())
        ).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }
    }

    @Synchronized
    fun getRealStatsSummary(): JSONObject {
        var n = 0
        var wins = 0
        var losses = 0
        var totalUsd = 0.0
        var totalR = 0.0
        var gpR = 0.0
        var glR = 0.0
        // Pure SQL aggregate: O(1) RAM, zero 500-row truncation across months/years!
        readableDatabase.rawQuery(
            """
            SELECT
                COUNT(*),
                COALESCE(SUM(CASE WHEN r_multiple > 0 THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN r_multiple <= 0 THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(pnl_usdt), 0.0),
                COALESCE(SUM(r_multiple), 0.0),
                COALESCE(SUM(CASE WHEN r_multiple > 0 THEN r_multiple ELSE 0.0 END), 0.0),
                COALESCE(SUM(CASE WHEN r_multiple < 0 THEN ABS(r_multiple) ELSE 0.0 END), 0.0)
            FROM real_trades WHERE status='CLOSED'
            """.trimIndent(),
            null
        ).use { c ->
            if (c.moveToFirst()) {
                n = c.getInt(0)
                wins = c.getInt(1)
                losses = c.getInt(2)
                totalUsd = c.getDouble(3)
                totalR = c.getDouble(4)
                gpR = c.getDouble(5)
                glR = c.getDouble(6)
            }
        }
        val wr = if (n > 0) (wins.toDouble() / n) * 100.0 else 0.0
        val pf = if (glR > 0.0) gpR / glR else if (gpR > 0.0) 3.0 else 0.0
        val pnl1dUsd = getRollingRealPnlUsdt(1)
        val r1d = getRollingRealR(1)
        val pnl7dUsd = getRollingRealPnlUsdt(7)
        val r7d = getRollingRealR(7)
        val pnl30dUsd = getRollingRealPnlUsdt(30)
        val r30d = getRollingRealR(30)
        return JSONObject().apply {
            put("total", n)
            put("wins", wins)
            put("losses", losses)
            put("winrate", wr)
            put("profitFactor", pf)
            put("totalUsd", totalUsd)
            put("totalR", totalR)
            put("pnl1dUsd", pnl1dUsd)
            put("r1d", r1d)
            put("pnl7dUsd", pnl7dUsd)
            put("r7d", r7d)
            put("pnl30dUsd", pnl30dUsd)
            put("r30d", r30d)
        }
    }

    companion object {
        private const val DB_NAME = "flippulse_warehouse_v2.db"
        private const val DB_VERSION = 2
    }
}
