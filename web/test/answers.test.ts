/** content/answer-cases.json: other right answers and plausible wrong ones for every SQL task, shared with the app. */
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { datasets, exams, exercise, unitsOf } from '../src/content';
import { Grader } from '../src/engine/grader';
import { sqlite } from './sqlite';

/** A query, or the fills of a "blank" exercise. */
type Answer = string | string[];
interface Entry { exercise: string; right: Answer[]; wrong: Answer[] }
const entries: Entry[] = JSON.parse(readFileSync(new URL('../../content/answer-cases.json', import.meta.url), 'utf8')).exercises;
const grader = new Grader(sqlite, datasets);

describe('shared answer cases', () => {
  it.each(entries)('$exercise', ({ exercise: id, right, wrong }) => {
    const e = exercise(id)!;
    const grade = (a: Answer) => (Array.isArray(a) ? grader.gradeBlanks(e, a) : grader.grade(e, a));
    const rejected = right.flatMap((a) => {
      const g = grade(a);
      return g.code === 'CORRECT' ? [] : [`rejected (${g.code}): ${a}`];
    });
    const accepted = wrong.filter((a) => grade(a).code === 'CORRECT').map((a) => `accepted: ${a}`);
    expect([...rejected, ...accepted]).toEqual([]);
  }, 30_000);

  it('cover every SQL task of the SQL course', () => {
    const tasks = [...unitsOf('sql').flatMap((u) => u.exercises), ...exams.filter((e) => (e.track ?? 'sql') === 'sql').flatMap((e) => e.questions)]
      .filter((e) => e.type !== 'choice' && e.type !== 'number');
    expect(entries.map((e) => e.exercise).sort()).toEqual(tasks.map((e) => e.id).sort());
  });
});
