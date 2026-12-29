/** content/dax-cases.json is shared with the Android app. Expected values come from SQL or hand calculation, never from the interpreter. */
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { datasets, type Dataset } from '../src/content';
import { Database } from '../src/engine/database';
import { DaxError } from '../src/engine/dax/errors';
import { evaluate, type MeasureSource, type VisualFilter } from '../src/engine/dax/matrix';
import { daxModel } from '../src/engine/dax/load';
import { isDay, type Scalar } from '../src/engine/dax/model';
import { sqlite } from './sqlite';

interface Case {
  id: string; dataset?: string; dax: string; rows?: string; filters?: VisualFilter[]; measures?: MeasureSource[];
  sql?: string; totalSql?: string; expect?: { rows: [string | number, unknown][]; total: unknown }; error?: string; includes?: string;
}
const file = JSON.parse(readFileSync(new URL('../../content/dax-cases.json', import.meta.url), 'utf8'));
const cases: Case[] = file.cases;
const own = new Map<string, Dataset>([...datasets, ...(file.datasets as Dataset[]).map((d) => [d.id, d] as const)]);
const dataset = (c: Case) => own.get(c.dataset ?? 'retail')!;

const same = (actual: Scalar, expected: unknown) => {
  if (expected === 'Infinity') return expect(actual).toBe(Infinity);
  if (typeof expected === 'number' && typeof actual === 'number') return expect(Math.abs(actual - expected)).toBeLessThanOrEqual(1e-6 * Math.max(1, Math.abs(expected)));
  // SQL has no booleans.
  expect(isDay(actual) ? actual.day : actual).toBe(expected);
};

describe('shared DAX cases', () => {
  it('are many enough', () => {
    expect(cases.length).toBeGreaterThanOrEqual(80);
    expect(new Set(cases.map((c) => c.id)).size).toBe(cases.length);
  });

  it.each(cases)('$id', (c) => {
    const model = new Database(sqlite, dataset(c)).use((db) => daxModel(db, dataset(c)));
    const run = () => evaluate(model, c.dax, { rows: c.rows, filters: c.filters }, c.measures);
    if (c.error) {
      try {
        run();
        throw new Error('no error');
      } catch (e) {
        expect(e).toBeInstanceOf(DaxError);
        expect((e as DaxError).code, (e as Error).message).toBe(c.error);
        if (c.includes) expect((e as Error).message).toContain(c.includes);
      }
      return;
    }
    const result = run();
    expect(result.rows.map((r) => r.label)).toEqual(c.expect!.rows.map((r) => String(r[0])));
    result.rows.forEach((r, i) => same(r.value, c.expect!.rows[i][1]));
    same(result.total, c.expect!.total);
  });

  it('expects what SQL says about the same data', () => {
    for (const c of cases) {
      new Database(sqlite, dataset(c)).use((db) => {
        if (c.sql) expect(db.run(c.sql)!.rows.filter((r) => r.v[1] !== null).map((r) => [r.v[0], r.v[1]]), c.id).toEqual(c.expect!.rows);
        if (c.totalSql) expect(db.run(c.totalSql)!.rows[0].v[0], c.id).toEqual(c.expect!.total);
      });
    }
  });
});
