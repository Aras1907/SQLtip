import type { Sqlite3Static } from '@sqlite.org/sqlite-wasm';
import { assemble, type Dataset, type Exercise } from '../content';
import { Database, MAX_ROWS, SqlTimeout, sqliteMessage, TIMEOUT_MS, type QueryResult, type Row, type Value } from './database';
import { explain } from './explainer';
import { parseNumber } from './numbers';
import { codeOnly, firstWord, split, tokenize } from './sql';

/** Stable feedback category codes, shared with content/grading-cases.json. Do not rename. */
export const codes = [
  'CORRECT', 'EMPTY_INPUT', 'SYNTAX_ERROR', 'UNKNOWN_TABLE', 'UNKNOWN_COLUMN', 'AMBIGUOUS_COLUMN', 'UNKNOWN_FUNCTION',
  'MISUSED_AGGREGATE', 'MISSING_GROUP_BY', 'CONSTRAINT_VIOLATION', 'SQL_ERROR', 'TIMEOUT', 'ROW_LIMIT',
  'MULTIPLE_STATEMENTS', 'NOT_A_QUERY', 'NULL_COMPARISON', 'WRONG_COLUMN_COUNT', 'WRONG_COLUMN_NAMES', 'EXTRA_ROWS',
  'MISSING_ROWS', 'DUPLICATE_ROWS', 'WRONG_ORDER', 'WRONG_VALUES', 'NO_CHANGE', 'WRONG_STATE', 'TRANSACTION_OPEN',
  'MISSING_TECHNIQUE', 'INDEX_NOT_USED', 'HARDCODED', 'WRONG_CHOICE',
  'NOT_A_NUMBER', 'AMBIGUOUS_NUMBER', 'WRONG_NUMBER', 'TYPICAL_MISTAKE',
] as const;
export type Code = (typeof codes)[number];

export interface Grade {
  code: Code;
  message: string;
  /** Extra exercise-specific advice. */
  tip?: string;
  actual?: QueryResult;
  expected?: QueryResult;
}

export const correct = (g: Grade) => g.code === 'CORRECT';
/** Nothing was answered yet, so it does not count as a try. */
export const unanswered = (g: Grade) => g.code === 'EMPTY_INPUT' || g.code === 'NOT_A_NUMBER' || g.code === 'AMBIGUOUS_NUMBER';
const grade_ = (code: Code, message: string, extra: Partial<Grade> = {}): Grade => ({ code, message, ...extra });

export function gradeChoice(exercise: Exercise, index: number): Grade {
  const option = exercise.options?.[index];
  if (!option) return grade_('EMPTY_INPUT', 'Pick one of the options first.');
  return grade_(option.correct ? 'CORRECT' : 'WRONG_CHOICE', option.why);
}

export const DEFAULT_TOLERANCE = 1e-7;

export function gradeNumber(exercise: Exercise, text: string): Grade {
  if (text.trim() === '') return grade_('EMPTY_INPUT', 'Type your answer first.');
  const parsed = parseNumber(text);
  if (parsed.kind === 'nan') return grade_('NOT_A_NUMBER', 'Type just one number, such as 12.5, without words, currency signs or thousands separators.');
  if (parsed.kind === 'ambiguous') {
    const { whole, fraction } = parsed;
    return grade_('AMBIGUOUS_NUMBER', `Is that comma a thousands separator or a decimal comma? Write ${whole}${fraction} for thousands, or ${whole}.${fraction} for a decimal.`);
  }
  const { value } = parsed;
  const answer = exercise.answer!;
  const tolerance = exercise.tolerance ?? DEFAULT_TOLERANCE;
  const near = (target: number, allowed: number) => Math.abs(value - target) <= allowed + 1e-9;
  if (near(answer, tolerance)) return grade_('CORRECT', 'Correct.');
  const trap = exercise.traps?.find((t) => near(t.value, t.tolerance ?? tolerance));
  if (trap) return grade_('TYPICAL_MISTAKE', trap.feedback);
  if (exercise.unit === '%' && Math.abs(value * 100 - answer) <= tolerance + 1e-9) {
    return grade_('TYPICAL_MISTAKE', 'That is the fraction. Give it as a percentage: multiply by 100.');
  }
  return grade_('WRONG_NUMBER', 'That is not the expected number. Check what you count, what you divide by and how you round.');
}

const hasJoin = (sql: string, solution: string) => [sql, solution].some((s) => /\bjoin\b/.test(codeOnly(s)));

export function timeoutGrade(exercise: Exercise, sql: string): Grade {
  const join = hasJoin(sql, exercise.solution ?? '') ? ' or a join without ON' : '';
  return grade_('TIMEOUT', `Stopped after ${TIMEOUT_MS / 1000} seconds. Look for a recursive CTE with no end condition${join}.`);
}

const otherCommands = new Set(['insert', 'update', 'delete', 'create', 'drop', 'alter', 'replace', 'begin', 'commit', 'rollback', 'pragma', 'explain', 'attach']);

/** Grades on what a query does, never on how it is written. */
export class Grader {
  constructor(private sqlite: Sqlite3Static, private datasets: Map<string, Dataset>, private timeLimit = true) {}

