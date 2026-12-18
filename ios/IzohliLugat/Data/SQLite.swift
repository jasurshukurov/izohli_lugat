import Foundation
import SQLite3

/// Used exclusively on DictionaryStore's actor. C pointers never escape a query.
final class SQLite {
    enum Failure: Error {
        case missingBook, invalidBook, invalidSection, invalidPage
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

    init(library: URL, book: URL) throws {
        guard FileManager.default.fileExists(atPath: book.path) else { throw Failure.missingBook }
        try FileManager.default.createDirectory(at: library.deletingLastPathComponent(),
                                                withIntermediateDirectories: true)
        var database: OpaquePointer?
        let options = SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_URI | SQLITE_OPEN_FULLMUTEX
        let result = sqlite3_open_v2(library.path, &database, options, nil)
        guard result == SQLITE_OK, let handle = database else {
            sqlite3_close(database)
            throw Failure.sqlite(result)
        }
        connection = handle
        sqlite3_busy_timeout(handle, 2500)
        // The installed app bundle is immutable. User lists are the only writable tables.
        try execute("ATTACH DATABASE ? AS book", [.text(book.absoluteString + "?mode=ro&immutable=1")])
        guard try scalar("SELECT count(*) FROM book.browse") > 0,
              try scalar("SELECT count(*) FROM book.search WHERE canonical = 1") ==
                scalar("SELECT count(*) FROM book.izohli") else { throw Failure.invalidBook }
        for table in ["favorites", "history"] {
            try execute("CREATE TABLE IF NOT EXISTS \(table) (seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL)")
        }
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
