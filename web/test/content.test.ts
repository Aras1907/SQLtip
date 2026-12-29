/** Every exercise and exam question in content/ against the browser's SQLite build. */
import { describe, expect, it } from 'vitest';
import { answerText, datasetOf, datasets, exams, examsOf, units, unitsOf, type Exercise } from '../src/content';
import { Database } from '../src/engine/database';
import { DEFAULT_TOLERANCE, gradeChoice, Grader } from '../src/engine/grader';
import { codeOnly, split } from '../src/engine/sql';
import { parseMeasure } from '../src/engine/dax/parser';
import { acceptedOrders, previewSpec } from '../src/engine/steps';
import { sqlite } from './sqlite';

const grader = new Grader(sqlite, datasets);
const all = [...units.flatMap((u) => u.exercises), ...exams.flatMap((e) => e.questions)];
const sqlTasks = all.filter((e) => ['write', 'fix', 'blank'].includes(e.type));
const daxTasks = all.filter((e) => e.type === 'dax');
const builds = all.filter((e) => e.type === 'build');
const orders = all.filter((e) => e.type === 'order');
const picks = (answer: number[]) => answer.join(',');
const product = (slots: number[]): number[][] => slots.reduce<number[][]>((all, n) => all.flatMap((a) => Array.from({ length: n }, (_, i) => [...a, i])), [[]]);
const numbers = all.filter((e) => e.type === 'number');
const query = (e: Exercise, sql: string) => new Database(sqlite, datasetOf(e)).use((db) => db.run(sql)!);
const variants = (e: Exercise) => [null, ...(datasetOf(e).variants ?? []).map((v) => v.id)];
const open = (e: Exercise, variant: string | null = null) => new Database(sqlite, datasetOf(e), variant);

