package com.adskip.pro.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.adskip.pro.core.model.AppPolicy
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.core.model.ExecutionOutcome
import com.adskip.pro.core.model.FeedbackStatus
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.PendingReportRecord
import com.adskip.pro.core.model.SkipHistoryRecord
import com.adskip.pro.core.model.SuppressionRule
import org.json.JSONObject

/**
 * 本地 SQLite 数据库（v2）：
 * - app_policy：黑白名单策略
 * - skip_history：7 天跳过历史记录（包含成功、操作失败、未生效）
 * - suppression_rule：误识别豁免放行指纹表
 * - pending_report：断网离线待发上报队列（联网后无感自动补发）
 */
class AdSkipDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE app_policy (
                package_name TEXT PRIMARY KEY,
                mode TEXT NOT NULL,
                preset_id TEXT,
                enabled_modules TEXT NOT NULL,
                disabled_rules TEXT NOT NULL,
                custom_keywords TEXT NOT NULL,
                cooldown_ms INTEGER,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE skip_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp INTEGER NOT NULL,
                package_name TEXT NOT NULL,
                app_name TEXT NOT NULL,
                target_app_version TEXT NOT NULL,
                activity_name TEXT NOT NULL,
                module_id TEXT NOT NULL,
                rule_id TEXT NOT NULL,
                match_reason TEXT NOT NULL,
                action_type TEXT NOT NULL,
                action_coords TEXT NOT NULL,
                signature_json TEXT NOT NULL,
                context_summary TEXT NOT NULL,
                exec_outcome INTEGER NOT NULL DEFAULT 0,
                failure_detail TEXT NOT NULL DEFAULT '',
                feedback_status INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_skip_history_ts ON skip_history(timestamp DESC)")
        db.execSQL("CREATE INDEX idx_skip_history_pkg ON skip_history(package_name, timestamp DESC)")

        db.execSQL(
            """
            CREATE TABLE suppression_rule (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                package_name TEXT NOT NULL,
                module_id TEXT NOT NULL,
                rule_id TEXT NOT NULL,
                view_id TEXT NOT NULL,
                normalized_text TEXT NOT NULL,
                quantized_bounds TEXT NOT NULL,
                note TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_suppression_pkg ON suppression_rule(package_name)")

        createPendingReportTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE skip_history ADD COLUMN exec_outcome INTEGER NOT NULL DEFAULT 0")
            }
            runCatching {
                db.execSQL("ALTER TABLE skip_history ADD COLUMN failure_detail TEXT NOT NULL DEFAULT ''")
            }
            createPendingReportTable(db)
        }
    }

    private fun createPendingReportTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_report (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                kind TEXT NOT NULL,
                title TEXT NOT NULL,
                package_name TEXT NOT NULL,
                module_id TEXT NOT NULL,
                rule_id TEXT NOT NULL,
                body_markdown TEXT NOT NULL,
                labels_csv TEXT NOT NULL,
                linked_history_id INTEGER NOT NULL DEFAULT 0,
                retry_count INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    // ==================== AppPolicy CRUD ====================

    @Synchronized
    fun getAllPolicies(): List<AppPolicy> {
        val result = mutableListOf<AppPolicy>()
        readableDatabase.rawQuery(
            "SELECT package_name, mode, preset_id, enabled_modules, disabled_rules, custom_keywords, cooldown_ms, updated_at FROM app_policy ORDER BY updated_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val mode = runCatching { AppPolicyMode.valueOf(c.getString(1)) }
                    .getOrDefault(AppPolicyMode.DEFAULT_GENERIC)
                result.add(
                    AppPolicy(
                        packageName = c.getString(0),
                        mode = mode,
                        presetId = c.getString(2),
                        enabledModuleIds = splitCsv(c.getString(3)),
                        disabledRuleIds = splitCsv(c.getString(4)).toSet(),
                        customKeywords = splitCsv(c.getString(5)),
                        cooldownMs = if (c.isNull(6)) null else c.getLong(6),
                        updatedAt = c.getLong(7),
                    ),
                )
            }
        }
        return result
    }

    @Synchronized
    fun upsertPolicy(policy: AppPolicy) {
        val cv = ContentValues().apply {
            put("package_name", policy.packageName)
            put("mode", policy.mode.name)
            put("preset_id", policy.presetId)
            put("enabled_modules", policy.enabledModuleIds.joinToString(","))
            put("disabled_rules", policy.disabledRuleIds.joinToString(","))
            put("custom_keywords", policy.customKeywords.joinToString(","))
            if (policy.cooldownMs != null) put("cooldown_ms", policy.cooldownMs) else putNull("cooldown_ms")
            put("updated_at", policy.updatedAt)
        }
        writableDatabase.insertWithOnConflict("app_policy", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun deletePolicy(packageName: String) {
        writableDatabase.delete("app_policy", "package_name = ?", arrayOf(packageName))
    }

    // ==================== SkipHistory CRUD (7 天留存) ====================

    @Synchronized
    fun insertHistory(record: SkipHistoryRecord): Long {
        val cv = ContentValues().apply {
            put("timestamp", record.timestamp)
            put("package_name", record.packageName)
            put("app_name", record.appName)
            put("target_app_version", record.targetAppVersion)
            put("activity_name", record.activityName)
            put("module_id", record.moduleId)
            put("rule_id", record.ruleId)
            put("match_reason", record.matchReason)
            put("action_type", record.actionType)
            put("action_coords", record.actionCoords)
            put("signature_json", encodeSignature(record.signature))
            put("context_summary", record.contextSummary)
            put("exec_outcome", record.execOutcome.code)
            put("failure_detail", record.failureDetail)
            put("feedback_status", record.feedbackStatus.code)
        }
        return writableDatabase.insert("skip_history", null, cv)
    }

    @Synchronized
    fun queryRecentHistory(limit: Int = 500, packageFilter: String? = null): List<SkipHistoryRecord> {
        val result = mutableListOf<SkipHistoryRecord>()
        val cols = "id, timestamp, package_name, app_name, target_app_version, activity_name, " +
            "module_id, rule_id, match_reason, action_type, action_coords, signature_json, " +
            "context_summary, exec_outcome, failure_detail, feedback_status"
        val sql = if (packageFilter.isNullOrBlank()) {
            "SELECT $cols FROM skip_history ORDER BY timestamp DESC LIMIT ?"
        } else {
            "SELECT $cols FROM skip_history WHERE package_name = ? ORDER BY timestamp DESC LIMIT ?"
        }
        val args = if (packageFilter.isNullOrBlank()) arrayOf(limit.toString()) else arrayOf(packageFilter, limit.toString())
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                result.add(
                    SkipHistoryRecord(
                        id = c.getLong(0),
                        timestamp = c.getLong(1),
                        packageName = c.getString(2),
                        appName = c.getString(3),
                        targetAppVersion = c.getString(4),
                        activityName = c.getString(5),
                        moduleId = c.getString(6),
                        ruleId = c.getString(7),
                        matchReason = c.getString(8),
                        actionType = c.getString(9),
                        actionCoords = c.getString(10),
                        signature = decodeSignature(c.getString(11)),
                        contextSummary = c.getString(12),
                        execOutcome = ExecutionOutcome.fromCode(c.getInt(13)),
                        failureDetail = c.getString(14).orEmpty(),
                        feedbackStatus = FeedbackStatus.fromCode(c.getInt(15)),
                    ),
                )
            }
        }
        return result
    }

    @Synchronized
    fun updateHistoryOutcome(id: Long, outcome: ExecutionOutcome, detail: String) {
        val cv = ContentValues().apply {
            put("exec_outcome", outcome.code)
            put("failure_detail", detail)
        }
        writableDatabase.update("skip_history", cv, "id = ?", arrayOf(id.toString()))
    }

    @Synchronized
    fun updateHistoryFeedbackStatus(id: Long, status: FeedbackStatus) {
        val cv = ContentValues().apply { put("feedback_status", status.code) }
        writableDatabase.update("skip_history", cv, "id = ?", arrayOf(id.toString()))
    }

    @Synchronized
    fun clearHistory() {
        writableDatabase.delete("skip_history", null, null)
    }

    /** 清理超过 7 天的历史记录，并限制最大条目数 5000 防止异常暴涨 */
    @Synchronized
    fun pruneHistoryOlderThan(nowMs: Long): Int {
        val cutoff = nowMs - RETENTION_MS
        val deletedOld = writableDatabase.delete("skip_history", "timestamp < ?", arrayOf(cutoff.toString()))
        writableDatabase.execSQL(
            """
            DELETE FROM skip_history WHERE id NOT IN (
                SELECT id FROM skip_history ORDER BY timestamp DESC LIMIT $MAX_HISTORY_ROWS
            )
            """.trimIndent(),
        )
        return deletedOld
    }

    // ==================== SuppressionRule CRUD ====================

    @Synchronized
    fun getAllSuppressions(): List<SuppressionRule> {
        val result = mutableListOf<SuppressionRule>()
        readableDatabase.rawQuery(
            "SELECT id, package_name, module_id, rule_id, view_id, normalized_text, quantized_bounds, note, created_at FROM suppression_rule ORDER BY created_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    SuppressionRule(
                        id = c.getLong(0),
                        packageName = c.getString(1),
                        moduleId = c.getString(2),
                        ruleId = c.getString(3),
                        viewId = c.getString(4),
                        normalizedText = c.getString(5),
                        quantizedBounds = c.getString(6),
                        note = c.getString(7),
                        createdAt = c.getLong(8),
                    ),
                )
            }
        }
        return result
    }

    @Synchronized
    fun insertSuppression(rule: SuppressionRule): Long {
        val cv = ContentValues().apply {
            put("package_name", rule.packageName)
            put("module_id", rule.moduleId)
            put("rule_id", rule.ruleId)
            put("view_id", rule.viewId)
            put("normalized_text", rule.normalizedText)
            put("quantized_bounds", rule.quantizedBounds)
            put("note", rule.note)
            put("created_at", rule.createdAt)
        }
        return writableDatabase.insert("suppression_rule", null, cv)
    }

    @Synchronized
    fun deleteSuppression(id: Long) {
        writableDatabase.delete("suppression_rule", "id = ?", arrayOf(id.toString()))
    }

    // ==================== PendingReport Queue CRUD ====================

    @Synchronized
    fun enqueuePendingReport(item: PendingReportRecord): Long {
        val cv = ContentValues().apply {
            put("kind", item.kind)
            put("title", item.title)
            put("package_name", item.packageName)
            put("module_id", item.moduleId)
            put("rule_id", item.ruleId)
            put("body_markdown", item.bodyMarkdown)
            put("labels_csv", item.labelsCsv)
            put("linked_history_id", item.linkedHistoryId)
            put("retry_count", item.retryCount)
            put("created_at", item.createdAt)
        }
        val id = writableDatabase.insert("pending_report", null, cv)
        // 队列上限 100 条，防长期离线堆积
        writableDatabase.execSQL(
            """
            DELETE FROM pending_report WHERE id NOT IN (
                SELECT id FROM pending_report ORDER BY created_at DESC LIMIT 100
            )
            """.trimIndent(),
        )
        return id
    }

    @Synchronized
    fun getPendingReports(limit: Int = 20): List<PendingReportRecord> {
        val list = mutableListOf<PendingReportRecord>()
        readableDatabase.rawQuery(
            "SELECT id, kind, title, package_name, module_id, rule_id, body_markdown, labels_csv, linked_history_id, retry_count, created_at FROM pending_report ORDER BY created_at ASC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    PendingReportRecord(
                        id = c.getLong(0),
                        kind = c.getString(1),
                        title = c.getString(2),
                        packageName = c.getString(3),
                        moduleId = c.getString(4),
                        ruleId = c.getString(5),
                        bodyMarkdown = c.getString(6),
                        labelsCsv = c.getString(7),
                        linkedHistoryId = c.getLong(8),
                        retryCount = c.getInt(9),
                        createdAt = c.getLong(10),
                    ),
                )
            }
        }
        return list
    }

    @Synchronized
    fun deletePendingReport(id: Long) {
        writableDatabase.delete("pending_report", "id = ?", arrayOf(id.toString()))
    }

    @Synchronized
    fun incrementPendingReportRetry(id: Long) {
        writableDatabase.execSQL("UPDATE pending_report SET retry_count = retry_count + 1 WHERE id = ?", arrayOf(id))
        writableDatabase.delete("pending_report", "retry_count >= 5", null)
    }

    companion object {
        private const val DB_NAME = "ad_skip_pro.db"
        private const val DB_VERSION = 2
        const val RETENTION_DAYS = 7L
        const val RETENTION_MS = RETENTION_DAYS * 24L * 60L * 60L * 1000L
        const val MAX_HISTORY_ROWS = 5_000

        private fun splitCsv(raw: String?): List<String> =
            raw.orEmpty().split(',', '，', ';', '；').map { it.trim() }.filter { it.isNotEmpty() }

        fun encodeSignature(sig: NodeSignature): String = JSONObject().apply {
            put("pkg", sig.packageName)
            put("act", sig.activityName)
            put("mod", sig.moduleId)
            put("rule", sig.ruleId)
            put("vid", sig.viewId)
            put("cls", sig.className)
            put("txt", sig.normalizedText)
            put("bnd", sig.quantizedBounds)
        }.toString()

        fun decodeSignature(json: String): NodeSignature = runCatching {
            val o = JSONObject(json)
            NodeSignature(
                packageName = o.optString("pkg"),
                activityName = o.optString("act"),
                moduleId = o.optString("mod"),
                ruleId = o.optString("rule"),
                viewId = o.optString("vid"),
                className = o.optString("cls"),
                normalizedText = o.optString("txt"),
                quantizedBounds = o.optString("bnd"),
            )
        }.getOrElse {
            NodeSignature("", "", "", "", "", "", "", "")
        }
    }
}
