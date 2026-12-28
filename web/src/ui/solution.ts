import type { Exercise } from '../content';
import { codeBlock, h, rich } from './dom';

/** An answer as it is shown in solutions and reviews: SQL as code, everything else as text. */
export const answered = (exercise: Exercise, text: string) =>
  exercise.type === 'choice' || exercise.type === 'number' ? h('p', {}, rich(text)) : codeBlock(text);

/** One way to get a number answer from the data. */
export const computation = (exercise: Exercise) =>
  exercise.type === 'number' && exercise.solution ? [h('h3', {}, 'One way to compute it'), codeBlock(exercise.solution)] : null;
