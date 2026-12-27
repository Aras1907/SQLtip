/** content/grading-cases.json is shared with every platform that grades this course. */
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { datasets, exercise, type Exercise } from '../src/content';
import { codes, gradeChoice, Grader } from '../src/engine/grader';
import { sqlite } from './sqlite';

interface Case {
  id: string; exercise?: string; inline?: Exercise; sql?: string; blanks?: string[]; choice?: number; code: string; includes?: string; excludes?: string;
}
const cases: Case[] = JSON.parse(readFileSync(new URL('../../content/grading-cases.json', import.meta.url), 'utf8')).cases;
const grader = new Grader(sqlite, datasets);

describe('shared grading cases', () => {
  it.each(cases)('$id', (c) => {
    const e = c.inline ?? exercise(c.exercise!)!;
    const g = e.type === 'choice' ? gradeChoice(e, c.choice!) : c.blanks ? grader.gradeBlanks(e, c.blanks) : grader.grade(e, c.sql!);
    expect(g.code, g.message).toBe(c.code);
    if (c.includes) expect(g.message).toContain(c.includes);
    if (c.excludes) expect(g.message).not.toContain(c.excludes);
  });

  it('cover every code', () => expect(new Set(cases.map((c) => c.code))).toEqual(new Set(codes)));
});
