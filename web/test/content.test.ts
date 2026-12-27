/** Every exercise and exam question in content/ against the browser's SQLite build. */
import { describe, expect, it } from 'vitest';
import { datasetOf, datasets, exams, units, type Exercise } from '../src/content';
import { Database } from '../src/engine/database';
import { gradeChoice, Grader } from '../src/engine/grader';
import { codeOnly, split } from '../src/engine/sql';
import { sqlite } from './sqlite';

const grader = new Grader(sqlite, datasets);
const all = [...units.flatMap((u) => u.exercises), ...exams.flatMap((e) => e.questions)];
const sqlTasks = all.filter((e) => e.type !== 'choice');
const variants = (e: Exercise) => [null, ...(datasetOf(e).variants ?? []).map((v) => v.id)];
const open = (e: Exercise, variant: string | null = null) => new Database(sqlite, datasetOf(e), variant);

describe('content', () => {
  it('loads', () => {
    expect(units).toHaveLength(12);
    expect(units.every((u) => u.exercises.length >= 5)).toBe(true);
    expect(exams.map((e) => e.id)).toEqual(['bronze', 'silver', 'gold', 'pro']);
  });

  it('accepts every reference solution on every variant', () => {
    const failures = sqlTasks.flatMap((e) => {
      // Grader.grade already repeats a correct answer on each variant (HARDCODED otherwise).
      const g = e.type === 'blank' ? grader.gradeBlanks(e, e.blanks!) : grader.grade(e, e.solution!);
      return g.code === 'CORRECT' ? [] : [`${e.id}: ${g.code} ${g.message} ${g.tip ?? ''}`];
    });
    expect(failures).toEqual([]);
  });

  it('runs every solution on every variant with stable ordered results', () => {
    const failures = sqlTasks.flatMap((e) =>
      variants(e).flatMap((v) =>
        open(e, v).use((db) => {
          const run = () => split(e.solution!).map((s) => db.run(s)).at(-1);
          const first = run();
          if (e.state?.length || e.planQuery) return [];
          if (!first!.rows.length && !e.allowEmpty) return [`${e.id}: empty on ${v}`];
          if (!e.ordered) return [];
          db.run('PRAGMA reverse_unordered_selects = ON');
          const same = JSON.stringify(run()!.rows.map((r) => r.t)) === JSON.stringify(first!.rows.map((r) => r.t));
          return same && codeOnly(e.solution!).includes('order by') ? [] : [`${e.id}: unstable order on ${v}`];
        }),
      ),
    );
    expect(failures).toEqual([]);
  });

  it('rejects every broken starter', () => {
    expect(all.filter((e) => e.type === 'fix' && grader.grade(e, e.starter!).code === 'CORRECT').map((e) => e.id)).toEqual([]);
  });

  it('matches multiple-choice answers to the database', () => {
    const failures = all.filter((e) => e.type === 'choice').flatMap((e) => {
      const right = e.options!.map((o, i) => [o, i] as const).filter(([o]) => o.correct);
      if (right.length !== 1 || gradeChoice(e, right[0][1]).code !== 'CORRECT') return [`${e.id}: options`];
      if (!e.verify) return [];
      const result = open(e).use((db) => db.run(e.sql!)!);
      const real = e.verify === 'rowCount' ? String(result.rows.length) : result.rows.map((r) => r.t.join(', ')).join('; ');
      return real === right[0][0].text ? [] : [`${e.id}: says ${right[0][0].text}, database says ${real}`];
    });
    expect(failures).toEqual([]);
  });

  it('runs the concept card examples and compiles the patterns', () => {
    for (const u of units) new Database(sqlite, datasets.get('shop')!).use((db) => split(u.card.example).forEach((s) => db.run(s)));
    for (const e of all) {
      e.mistakes?.forEach((m) => new RegExp(m.pattern, 'i'));
      if (e.require) new RegExp(e.require.pattern, 'i');
    }
  });
});

describe('limits', () => {
  const db = () => new Database(sqlite, datasets.get('shop')!);
  const endless = 'WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n) ';

  it('stops a runaway query and stays usable', () => {
    db().use((d) => {
      expect(() => d.run(endless + 'SELECT count(*) FROM n', 300)).toThrow('too long');
      expect(d.run('SELECT * FROM products')!.rows).toHaveLength(9);
    });
  });

  it('caps rows', () => {
    const r = db().use((d) => d.run(endless + 'SELECT i FROM n')!);
    expect([r.rows.length, r.truncated]).toEqual([500, true]);
  });

  it('refuses files, huge values and memory bombs', () => {
    db().use((d) => {
      expect(() => d.run("ATTACH DATABASE ':memory:' AS x")).toThrow();
      expect(() => d.run('SELECT length(zeroblob(1000000000))')).toThrow();
      d.run('PRAGMA hard_heap_limit = 999999999999');
      expect(d.run('PRAGMA hard_heap_limit')!.rows[0].v[0]).toBe(134217728);
      expect(() => d.run(endless + 'SELECT zeroblob(90000) || i FROM n ORDER BY random()', 5000)).toThrow();
      expect(d.run('SELECT * FROM products')!.rows).toHaveLength(9);
    });
  });

  it('keeps reals and integers apart for display', () => {
    db().use((d) => expect(d.run('SELECT 2.0, 2, NULL, 0.1+0.2')!.rows[0].t).toEqual(['2.0', '2', 'NULL', '0.3']));
  });
});