describe('content', () => {
  it('loads', () => {
    const ids = (prefix: string) => Array.from({ length: 12 }, (_, i) => `${prefix}${String(i + 1).padStart(2, '0')}`);
    expect(unitsOf('sql').map((u) => u.id)).toEqual(ids('u'));
    expect(unitsOf('analyst').map((u) => u.id)).toEqual(ids('a'));
    expect(unitsOf('powerbi').map((u) => u.id)).toEqual(ids('b'));
    expect(units).toHaveLength(36);
    expect(examsOf('powerbi').map((e) => e.id)).toEqual(['bi-1', 'bi-2', 'bi-pro']);
    expect(units.every((u) => u.exercises.length >= 5)).toBe(true);
    expect(examsOf('sql').map((e) => e.id)).toEqual(['bronze', 'silver', 'gold', 'pro']);
    expect(examsOf('analyst').map((e) => e.id)).toEqual(['analyst-1', 'analyst-2', 'analyst-pro']);
  });

  it('matches number answers to the database, and no trap overlaps the answer', () => {
    const failures = numbers.flatMap((e) => {
      const tolerance = e.tolerance ?? DEFAULT_TOLERANCE;
      const rows = query(e, e.solution!).rows;
      if (rows.length !== 1 || rows[0].v.length !== 1) return [`${e.id}: the solution must give one number`];
      if (Math.abs(Number(rows[0].v[0]) - e.answer!) > tolerance + 1e-9) return [`${e.id}: says ${e.answer}, database says ${rows[0].v[0]}`];
      const shown = answerText(e).replace(e.unit && e.unit !== '%' ? ` ${e.unit}` : '', '');
      if (grader.grade(e, shown).code !== 'CORRECT') return [`${e.id}: the shown answer is not accepted`];
      return (e.traps ?? []).filter((t) => !t.feedback || Math.abs(t.value - e.answer!) <= tolerance + (t.tolerance ?? tolerance)).map((t) => `${e.id}: trap ${t.value}`);
    });
    expect(failures).toEqual([]);
  });

  it('gives every chart and data table something sane to show', () => {
    const failures = all.flatMap((e) => {
      if (e.data) {
        const n = query(e, e.data).rows.length;
        if (n < 1 || n > 40) return [`${e.id}: data table size ${n}`];
      }
      const chart = e.chart;
      if (!chart) return [];
      if (e.type !== 'choice' && e.type !== 'number') return [`${e.id}: charts belong to choice and number`];
      const { columns, rows } = query(e, chart.sql);
      const limit = chart.kind === 'bar' ? 6 : 80;
      if (columns.length !== 2 || rows.length < 2 || rows.length > limit) return [`${e.id}: chart shape ${rows.length}`];
      const bad = rows.some((r) => typeof r.v[1] !== 'number' || (chart.kind === 'scatter' && typeof r.v[0] !== 'number') || (chart.yMin !== undefined && (r.v[1] as number) < chart.yMin));
      return bad ? [`${e.id}: chart values`] : [];
    });
    expect(failures).toEqual([]);
  });

  it('accepts every reference solution on every variant', () => {
    const failures = sqlTasks.flatMap((e) => {
      // Grader.grade already repeats a correct answer on each variant (HARDCODED otherwise).
      const g = e.type === 'blank' ? grader.gradeBlanks(e, e.blanks!) : grader.grade(e, e.solution!);
      return g.code === 'CORRECT' ? [] : [`${e.id}: ${g.code} ${g.message} ${g.tip ?? ''}`];
    });
    expect(failures).toEqual([]);
  }, 30_000);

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

  it('accepts every DAX solution on every variant and rejects every DAX starter', () => {
    const failures = daxTasks.flatMap((e) => {
      const g = grader.grade(e, e.solution!);
      if (g.code !== 'CORRECT') return [`${e.id}: ${g.code} ${g.message} ${g.tip ?? ''}`];
      return e.starter && grader.grade(e, e.starter).code === 'CORRECT' ? [`${e.id}: the starter passes`] : [];
    });
    expect(failures).toEqual([]);
  }, 120_000);

  it('grades every combination of every build task, with a reason for each wrong option', () => {
    const failures = builds.flatMap((e) => {
      const accepted = new Set(e.answers!.map(picks));
      const out: string[] = [];
      if (e.slots!.length < 2 || e.slots!.length > 5) out.push(`${e.id}: ${e.slots!.length} slots`);
      e.slots!.forEach((slot, i) => {
        if (slot.options.length < 2 || new Set(slot.options.map((o) => o.text)).size !== slot.options.length) out.push(`${e.id}: options of ${slot.id}`);
        slot.options.forEach((o) => {
          if (!o.why) out.push(`${e.id}: ${o.text} has no why`);
        });
      });
      for (const a of product(e.slots!.map((s) => s.options.length))) {
        const code = grader.grade(e, picks(a)).code;
        if (code !== (accepted.has(picks(a)) ? 'CORRECT' : 'WRONG_SLOT')) out.push(`${e.id}: ${picks(a)} gives ${code}`);
        const spec = e.preview ? previewSpec(e, picks(a)) : null;
        if (spec) query(e, spec.sql);
      }
      if (e.preview && !e.answers!.every((a) => previewSpec(e, picks(a)))) out.push(`${e.id}: a right answer draws nothing`);
      return out;
    });
    expect(failures).toEqual([]);
  }, 60_000);

  it('gives every order task reachable steps and a start that is not an answer', () => {
    const failures = orders.flatMap((e) => {
      const n = e.steps!.length;
      const right = acceptedOrders(e);
      const out: string[] = [];
      if (e.steps!.some((s) => !s.why || !s.text)) out.push(`${e.id}: a step has no why`);
      if (right.some((o) => [...o].sort((a, b) => a - b).join() !== Array.from({ length: n }, (_, i) => i).join())) out.push(`${e.id}: an order misses a step`);
      if (right.some((o) => grader.grade(e, picks(o)).code !== 'CORRECT')) out.push(`${e.id}: an order is refused`);
      if (grader.grade(e, picks(e.start!)).code !== 'WRONG_ORDER') out.push(`${e.id}: start`);
      return out;
    });
    expect(failures).toEqual([]);
  });

  it('shows every exercise type in Power BI, mostly DAX where planned', () => {
    const bi = unitsOf('powerbi');
    expect(bi.flatMap((u) => u.exercises).filter((e) => e.type === 'dax').length).toBeGreaterThanOrEqual(28);
    const questions = examsOf('powerbi').flatMap((e) => e.questions);
    expect(questions.filter((e) => e.type === 'dax').length / questions.length).toBeGreaterThanOrEqual(0.4);
    expect(examsOf('powerbi').every((e) => e.passPercent === 80)).toBe(true);
    for (const u of bi) {
      expect(u.tryIt!.length, u.id).toBeGreaterThanOrEqual(3);
      expect(u.tryIt!.length, u.id).toBeLessThanOrEqual(6);
      expect(u.exercises.length, u.id).toBeLessThanOrEqual(6);
    }
  });

  it('runs the concept card examples and compiles the patterns', () => {
    for (const u of units.filter((u) => u.track === 'powerbi')) if (u.card.example) parseMeasure(u.card.example);
    for (const u of units.filter((u) => u.track !== 'powerbi')) new Database(sqlite, datasets.get(u.track === 'analyst' ? 'product' : 'shop')!).use((db) => split(u.card.example!).forEach((s) => db.run(s)));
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
