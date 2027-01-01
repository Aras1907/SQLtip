import type { Sqlite3Static } from '@sqlite.org/sqlite-wasm';
import { assemble, type Dataset, type Exercise } from '../content';
import { Database, MAX_ROWS, SqlTimeout, sqliteMessage, TIMEOUT_MS, type QueryResult, type Row, type Value } from './database';
import { gradeDax } from './dax/grade';
import { daxModel } from './dax/load';
import type { Model } from './dax/model';
import { explain } from './explainer';
import { limits, orderAdvice, unlimited } from './ordering';
import { parseNumber } from './numbers';
import { codeOnly, firstWord, split, tokenize } from './sql';
import { gradeBuild, gradeOrder } from './steps';

/** Stable feedback category codes, shared with content/grading-cases.json. Do not rename. */
export const codes = [
  'CORRECT', 'EMPTY_INPUT', 'SYNTAX_ERROR', 'UNKNOWN_TABLE', 'UNKNOWN_COLUMN', 'AMBIGUOUS_COLUMN', 'UNKNOWN_FUNCTION',
  'MISUSED_AGGREGATE', 'MISSING_GROUP_BY', 'CONSTRAINT_VIOLATION', 'SQL_ERROR', 'TIMEOUT', 'ROW_LIMIT',
  'MULTIPLE_STATEMENTS', 'NOT_A_QUERY', 'NULL_COMPARISON', 'WRONG_COLUMN_COUNT', 'WRONG_COLUMN_NAMES', 'EXTRA_ROWS',
  'MISSING_ROWS', 'DUPLICATE_ROWS', 'WRONG_ORDER', 'WRONG_VALUES', 'NO_CHANGE', 'WRONG_STATE', 'TRANSACTION_OPEN',
  'MISSING_TECHNIQUE', 'INDEX_NOT_USED', 'HARDCODED', 'WRONG_CHOICE',
  'NOT_A_NUMBER', 'AMBIGUOUS_NUMBER', 'WRONG_NUMBER', 'TYPICAL_MISTAKE',
  'UNKNOWN_MEASURE', 'NAKED_COLUMN', 'UNSUPPORTED', 'DAX_ERROR', 'WRONG_ROWS', 'WRONG_TOTAL', 'SAME_ON_EVERY_ROW', 'NEEDS_DIVIDE', 'WRONG_SLOT',
] as const;
export type Code = (typeof codes)[number];

export interface Grade {
  code: Code;
  message: string;
  /** Extra exercise-specific advice. */
  tip?: string;
  actual?: QueryResult;
  expected?: QueryResult;
  /** The message explains the order, so no other tip is needed beside it. */
  ordering?: boolean;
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
  return grade_('WRONG_NUMBER', 'That is not the right number. Check what you count, what you divide by and how you round.');
}

const hasJoin = (sql: string, solution: string) => [sql, solution].some((s) => /\bjoin\b/.test(codeOnly(s)));

export function timeoutGrade(exercise: Exercise, sql: string): Grade {
  if (exercise.type === 'dax') return grade_('TIMEOUT', 'Stopped: this measure takes too long. Check for a function such as SUMX inside another one, both going through a large table.');
  const join = hasJoin(sql, exercise.solution ?? '') ? ' or a join without ON' : '';
  return grade_('TIMEOUT', `Stopped after ${TIMEOUT_MS / 1000} seconds. Look for a recursive CTE with no end condition${join}.`);
}

const errorCodes = new Set<Code>([
  'SYNTAX_ERROR', 'UNKNOWN_TABLE', 'UNKNOWN_COLUMN', 'AMBIGUOUS_COLUMN', 'UNKNOWN_FUNCTION',
  'MISUSED_AGGREGATE', 'CONSTRAINT_VIOLATION', 'SQL_ERROR', 'TIMEOUT',
]);
const otherCommands = new Set(['insert', 'update', 'delete', 'create', 'drop', 'alter', 'replace', 'begin', 'commit', 'rollback', 'pragma', 'explain', 'attach']);

