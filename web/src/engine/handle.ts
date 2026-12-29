/** What the worker does with a request. Kept apart from the worker so that it can be tested. */
import type { Sqlite3Static } from '@sqlite.org/sqlite-wasm';
import { Database, sqliteMessage, type QueryResult } from './database';
import { explain } from './explainer';
import { gradeChoice, Grader } from './grader';
import type { Request, SandboxOutput } from './protocol';
import { split } from './sql';

export function handle(sqlite: Sqlite3Static, request: Request): unknown {
  // No time limit inside the engine: the page stops a runaway query by terminating the worker.
  if (request.kind === 'grade') {
    const { exercise, dataset, answer } = request;
    const grader = new Grader(sqlite, new Map([[dataset.id, dataset]]), false);
    try {
      if (exercise.type === 'choice') return gradeChoice(exercise, answer.choice);
      return exercise.type === 'blank' ? grader.gradeBlanks(exercise, answer.blanks) : grader.grade(exercise, answer.text);
    } catch (e) {
      // A grading bug must show up as a message, never as a crash.
      return { code: 'SQL_ERROR', message: `That query could not be checked: ${sqliteMessage(e)}` };
    }
  }
  if (request.kind === 'schema') return new Database(sqlite, request.dataset, null, false).use((db) => db.schema());
  if (request.kind === 'tables') {
    // Every row, for the data model of a Power BI task: nothing a question rests on may be cut off.
    return new Database(sqlite, request.dataset, null, false).use((db) => db.tableNames().map((name) => ({
      name,
      columns: db.run(`SELECT name FROM pragma_table_info('${name}')`)!.rows.map((r) => r.t[0]),
      rows: db.run(`SELECT * FROM "${name}"`, undefined, Infinity)!,
    })));
  }
  if (request.kind === 'table') return new Database(sqlite, request.dataset, null, false).use((db) => db.table(request.name));
  if (request.kind === 'query') return new Database(sqlite, request.dataset, null, false).use((db) => db.run(request.sql)!);
  return sandbox(sqlite, request);
}

function sandbox(sqlite: Sqlite3Static, { dataset, sql }: Extract<Request, { kind: 'sandbox' }>): SandboxOutput {
  const statements = split(sql);
  if (!statements.length) return { message: 'Write a query first.', failed: true };
  try {
    return new Database(sqlite, dataset, null, false).use((db) => {
      const tables = db.tables();
      let last: QueryResult | null = null;
      for (const s of statements) {
        try {
          last = db.run(s);
        } catch (e) {
          return { message: explain(sqliteMessage(e), s, tables).message, failed: true };
        }
      }
      if (!last) return { message: `Done. ${statements.length} statement(s) ran.` };
      return { message: last.truncated ? `Showing the first ${last.rows.length} rows.` : `${last.rows.length} row(s).`, result: last };
    });
  } catch (e) {
    return { message: `Could not run this: ${sqliteMessage(e)}`, failed: true };
  }
}
