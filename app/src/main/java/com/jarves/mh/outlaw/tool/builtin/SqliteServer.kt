package com.jarves.mh.outlaw.tool.builtin


import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** What a statement may do. read_query takes only [isReadOnly] SQL, AND runs on a read-only connection. */
object SqlGuard {
    private val WRITE_WORDS = Regex("(?i)\\b(INSERT|UPDATE|DELETE|REPLACE|UPSERT|CREATE|DROP|ALTER|ATTACH|DETACH|VACUUM|REINDEX|TRUNCATE)\\b")
    private val READ_PRAGMAS = setOf("table_info", "table_xinfo", "table_list", "index_list", "index_info", "foreign_key_list")

    fun strip(sql: String): String = sql.replace(Regex("(?s)/\\*.*?\\*/"), " ").replace(Regex("--[^\\n]*"), " ").trim().trimEnd(';').trim()

    fun single(sql: String): Boolean = strip(sql).let { it.isNotEmpty() && ';' !in it }

    fun isReadOnly(sql: String): Boolean {
        val s = strip(sql)
        if (!single(sql) || WRITE_WORDS.containsMatchIn(s)) return false
        val first = s.substringBefore(' ').substringBefore('(').uppercase()
        return when (first) {
            "SELECT", "WITH", "EXPLAIN", "VALUES" -> true
            "PRAGMA" -> '=' !in s && s.removePrefix(s.take(6)).trim().substringBefore('(').trim().lowercase() in READ_PRAGMAS
            else -> false
        }
    }

    fun isCreateTable(sql: String): Boolean = single(sql) && strip(sql).uppercase().startsWith("CREATE TABLE")

    fun isWrite(sql: String): Boolean = single(sql) && !isReadOnly(sql) && strip(sql).substringBefore(' ').uppercase() in setOf("INSERT", "UPDATE", "DELETE", "REPLACE", "WITH")

    fun safeTable(name: String?): Boolean = name != null && Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$").matches(name)
}

/** The SQLite engine (Android's in the app; a fake in JVM tests). */
interface SqlBackend {
    fun query(db: File, sql: String, maxRows: Int): JSONArray
    fun exec(db: File, sql: String): String
}

object AndroidSql : SqlBackend {
    override fun query(db: File, sql: String, maxRows: Int): JSONArray =
        SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            d.rawQuery(sql, null).use { c ->
                val rows = JSONArray()
                while (rows.length() < maxRows && c.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until c.columnCount) row.put(c.getColumnName(i), value(c, i))
                    rows.put(row)
                }
                rows
            }
        }

    private fun value(c: Cursor, i: Int): Any = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        Cursor.FIELD_TYPE_BLOB -> "<blob ${c.getBlob(i).size} bytes>"
        else -> c.getString(i)
    }

    override fun exec(db: File, sql: String): String =
        SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY).use { d ->
            d.compileStatement(sql).use { st -> "rows affected: ${st.executeUpdateDelete()}" }
        }
}

/** Built-in « SQLite »: a database FILE INSIDE the project. read_query/list_tables/describe_table free; write_query/create_table ask. */
object SqliteServer {
    const val ID = "sqlite"
    private const val MAX_ROWS = 200
    private val DB = "db" to stringProp("Database file inside the project, e.g. data/app.db")

    fun tools(backend: SqlBackend = AndroidSql): List<Tool> = listOf(
        Q(backend, "read_query", "Run a SELECT (read-only) on a project SQLite file.", objectSchema(listOf(DB, "query" to stringProp("SELECT …")), listOf("db", "query"))) { a -> a?.str("query")?.takeIf(SqlGuard::isReadOnly) },
        Q(backend, "list_tables", "List the tables of a project SQLite file.", objectSchema(listOf(DB), listOf("db"))) { _ -> "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name" },
        Q(backend, "describe_table", "Columns of one table.", objectSchema(listOf(DB, "table_name" to stringProp("Table")), listOf("db", "table_name"))) { a -> a?.str("table_name")?.takeIf(SqlGuard::safeTable)?.let { "PRAGMA table_info($it)" } },
        X(backend, "write_query", "Run one INSERT/UPDATE/DELETE on a project SQLite file (asks first).", objectSchema(listOf(DB, "query" to stringProp("INSERT/UPDATE/DELETE …")), listOf("db", "query"))) { a -> a?.str("query")?.takeIf(SqlGuard::isWrite) },
        X(backend, "create_table", "Run one CREATE TABLE on a project SQLite file (asks first; creates the file if needed).", objectSchema(listOf(DB, "query" to stringProp("CREATE TABLE …")), listOf("db", "query"))) { a -> a?.str("query")?.takeIf(SqlGuard::isCreateTable) },
    )

    class Q(private val backend: SqlBackend, name: String, d: String, schema: String, private val sql: (com.jarves.mh.outlaw.tool.fs.Args?) -> String?) : BuiltinTool(ID, name, d, schema, ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call)
            val (db, rel) = FilesystemServer.resolve(context, a?.str("db"), false)
            if (db == null) return err(rel)
            if (!db.isFile) return err("$rel does not exist")
            val q = sql(a) ?: return err("only one read-only statement (SELECT/WITH/EXPLAIN, or a valid table name) is allowed here; use write_query to change data")
            val rows = runCatching { backend.query(db, q, MAX_ROWS) }.getOrElse { return err("sqlite: ${it.message}") }
            return ToolOutcome(rows.toString(), "sqlite : ${rows.length()} ligne(s)")
        }
    }

    class X(private val backend: SqlBackend, name: String, d: String, schema: String, private val sql: (com.jarves.mh.outlaw.tool.fs.Args?) -> String?) : BuiltinTool(ID, name, d, schema, ToolAccess.WRITE) {
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
            val a = args(call)
            return ApprovalPreview(ApprovalKind.FILE_EDIT, "SQLite · ${tool.replace('_', ' ')} · ${a?.str("db").orEmpty()}", a?.str("query").orEmpty().take(400), canAlwaysAllow = false)
        }

        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call)
            val (db, rel) = FilesystemServer.resolve(context, a?.str("db"), true)
            if (db == null) return err(rel)
            val q = sql(a) ?: return err(if (tool == "create_table") "only one CREATE TABLE statement is allowed" else "only one INSERT/UPDATE/DELETE statement is allowed (reads: read_query)")
            db.parentFile?.mkdirs()
            val out = runCatching { backend.exec(db, q) }.getOrElse { return err("sqlite: ${it.message}") }
            return ToolOutcome(out, "sqlite : ${tool.replace('_', ' ')}", changedPaths = listOf(rel))
        }
    }
}
