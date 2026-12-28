/** content/grading-cases.json is shared with every platform that grades this course. */
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { datasets, exercise, type ChartSpec, type Exercise } from '../src/content';
import { buildChart } from '../src/engine/charts';
import { Database } from '../src/engine/database';
import { formatNumber } from '../src/engine/numbers';
import { codes, gradeChoice, Grader } from '../src/engine/grader';
import { sqlite } from './sqlite';

interface Case {
  id: string; exercise?: string; inline?: Exercise; sql?: string; text?: string; blanks?: string[]; choice?: number; code: string; includes?: string; excludes?: string;
}
interface ChartCase { id: string; dataset: string; chart: ChartSpec; yTicks: number[]; description: string }
const file = JSON.parse(readFileSync(new URL('../../content/grading-cases.json', import.meta.url), 'utf8'));
const cases: Case[] = file.cases;
const grader = new Grader(sqlite, datasets);

describe('shared grading cases', () => {
  it.each(cases)('$id', (c) => {
    const e = c.inline ?? exercise(c.exercise!)!;
    const g = e.type === 'choice' ? gradeChoice(e, c.choice!) : c.blanks ? grader.gradeBlanks(e, c.blanks) : grader.grade(e, c.text ?? c.sql!);
    expect(g.code, g.message).toBe(c.code);
    if (c.includes) expect(g.message).toContain(c.includes);
    if (c.excludes) expect(g.message).not.toContain(c.excludes);
  });

  it('cover every code', () => expect(new Set(cases.map((c) => c.code))).toEqual(new Set(codes)));
});

describe('shared chart cases', () => {
  it.each(file.charts as ChartCase[])('$id', (c) => {
    const result = new Database(sqlite, datasets.get(c.dataset)!).use((db) => db.run(c.chart.sql)!);
    const built = buildChart(c.chart, result);
    expect(built.yTicks.map(formatNumber)).toEqual(c.yTicks.map(formatNumber));
    expect(built.description).toBe(c.description);
  });
});