const models = new Map<string, Model[]>();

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

  /** The data model of a dataset: the sample rows first, then each variant. Content never changes, so each is read once. */
  private models(dataset: Dataset) {
    const id = `${dataset.id}\n${dataset.data.length}`;
    let list = models.get(id);
    if (!list) {
      list = [null, ...(dataset.variants ?? []).map((v) => v.id)].map((v) => this.database(dataset, v).use((db) => daxModel(db, dataset)));
      models.set(id, list);
    }
    return list;
  }

  /** Grades what was submitted: a script, a measure, a number, or the choices of a "build" or "order" exercise. */
  grade(exercise: Exercise, sql: string): Grade {
    if (exercise.type === 'number') return gradeNumber(exercise, sql);
    if (exercise.type === 'build') return gradeBuild(exercise, sql);
    if (exercise.type === 'order') return gradeOrder(exercise, sql);
    if (exercise.type === 'dax') return gradeDax(exercise, sql, this.models(this.datasets.get(exercise.dataset ?? 'shop')!));
    const statements = split(sql);
    if (statements.length === 0) return grade_('EMPTY_INPUT', 'Write a query first.');
    if (!isScript(exercise)) {
      if (statements.length > 1) return grade_('MULTIPLE_STATEMENTS', `This task needs a single query, but you wrote ${statements.length} statements.`);
      if (otherCommands.has(firstWord(statements[0]))) return grade_('NOT_A_QUERY', 'This task only reads data. Write a query that starts with SELECT or WITH.');
    }
    const dataset = this.datasets.get(exercise.dataset ?? 'shop')!;
    const base = this.attempt(exercise, sql, statements, dataset, null);
    // A tip is about what the query returns, so it would only mislead when the query did not run.
    if (!correct(base)) return errorCodes.has(base.code) || base.ordering ? base : { ...base, tip: tipFor(exercise, sql) };
    for (const variant of dataset.variants ?? []) {
      const other = this.attempt(exercise, sql, statements, dataset, variant.id);
      if (!correct(other)) {
        return grade_(
          'HARDCODED',
          'Your answer is right on the sample data, but wrong when the rows change. Check what happens with empty (NULL) values, equal values, values exactly on a limit, and two rows with the same name. Do not type values that you read from the tables into your query. Result tables here show the changed data, not the tables in the schema.',
          { tip: other.ordering ? other.message : (tipFor(exercise, sql) ?? other.message), actual: other.actual, expected: other.expected },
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
          const advice = hasJoin(sql, exercise.solution!) ? 'Check your join conditions, and check that any recursive query stops.' : 'Check your filter, and check that any recursive query stops.';
          return grade_('ROW_LIMIT', `More than ${MAX_ROWS} rows. ${advice}`, { actual });
        }
        const expected = this.database(dataset, variant).use((r) => r.run(exercise.solution!)!);
        grade = compare(exercise, sql, actual, expected);
        if (!correct(grade) && exercise.ordered) grade = this.explainOrder(db, exercise, sql, grade);
      }
      const need = exercise.require;
      if (correct(grade) && need && !new RegExp(need.pattern, 'i').test(codeOnly(sql))) {
        return grade_('MISSING_TECHNIQUE', `The result is right. ${need.message}`, { actual: grade.actual, expected: grade.expected });
      }
      return grade;
    });
  }

  /**
   * Rewords a wrong answer whose columns and filter are right, so that only the order or the rows kept by
   * LIMIT and OFFSET are at fault. The code stays.
   */
  private explainOrder(db: Database, exercise: Exercise, sql: string, grade: Grade): Grade {
    const { actual, expected } = grade;
    if (!actual || !expected || actual.columns.length !== expected.columns.length) return grade;
    const all = (query: string): Row[] | null => {
      const open = unlimited(query);
      if (open === null) return null;
      try {
        const result = db.run(open);
        return result && !result.truncated ? result.rows : null;
      } catch {
        return null;
      }
    };
    const wanted = all(exercise.solution!);
    if (!wanted) return grade;
    const mine = all(sql);
    if (mine && sameRows(mine, wanted)) {
      const advice = orderAdvice(sql, exercise.solution!, expected);
      if (advice) return { ...grade, message: advice, ordering: true };
    }
    // The rows are real ones, only not the ones that LIMIT and OFFSET should keep.
    if (limits(exercise.solution!) && !sameRows(actual.rows, expected.rows) && subtract(actual.rows, wanted).length === 0) {
      return { ...grade, message: 'These rows are in the table, but they are not the ones asked for. Which rows LIMIT and OFFSET keep depends on the order: check ORDER BY first (which column comes first, ASC or DESC, and the column used for equal values), then the LIMIT and OFFSET numbers and any WHERE.', ordering: true };
    }
    return grade;
  }

  private gradeScript(exercise: Exercise, db: Database, dataset: Dataset, variant: string | null): Grade {
    if (db.rollbackIfOpen()) return grade_('TRANSACTION_OPEN', 'Your changes were not saved, because the transaction was not finished. End it with COMMIT.');
    return this.database(dataset, variant).use((reference) => {
      split(exercise.solution!).forEach((s) => reference.run(s));
      reference.rollbackIfOpen();
      // The tables the task is about first, then the rest, which must be left as they were.
      const state = exercise.state ?? [];
      for (const table of new Set([...state, ...(state.length ? reference.tableNames() : [])])) {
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
            `\`${table}\` ends up different from expected: ${extra.length} row(s) should not be there and ${lacking.length} ${lacking.length === 1 ? 'is' : 'are'} missing. Below: only the differing rows.`,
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
        if (!used) return grade_('INDEX_NOT_USED', 'The database still cannot use an index for this query. Create an index on the columns in WHERE, and put the column tested with = first.', { actual: plan });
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
    if (actual.rows.length < expected.rows.length && solution.includes('group by') && !code.includes('group by') && /\b(count|sum|avg|min|max|total) ?\(/.test(code)) {
      return wrong('MISSING_GROUP_BY', 'You need one row for each group. Without GROUP BY, all rows become one row.');
    }
    const extra = subtract(actual.rows, expected.rows);
    const lacking = subtract(expected.rows, actual.rows);
    const counts = `You returned ${actual.rows.length} row(s); expected ${expected.rows.length}.`;
    const joins = hasJoin(sql, exercise.solution!);
    const more = actual.rows.length > expected.rows.length;
    if (more && lacking.length === 0 && extra.every((e) => expected.rows.some((r) => sameRow(r, e)))) {
      return wrong('DUPLICATE_ROWS', `${counts} Some rows are repeated: ${joins ? 'you may need DISTINCT, or your join may repeat rows.' : 'perhaps a missing DISTINCT or GROUP BY.'}`);
    }
    if (more) return wrong('EXTRA_ROWS', `${counts} Too many rows: your ${joins ? 'filter or join condition' : 'filter'} lets through rows it should not.`);
    if (actual.rows.length < expected.rows.length) {
      return wrong('MISSING_ROWS', `${counts} Rows are missing: check for a filter that is too strict, ${joins ? 'an INNER JOIN that removes rows with no match, ' : ''}or NULLs.`);
    }
    return wrong('WRONG_VALUES', `Right number of rows, but ${extra.length} of them ${extra.length === 1 ? 'has' : 'have'} different values. Check which columns you select, in which order, and how they are calculated.`);
  }
  if (exercise.ordered && !actual.rows.every((r, i) => sameRow(r, expected.rows[i]))) {
    return wrong('WRONG_ORDER', 'You have the right rows, but in the wrong order. In ORDER BY, check the columns, ASC or DESC, and how equal values are sorted.');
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

/** Where the answer sheet points: the first row of each result that the other one does not match, if any. */
export function firstDifference(actual: QueryResult, expected: QueryResult, ordered: boolean): [number | null, number | null] {
  if (actual.columns.length !== expected.columns.length) return [null, null];
  const a = actual.rows;
  const e = expected.rows;
  if (ordered) {
    let i = 0;
    while (i < a.length && i < e.length && sameRow(a[i], e[i])) i++;
    return [i < a.length ? i : null, i < e.length ? i : null];
  }
  const first = (rows: Row[], others: Row[]) => {
    const [row] = subtract(rows, others);
    return row ? rows.indexOf(row) : null;
  };
  return [first(a, e), first(e, a)];
}
