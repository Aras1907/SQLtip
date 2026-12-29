import type { Database as Handle, Sqlite3Static } from '@sqlite.org/sqlite-wasm';
import type { Dataset } from '../content';
import { split } from './sql';

export type Value = null | number | bigint | string | Uint8Array;
/** [v] is what grading compares, [t] is what the user sees. */
export interface Row { v: Value[]; t: string[] }
export interface QueryResult { columns: string[]; rows: Row[]; truncated: boolean }
/** [rows] holds the first rows only when [total] is larger than a page. */
export interface TableInfo { name: string; columns: string[]; total: number; rows: QueryResult }

export class SqlTimeout extends Error {
  constructor() {
    super('The query ran too long and was stopped.');
  }
}

export const TIMEOUT_MS = 2500;
export const MAX_ROWS = 500;
/** How many rows of a table the schema shows before "Show all". */
export const PAGE_ROWS = 50;

/** How many rows of a table are on screen, so that a cut table never looks complete. */
export const rowsLabel = (shown: number, total: number) =>
  shown < total ? `First ${shown} of ${total} rows` : `${total} ${total === 1 ? 'row' : 'rows'}`;

export function formatValue(v: Value, real = false): string {
  if (v === null) return 'NULL';
  if (v instanceof Uint8Array) return `<${v.length} bytes>`;
  if (real && typeof v === 'number') {
    const x = Math.round(v * 1e6) / 1e6;
    return Number.isInteger(x) && Math.abs(x) < 1e15 ? x.toFixed(1) : String(x);
  }
  return String(v);
}

/** The message SQLite produced, without the wrapper the JavaScript API adds. */
export const sqliteMessage = (e: unknown): string =>
  (e instanceof Error ? e.message : String(e)).replace(/^SQLITE_\w+: sqlite3 result code \d+: /, '');

/**
 * A fresh in-memory SQLite database. Every attempt gets its own instance, so user
 * statements can never damage anything that outlives the attempt.
 */
export class Database {
  private db: Handle;
  private deadline = Infinity;
  private timedOut = false;

  /** With [timeLimit] off the caller must stop runaway queries itself (the app terminates the worker). */
  constructor(private sqlite: Sqlite3Static, dataset: Dataset, variantId: string | null = null, private timeLimit = true) {
    this.db = new sqlite.oo1.DB(':memory:', 'c');
    // Read "text" in double quotes as a string when no column has that name, as the app's SQLite does.
    sqlite.capi.sqlite3_db_config(this.db, sqlite.capi.SQLITE_DBCONFIG_DQS_DML, 1, 0);
    this.exec('PRAGMA foreign_keys = ON');
    split(dataset.schema).forEach((s) => this.exec(s));
    split(dataset.data).forEach((s) => this.exec(s));
    if (variantId !== null) split(dataset.variants!.find((v) => v.id === variantId)!.sql).forEach((s) => this.exec(s));
    // Guards against memory bombs and file access from the sandbox.
    const { capi } = sqlite;
    capi.sqlite3_limit(this.db, capi.SQLITE_LIMIT_LENGTH, 100_000);
    capi.sqlite3_limit(this.db, capi.SQLITE_LIMIT_ATTACHED, 0);
    capi.sqlite3_limit(this.db, capi.SQLITE_LIMIT_COLUMN, 200);
    this.exec('PRAGMA max_page_count = 4096');
    // Stops sort or join bombs from exhausting memory; SQLite only allows lowering this.
    this.exec('PRAGMA hard_heap_limit = 134217728');
    if (timeLimit) {
      capi.sqlite3_progress_handler(
        this.db,
        1000,
        () => {
          if (performance.now() <= this.deadline) return 0;
          this.timedOut = true;
          return 1;
        },
        0,
      );
    }
  }

  private exec(sql: string) {
    this.db.exec(sql);
  }

  /** Runs one statement. Returns null for statements that produce no result set. */
  run(statement: string, timeoutMs = TIMEOUT_MS, maxRows = MAX_ROWS): QueryResult | null {
    this.deadline = this.timeLimit ? performance.now() + timeoutMs : Infinity;
    this.timedOut = false;
    let stmt;
    try {
      stmt = this.db.prepare(statement);
      if (stmt.columnCount === 0) {
        stmt.step();
        return null;
      }
      const { capi } = this.sqlite;
      const columns = stmt.getColumnNames([]);
      const rows: Row[] = [];
      let truncated = false;
      while (stmt.step()) {
        if (rows.length === maxRows) {
          truncated = true;
          break;
        }
        const row: Row = { v: [], t: [] };
        for (let i = 0; i < columns.length; i++) {
          const real = capi.sqlite3_column_type(stmt, i) === capi.SQLITE_FLOAT;
          const value = stmt.get(i) as Value;
          row.v.push(value);
          row.t.push(formatValue(value, real));
        }
        rows.push(row);
      }
      return { columns, rows, truncated };
    } catch (e) {
      if (this.timedOut) throw new SqlTimeout();
      throw e;
    } finally {
      this.deadline = Infinity;
      try {
        stmt?.finalize();
      } catch {
        // finalize repeats the error of a failed step
      }
    }
  }

  /** Rolls back a transaction the script left open. Returns true if there was one. */
  rollbackIfOpen(): boolean {
    if (this.sqlite.capi.sqlite3_get_autocommit(this.db)) return false;
    this.exec('ROLLBACK');
    return true;
  }

  tableNames(): string[] {
    return this.run(
      "SELECT name FROM sqlite_schema WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%' ORDER BY name",
    )!.rows.map((r) => r.v[0] as string);
  }

  columns(table: string): string[] {
    return this.run(`SELECT name FROM pragma_table_info('${table.replaceAll("'", "''")}')`)!.rows.map((r) => r.v[0] as string);
  }

  tables(): Map<string, string[]> {
    return new Map(this.tableNames().map((t) => [t, this.columns(t)]));
  }

  /** The first [limit] rows of a table, or all of them. */
  table(name: string, limit = Number.MAX_SAFE_INTEGER): QueryResult {
    return this.run(`SELECT * FROM "${name}" LIMIT ${limit}`, TIMEOUT_MS, limit)!;
  }

  schema(pageRows = PAGE_ROWS): TableInfo[] {
    return this.tableNames().map((name) => ({
      name,
      columns: this.run(`SELECT name, type FROM pragma_table_info('${name}')`)!.rows.map((r) => `${r.t[0]} ${r.t[1]}`.trim()),
      total: Number(this.run(`SELECT COUNT(*) FROM "${name}"`)!.rows[0].v[0]),
      rows: this.table(name, pageRows),
    }));
  }

  close() {
    this.db.close();
  }

  use<T>(block: (db: Database) => T): T {
    try {
      return block(this);
    } finally {
      this.close();
    }
  }
}