  private database(dataset: Dataset, variant: string | null) {
    return new Database(this.sqlite, dataset, variant, this.timeLimit);
  }

  gradeBlanks(exercise: Exercise, filled: string[]): Grade {
    const gaps = exercise.template!.split('___').length - 1;
    if (filled.length < gaps || filled.some((f) => f.trim() === '')) return grade_('EMPTY_INPUT', 'Fill in every gap first.');
    return this.grade(exercise, assemble(exercise, filled));
  }

  /** Grades a submitted script for write, blank and fix exercises, or the text of a number exercise. */
  grade(exercise: Exercise, sql: string): Grade {
    if (exercise.type === 'number') return gradeNumber(exercise, sql);
    const statements = split(sql);
    if (statements.length === 0) return grade_('EMPTY_INPUT', 'Write a query first.');
    if (!isScript(exercise)) {
      if (statements.length > 1) return grade_('MULTIPLE_STATEMENTS', `This task needs a single query, but you wrote ${statements.length} statements.`);
      if (otherCommands.has(firstWord(statements[0]))) return grade_('NOT_A_QUERY', 'This task only reads data. Write a SELECT (or WITH ... SELECT) query.');
    }
    const dataset = this.datasets.get(exercise.dataset ?? 'shop')!;
    const base = this.attempt(exercise, sql, statements, dataset, null);
    if (!correct(base)) return { ...base, tip: tipFor(exercise, sql) };
    for (const variant of dataset.variants ?? []) {
      const other = this.attempt(exercise, sql, statements, dataset, variant.id);
      if (!correct(other)) {
        return grade_(
          'HARDCODED',
          'Right on the sample data, but wrong when the rows change. Do not hard-code values you read from the tables; let the query work them out.',
          { tip: tipFor(exercise, sql) ?? other.message, actual: other.actual, expected: other.expected },
        );
      }
    }
    return base;
  }

  private attempt(exercise: Exercise, sql: string, statements: string[], dataset: Dataset, variant: string | null): Grade {
    return this.database(dataset, variant).use((db) => {
      const tables = db.tables();
      let actual: QueryResult | null = null;
      try {
        for (const s of statements) actual = db.run(s) ?? actual;
      } catch (e) {
        if (e instanceof SqlTimeout) return timeoutGrade(exercise, sql);
        const ex = explain(sqliteMessage(e), sql, tables);
        return grade_(ex.code, ex.message);
      }
      let grade: Grade;
      if (isScript(exercise)) grade = this.gradeScript(exercise, db, dataset, variant);
      else {
        if (!actual) return grade_('NOT_A_QUERY', 'Your statement returned no result. Write a SELECT query.');
        if (actual.truncated) {
          const advice = hasJoin(sql, exercise.solution!) ? 'Check your join conditions and recursion limit.' : 'Check your filter and recursion limit.';
          return grade_('ROW_LIMIT', `More than ${MAX_ROWS} rows. ${advice}`, { actual });
        }
        const expected = this.database(dataset, variant).use((r) => r.run(exercise.solution!)!);
        grade = compare(exercise, sql, actual, expected);
      }
      const need = exercise.require;
      if (correct(grade) && need && !new RegExp(need.pattern, 'i').test(codeOnly(sql))) {
        return grade_('MISSING_TECHNIQUE', `The result is right. ${need.message}`, { actual: grade.actual, expected: grade.expected });
      }
      return grade;
    });
  }

  private gradeScript(exercise: Exercise, db: Database, dataset: Dataset, variant: string | null): Grade {
    if (db.rollbackIfOpen()) return grade_('TRANSACTION_OPEN', 'Your transaction was never committed, so the changes are lost. Finish it with COMMIT.');
    return this.database(dataset, variant).use((reference) => {
      split(exercise.solution!).forEach((s) => reference.run(s));
      reference.rollbackIfOpen();
      for (const table of exercise.state ?? []) {
        const query = `SELECT * FROM "${table}"`;
        if (!db.tableNames().includes(table)) return grade_('WRONG_STATE', `Table \`${table}\` no longer exists.`);
        const got = db.run(query)!;
        const want = reference.run(query)!;
        if (got.columns.length !== want.columns.length || !sameRows(got.rows, want.rows)) {
          const untouched = this.database(dataset, variant).use((u) => u.run(query)!);
          if (sameRows(got.rows, untouched.rows)) return grade_('NO_CHANGE', `The \`${table}\` table did not change.`);
          const extra = subtract(got.rows, want.rows);
          const lacking = subtract(want.rows, got.rows);
          return grade_(
            'WRONG_STATE',
            `\`${table}\` ends up different from expected: ${extra.length} row(s) should not be there and ${lacking.length} are missing. Below: only the differing rows.`,
            { actual: { columns: got.columns, rows: extra, truncated: false }, expected: { columns: want.columns, rows: lacking, truncated: false } },
          );
        }
      }
      if (exercise.planQuery) {
        const plan = db.run(`EXPLAIN QUERY PLAN ${exercise.planQuery}`)!;
        const used = plan.rows.some((row) => {
          const detail = row.t[row.t.length - 1];
          return detail.startsWith('SEARCH') && detail.includes('INDEX');
        });
        if (!used) return grade_('INDEX_NOT_USED', 'The query plan still does not search with an index. Index the column(s) in the WHERE clause, leading with the equality column.', { actual: plan });
      }
      return grade_('CORRECT', 'Correct.');
    });
  }
}

