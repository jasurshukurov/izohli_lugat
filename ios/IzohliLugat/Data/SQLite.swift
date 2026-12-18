import Foundation
import SQLite3

/// Used exclusively on DictionaryStore's actor. C pointers never escape a query.
final class SQLite {
    enum Failure: Error {
        case missingBook, invalidBook, invalidSection, invalidPage, libraryUnavailable, listWriteFailed
        case sqlite(Int32)
    }

    enum Binding {
        case text(String)
        case integer(Int64)
    }

    struct Row {
        fileprivate let statement: OpaquePointer

        func int(_ column: Int32) -> Int64 {
            sqlite3_column_int64(statement, column)
        }

        func text(_ column: Int32) -> String {
            guard let bytes = sqlite3_column_text(statement, column) else { return "" }
            return String(cString: bytes)
        }
    }

    private let connection: OpaquePointer
    let isFallback: Bool

    init(library: URL?, book: URL) throws {
        guard FileManager.default.fileExists(atPath: book.path) else { throw Failure.missingBook }
        if let library {
            try FileManager.default.createDirectory(at: library.deletingLastPathComponent(),
                                                    withIntermediateDirectories: true)
        }
        isFallback = library == nil
        var database: OpaquePointer?
        let options = SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_URI | SQLITE_OPEN_FULLMUTEX
        let result = sqlite3_open_v2(library?.path ?? ":memory:", &database, options, nil)
        guard result == SQLITE_OK, let handle = database else {
            sqlite3_close(database)
            throw Failure.sqlite(result)
        }
        connection = handle
        sqlite3_busy_timeout(handle, 2500)
        // The installed app bundle is immutable. User lists are the only writable tables.
        try execute("ATTACH DATABASE ? AS book", [.text(book.absoluteString + "?mode=ro&immutable=1")])
        let entries = try scalar("SELECT count(*) FROM book.izohli")
        guard entries > 0, try scalar("SELECT count(*) FROM book.browse") == entries,
              try scalar("SELECT count(*) FROM book.search WHERE canonical = 1") == entries else {
            throw Failure.invalidBook
        }
        guard sqlite3_db_readonly(handle, "main") == 0,
              try query("PRAGMA main.quick_check(1)", map: { $0.text(0) }) == ["ok"] else {
            throw Failure.libraryUnavailable
        }
        try transaction {
            for table in ["favorites", "history"] {
                try execute("CREATE TABLE IF NOT EXISTS \(table) (seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL)")
                // CREATE IF NOT EXISTS accepts unrelated tables with the same name.
                // Both ordered visits and idempotent saves rely on these keys.
                let layout = try scalar("""
                    SELECT count(*) FROM pragma_table_info(?, 'main') WHERE upper(type) = 'INTEGER'
                    AND ((name = 'seq' AND pk = 1) OR (name = 'entry_id' AND pk = 0 AND "notnull" = 1))
                    """, [.text(table)])
                let unique = try scalar("""
                    SELECT EXISTS(SELECT 1 FROM pragma_index_list(?, 'main') i JOIN pragma_index_info(i.name, 'main') f
                                  WHERE i."unique" = 1 AND i.partial = 0
                                  GROUP BY i.name HAVING count(*) = 1 AND min(f.name) = 'entry_id')
                    """, [.text(table)])
                // A genuine INTEGER PRIMARY KEY aliases rowid and has no separate
                // index. DESC and WITHOUT ROWID can look identical in table_info
                // but won't assign the sequence number on an ordinary insert.
                let separateKey = try scalar("SELECT count(*) FROM pragma_index_list(?, 'main') WHERE origin = 'pk'",
                                             [.text(table)])
                // An older app cannot supply required data for extra columns
                // restored from another schema. PRAGMA returns the SQL text
                // for DEFAULT NULL. Keep quotes on a literal string 'NULL'.
                let requiredExtras = try scalar("""
                    SELECT count(*) FROM pragma_table_info(?, 'main')
                    WHERE name NOT IN ('seq', 'entry_id') AND "notnull" = 1
                      AND (dflt_value IS NULL OR upper(trim(dflt_value, ' ()' || char(9,10,12,13))) = 'NULL')
                    """, [.text(table)])
                guard layout == 2, unique == 1, separateKey == 0, requiredExtras == 0 else {
                    throw Failure.libraryUnavailable
                }
            }
        }
        // Empty tables preserve the dictionary joins, never accept temporary saves.
        if isFallback { try execute("PRAGMA query_only = ON") }
    }

    deinit { sqlite3_close_v2(connection) }

    func query<T>(_ sql: String, _ values: [Binding] = [], map: (Row) throws -> T) throws -> [T] {
        var statement: OpaquePointer?
        let code = sqlite3_prepare_v2(connection, sql, -1, &statement, nil)
        guard code == SQLITE_OK, let statement else { throw Failure.sqlite(code) }
        defer { sqlite3_finalize(statement) }
        guard values.count == sqlite3_bind_parameter_count(statement) else { throw Failure.sqlite(SQLITE_RANGE) }
        for (offset, value) in values.enumerated() {
            let index = Int32(offset + 1)
            let status: Int32
            switch value {
            case .text(let string):
                let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
                status = sqlite3_bind_text(statement, index, string, Int32(string.utf8.count), transient)
            case .integer(let number):
                status = sqlite3_bind_int64(statement, index, number)
            }
            guard status == SQLITE_OK else { throw Failure.sqlite(status) }
        }
        var rows = [T]()
        while true {
            let status = sqlite3_step(statement)
            if status == SQLITE_DONE { return rows }
            guard status == SQLITE_ROW else { throw Failure.sqlite(status) }
            rows.append(try map(Row(statement: statement)))
        }
    }

    func execute(_ sql: String, _ values: [Binding] = []) throws {
        _ = try query(sql, values) { _ in () }
    }

    /// Only used inside a transaction. A restored trigger can skip a write
    /// without an error, or modify other rows before it returns.
    func changeList(_ sql: String, _ values: [Binding] = [], expecting count: Int64) throws {
        let before = sqlite3_total_changes(connection)
        try execute(sql, values)
        let changed = sqlite3_changes(connection)
        guard Int64(changed) == count, sqlite3_total_changes(connection) &- before == changed else {
            throw Failure.listWriteFailed
        }
    }

    func scalar(_ sql: String, _ values: [Binding] = []) throws -> Int64 {
        try query(sql, values) { $0.int(0) }.first ?? 0
    }

    func transaction(_ work: () throws -> Void) throws {
        try execute("BEGIN")
        do {
            try work()
            try execute("COMMIT")
        } catch {
            try? execute("ROLLBACK")
            throw error
        }
    }
}
