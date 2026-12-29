/** Grading of "build" (pick a value per box) and "order" (put steps in order) exercises. Answers are index lists. */
import type { ChartSpec, Exercise } from '../content';
import type { Grade } from './grader';

export const indices = (text: string): number[] => (text.trim() === '' ? [] : text.split(',').map((x) => (/^-?\d+$/.test(x.trim()) ? Number(x) : -1)));

/** The chart that the choices made so far would draw, or null if they cannot be drawn. */
export function previewSpec(exercise: Exercise, text: string): ChartSpec | null {
  const spec = exercise.preview;
  if (!spec) return null;
  const chosen = indices(text);
  const option = (id: string) => {
    const i = exercise.slots!.findIndex((s) => s.id === id);
    return exercise.slots![i]?.options[chosen[i] ?? -1];
  };
  if (spec.need?.some((id) => option(id)?.sql === undefined)) return null;
  const x = option(spec.x);
  const y = option(spec.y);
  const kind = option(spec.kind)?.chart;
  if (x?.sql === undefined || y?.sql === undefined || !kind) return null;
  return { kind, title: 'Preview', x: x.text, y: y.text, sql: `SELECT ${x.sql}, ${y.sql} FROM ${spec.from} GROUP BY 1 ORDER BY 1` };
}

export function gradeBuild(exercise: Exercise, text: string): Grade {
  const slots = exercise.slots!;
  const chosen = indices(text);
  if (slots.some((s, i) => !s.options[chosen[i] ?? -1])) return { code: 'EMPTY_INPUT', message: 'Choose a value in every box first.' };
  const misses = (answer: number[]) => slots.map((_, i) => i).filter((i) => answer[i] !== chosen[i]);
  const best = exercise.answers!.map(misses).reduce((a, b) => (b.length < a.length ? b : a));
  if (!best.length) return { code: 'CORRECT', message: 'Correct.' };
  const slot = slots[best[0]];
  const more = best.length > 1 ? ` (${best.length} boxes need another choice.)` : '';
  return { code: 'WRONG_SLOT', message: `Change “${slot.label}”. ${slot.options[chosen[best[0]]].why}${more}` };
}

/** The order given in the content, and any other that is as good. */
export const acceptedOrders = (exercise: Exercise) => [exercise.steps!.map((_, i) => i), ...(exercise.orders ?? [])];

export function gradeOrder(exercise: Exercise, text: string): Grade {
  const steps = exercise.steps!;
  const chosen = indices(text);
  if (chosen.length !== steps.length || new Set(chosen.filter((i) => steps[i])).size !== steps.length) {
    return { code: 'EMPTY_INPUT', message: 'Move the steps into order first.' };
  }
  const prefix = (order: number[]) => {
    let n = 0;
    while (n < order.length && order[n] === chosen[n]) n++;
    return n;
  };
  const at = Math.max(...acceptedOrders(exercise).map(prefix));
  if (at === steps.length) return { code: 'CORRECT', message: 'Correct.' };
  const step = steps[chosen[at]];
  return { code: 'WRONG_ORDER', message: `Step ${at + 1} is the first one out of place: “${step.text}” cannot go there yet. ${step.why}` };
}
