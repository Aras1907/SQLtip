/**
 * How an answer to a "dax", "build" or "order" question is shown. Small and on their own, so that the
 * solution, the exam review and any other answer view can use them.
 */
import { answerText, describe, type Exercise } from '../content';
import { codeBlock, h, rich } from './dom';

export const isPowerBiTask = (exercise: Exercise) => ['dax', 'build', 'order'].includes(exercise.type);

/** The steps of an order task carry their own numbers, so they get no bullets. */
const lines = (exercise: Exercise, text: string) => h('ul', { class: exercise.type === 'order' ? 'answer numbered' : 'answer' }, text.split('\n').map((line) => h('li', {}, rich(line))));

/** The learner's answer ([text] as it is stored), or null if there is none. */
export function yourAnswer(exercise: Exercise, text: string) {
  if (!text.trim()) return null;
  return exercise.type === 'dax' ? codeBlock(text, true) : lines(exercise, describe(exercise, text).join('\n'));
}

export function correctAnswer(exercise: Exercise) {
  return exercise.type === 'dax' ? codeBlock(answerText(exercise), true) : lines(exercise, answerText(exercise));
}
