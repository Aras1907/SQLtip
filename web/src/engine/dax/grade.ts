/** Grades a measure by the matrix it gives, against the reference solution's, never by its text. */
import type { Exercise } from '../../content';
import type { QueryResult } from '../database';
import type { Grade } from '../grader';
import { DaxError } from './errors';
import { daxTokens } from './lexer';
import { evaluate, formatDax, type Matrix } from './matrix';
import { isDay, type Model, type Scalar } from './model';

/** The measure without comments; with [blankStrings], also without the insides of texts and in lower case. */
export function daxCode(source: string, blankStrings: boolean): string {
  const code = daxTokens(source)
    .filter((t) => t.kind !== 'comment')
    .map((t) => (blankStrings && t.kind === 'string' ? '""' : t.text))
    .join('')
    .replace(/\s+/g, ' ')
    .trim();
  return blankStrings ? code.toLowerCase() : code;
}

const sameValue = (a: Scalar, b: Scalar): boolean => {
  if (typeof a === 'number' && typeof b === 'number') {
    return Object.is(a, b) || a === b || Math.abs(a - b) <= 1e-6 * Math.max(1, Math.abs(a), Math.abs(b));
  }
  if (isDay(a) || isDay(b)) return isDay(a) && isDay(b) && a.day === b.day;
  return a === b;
};

const sameRows = (a: Matrix, b: Matrix) => a.rows.length === b.rows.length && a.rows.every((r, i) => r.label === b.rows[i].label && sameValue(r.value, b.rows[i].value));

export function matrixTable(exercise: Exercise, matrix: Matrix, name: string): QueryResult {
  const row = (cells: string[]) => ({ v: cells, t: cells });
  const column = exercise.rows ? exercise.rows.slice(exercise.rows.indexOf('[') + 1, -1) : '';
  const rows = matrix.rows.map((r) => row([r.label, formatDax(r.value)]));
  rows.push(row(exercise.rows ? ['Total', formatDax(matrix.total)] : [formatDax(matrix.total)]));
  return { columns: exercise.rows ? [column, name] : [name], rows, truncated: false };
}

const measureName = (source: string) => /^\s*([^=()[\]'"<>]+?)\s*:?=/.exec(source)?.[1] ?? 'Your measure';

export function daxTip(exercise: Exercise, source: string): string | undefined {
  const code = daxCode(source, false);
  return exercise.mistakes?.find((m) => new RegExp(m.pattern, 'i').test(code))?.feedback;
}

/** [models] is the sample data first, then each variant. */
export function gradeDax(exercise: Exercise, source: string, models: Model[]): Grade {
  if (!daxTokens(source).some((t) => t.kind !== 'space' && t.kind !== 'comment')) return { code: 'EMPTY_INPUT', message: 'Write a measure first.' };
  const visual = { rows: exercise.rows, filters: exercise.filters };
  const run = (model: Model, text: string) => evaluate(model, text, visual, exercise.measures);
  const name = measureName(exercise.solution!);
  const compareOn = (model: Model): Grade => {
    const actual = run(model, source);
    const expected = run(model, exercise.solution!);
    const tables = { actual: matrixTable(exercise, actual, name), expected: matrixTable(exercise, expected, name) };
    const grade = (code: Grade['code'], message: string): Grade => ({ code, message, ...tables });
    const rowsRight = sameRows(actual, expected);
    const totalRight = sameValue(actual.total, expected.total);
    const need = exercise.require;
    const code = daxCode(source, true);
    const missing = !!need && !new RegExp(need.pattern, 'i').test(code);
    const slashed = missing && need.pattern.includes('divide') && code.includes('/');
    const divide = 'Use `DIVIDE` here. With `/`, a zero or BLANK denominator gives Infinity or NaN instead of BLANK.';
    if (rowsRight && totalRight) {
      if (slashed) return grade('NEEDS_DIVIDE', `The numbers are right on this data. ${divide}`);
      return missing ? grade('MISSING_TECHNIQUE', `The result is right. ${need.message}`) : grade('CORRECT', 'Correct.');
    }
    if (slashed && [...actual.rows.map((r) => r.value), actual.total].some((v) => typeof v === 'number' && !Number.isFinite(v))) return grade('NEEDS_DIVIDE', divide);
    if (!exercise.rows) return grade('WRONG_VALUES', 'That is not the expected value. Check what you aggregate and which filters apply.');
    if (actual.rows.length > 1 && actual.rows.every((r) => sameValue(r.value, actual.rows[0].value))
      && !expected.rows.every((r) => sameValue(r.value, expected.rows[0]?.value ?? null))) {
      return grade('SAME_ON_EVERY_ROW', 'Every row shows the same value, so the row does not filter your calculation. Look for `ALL`, `REMOVEFILTERS` or a `CALCULATE` filter on the row\'s column, and check that the row filter can reach the table you calculate on.');
    }
    const labels = new Set(actual.rows.map((r) => r.label));
    const wanted = new Set(expected.rows.map((r) => r.label));
    const lacking = expected.rows.filter((r) => !labels.has(r.label)).length;
    const extra = actual.rows.filter((r) => !wanted.has(r.label)).length;
    if (lacking) return grade('MISSING_ROWS', `${lacking} row(s) are missing: your measure is BLANK where it should have a value. A filter is probably too narrow, or looks at the wrong period.`);
    if (extra) return grade('EXTRA_ROWS', `${extra} row(s) should not be there: your measure has a value where it should be BLANK.`);
    if (totalRight) return grade('WRONG_ROWS', 'The total is right, but the rows are not. Look at what the filter of a single row does to your calculation.');
    if (rowsRight) return grade('WRONG_TOTAL', 'The rows are right, but the total is not. A total is not the sum of the rows: it is your measure worked out again without the row filter.');
    return grade('WRONG_VALUES', 'The values are not the expected ones. Compare one row with the expected result, then check what you aggregate and which filters apply.');
  };
  try {
    const base = compareOn(models[0]);
    if (base.code !== 'CORRECT') return { ...base, tip: daxTip(exercise, source) };
    for (const model of models.slice(1)) {
      let other: Grade;
      try {
        other = compareOn(model);
      } catch (e) {
        if (!(e instanceof DaxError)) throw e;
        other = { code: e.code, message: e.message };
      }
      if (other.code !== 'CORRECT') {
        return {
          code: 'HARDCODED',
          message: 'Right on the sample data, but wrong when the rows change. Do not hard-code values you read from the tables; let the measure work them out.',
          tip: daxTip(exercise, source) ?? other.message, actual: other.actual, expected: other.expected,
        };
      }
    }
    return base;
  } catch (e) {
    if (!(e instanceof DaxError)) throw e;
    return { code: e.code, message: e.message, tip: daxTip(exercise, source) };
  }
}