const isScript = (e: Exercise) => (e.state?.length ?? 0) > 0 || !!e.planQuery;

function compare(exercise: Exercise, sql: string, actual: QueryResult, expected: QueryResult): Grade {
  const wrong = (code: Code, message: string) => grade_(code, message, { actual, expected });
  const code = codeOnly(sql);
  const solution = codeOnly(exercise.solution!);
  const rowsMatch = actual.columns.length === expected.columns.length && sameRows(actual.rows, expected.rows);

  if (!rowsMatch) {
    if (/(=|!=|<>) *null\b/.test(code)) return wrong('NULL_COMPARISON', 'Nothing is ever equal (or unequal) to NULL, not even NULL. Use IS NULL or IS NOT NULL.');
    if (actual.columns.length !== expected.columns.length) {
      return wrong('WRONG_COLUMN_COUNT', `Expected ${expected.columns.length} column(s) but got ${actual.columns.length}.`);
    }
    if (solution.includes('group by') && !code.includes('group by') && /\b(count|sum|avg|min|max|total) ?\(/.test(code)) {
      return wrong('MISSING_GROUP_BY', 'You need one result per group, but there is no GROUP BY, so the aggregate collapses everything together.');
    }
    const extra = subtract(actual.rows, expected.rows);
    const lacking = subtract(expected.rows, actual.rows);
    const counts = `You returned ${actual.rows.length} row(s); expected ${expected.rows.length}.`;
    const joins = hasJoin(sql, exercise.solution!);
    const more = actual.rows.length > expected.rows.length;
    if (more && lacking.length === 0 && extra.every((e) => expected.rows.some((r) => sameRow(r, e)))) {
      return wrong('DUPLICATE_ROWS', `${counts} Some rows are repeated: ${joins ? 'perhaps a missing DISTINCT, or a join that multiplies rows (fan-out).' : 'perhaps a missing DISTINCT or GROUP BY.'}`);
    }
    if (more) return wrong('EXTRA_ROWS', `${counts} Too many rows: your ${joins ? 'filter or join condition' : 'filter'} lets through rows it should not.`);
    if (actual.rows.length < expected.rows.length) {
      return wrong('MISSING_ROWS', `${counts} Rows are missing: check for a filter that is too strict, ${joins ? 'an INNER JOIN that drops unmatched rows, ' : ''}or NULLs.`);
    }
    return wrong('WRONG_VALUES', `Right number of rows, but ${extra.length} of them have different values. Check which columns you select and how they are calculated.`);
  }
  if (exercise.ordered && !actual.rows.every((r, i) => sameRow(r, expected.rows[i]))) {
    return wrong('WRONG_ORDER', 'The rows are right but in the wrong order. Check ORDER BY: which columns, ASC or DESC, and the tie-breaker.');
  }
  if (exercise.checkNames && actual.columns.join('\u0000').toLowerCase() !== expected.columns.join('\u0000').toLowerCase()) {
    return wrong('WRONG_COLUMN_NAMES', `The data is right, but the column names must be: ${expected.columns.join(', ')}. Use AS.`);
  }
  return grade_('CORRECT', 'Correct.', { actual, expected });
}

function tipFor(exercise: Exercise, sql: string): string | undefined {
  const code = tokenize(sql).filter((t) => t.kind !== 'comment').map((t) => t.text).join('').replace(/\s+/g, ' ');
  return exercise.mistakes?.find((m) => new RegExp(m.pattern, 'i').test(code))?.feedback;
}

const isNumber = (v: Value): v is number | bigint => typeof v === 'number' || typeof v === 'bigint';

export function sameValue(a: Value, b: Value): boolean {
  if (a === null || b === null) return a === null && b === null;
  if (isNumber(a) && isNumber(b)) {
    const x = Number(a);
    const y = Number(b);
    return x === y || Math.abs(x - y) <= 1e-6 * Math.max(1, Math.abs(x), Math.abs(y));
  }
  if (a instanceof Uint8Array && b instanceof Uint8Array) return a.length === b.length && a.every((x, i) => x === b[i]);
  return a === b;
}

export const sameRow = (a: Row, b: Row) => a.v.length === b.v.length && a.v.every((x, i) => sameValue(x, b.v[i]));

/** Multiset difference: rows of [a] that have no partner in [b]. */
export function subtract(a: Row[], b: Row[]): Row[] {
  const pool = [...b];
  return a.filter((row) => {
    const i = pool.findIndex((r) => sameRow(r, row));
    if (i >= 0) pool.splice(i, 1);
    return i < 0;
  });
}

export const sameRows = (a: Row[], b: Row[]) => a.length === b.length && subtract(a, b).length === 0;
