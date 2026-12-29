/** The answer sheet: the learner's answer beside the right one, used after a wrong check and in the exam review. */
import { answerText, assemble, datasetOf, type Exercise } from '../content';
import type { QueryResult } from '../engine/database';
import { correct, firstDifference, unanswered, type Grade } from '../engine/grader';
import type { Answer } from '../progress/exams';
import { correctAnswer, isPowerBiTask, yourAnswer } from './answers';
import { runner } from './context';
import { codeBlock, dialog, fill, h, resultTable, rich } from './dom';
import { computation } from './solution';

const block = (title: string, ...body: Parameters<typeof h>[2][]) => h('section', { class: 'stack', 'aria-label': title }, h('h3', {}, title), body);
const pair = (mine: HTMLElement | null, right: HTMLElement | null) => h('div', { class: 'compare' }, mine, right);

/** A result with its row count, and the row at [mark] pointed out in words and with a sign. */
function table(title: string, result: QueryResult, mark: number | null) {
  const count = `${result.rows.length} ${result.rows.length === 1 ? 'row' : 'rows'}`;
  return block(title,
    h('p', { class: 'small' }, result.truncated ? `First ${count}` : count),
    resultTable(result, title, Math.max(50, (mark ?? 0) + 1), false, mark),
    mark === null ? null : h('p', { class: 'small strong' }, `Row ${mark + 1} is the first that differs (marked ≠).`));
}

function body(exercise: Exercise, answer: Answer, grade: Grade, expected: QueryResult | null) {
  const explain = h('p', {}, rich(exercise.explain ?? ''));
  const none = h('p', {}, 'No answer');
  if (exercise.type === 'choice') {
    const option = (i: number) => {
      const o = exercise.options![i];
      return o ? [h('p', { class: 'strong' }, rich(o.text)), h('p', {}, rich(o.why))] : none;
    };
    return [pair(block('Your answer', option(answer.choice)), block('Correct answer', option(exercise.options!.findIndex((o) => o.correct)))), explain];
  }
  if (exercise.type === 'build' || exercise.type === 'order') {
    return [
      unanswered(grade) || correct(grade) ? null : h('p', {}, rich(grade.message)),
      pair(block('Your answer', yourAnswer(exercise, answer.text) ?? none), block('Correct answer', correctAnswer(exercise))),
      explain,
    ];
  }
  const mine = exercise.type === 'blank' ? (answer.blanks.some((b) => b.trim()) ? assemble(exercise, answer.blanks) : '') : answer.text;
  const shown = (text: string) => (exercise.type === 'number' ? h('p', {}, text) : codeBlock(text, exercise.type === 'dax'));
  const answers = pair(block('Your answer', mine.trim() ? shown(mine) : h('p', {}, 'No answer')), block('Correct answer', shown(answerText(exercise))));
  const tip = grade.tip ? h('p', {}, rich(`Tip: ${grade.tip}`)) : null;
  if (exercise.type === 'number') {
    return [unanswered(grade) || correct(grade) ? null : h('p', {}, rich(grade.message)), answers, computation(exercise), explain];
  }
  // Without a result there is nothing to compare: the message, such as the database's error, stands in its place.
  const failed = !grade.actual && !unanswered(grade);
  const wanted = grade.expected ?? expected;
  const script = !!exercise.state?.length || !!exercise.planQuery;
  const [a, e] = grade.actual && wanted && !script ? firstDifference(grade.actual, wanted, !!exercise.ordered) : [null, null];
  const changed = grade.code === 'HARDCODED' ? ' on changed data' : '';
  return [
    failed || unanswered(grade) ? null : h('p', {}, rich(grade.message)),
    tip && !failed ? tip : null,
    answers,
    pair(
      failed ? block('Your result', h('p', { class: 'error' }, rich(grade.message)), tip) : grade.actual
        ? table(script && !exercise.planQuery ? 'Rows that should not be there' : `Your result${changed}`, grade.actual, a) : null,
      wanted ? table(script && !exercise.planQuery ? 'Rows that are missing' : `Expected result${changed}`, wanted, e) : null),
    explain,
  ];
}

/** Fills itself: grades [answer] if there is no [grade] yet, and runs the solution for the expected result. */
export function answerSheet(exercise: Exercise, answer: Answer, grade: Grade | null) {
  const el = h('div', { class: 'answer-sheet stack' }, h('p', { role: 'status' }, 'Loading...'));
  const dataset = datasetOf(exercise);
  void (async () => {
    const checked = grade ?? await runner.run({ kind: 'grade', exercise, dataset, answer });
    const query = exercise.type !== 'choice' && exercise.type !== 'number' && !isPowerBiTask(exercise) && !exercise.state?.length && !exercise.planQuery;
    const measure = exercise.type === 'dax' && !checked.expected;
    const expected = query && !checked.expected ? await runner.run({ kind: 'query', dataset, sql: exercise.solution! })
      : measure ? (await runner.run({ kind: 'grade', exercise, dataset, answer: { ...answer, text: exercise.solution! } })).actual ?? null : null;
    fill(el, body(exercise, answer, checked, expected));
  })().catch((e: Error) => fill(el, h('p', { role: 'alert' }, e.message)));
  return el;
}

export function openAnswerSheet(exercise: Exercise, answer: Answer, grade: Grade | null, copy?: { label: string; run(): void }) {
  const { el } = dialog('Answer', (close) => [
    answerSheet(exercise, answer, grade),
    h('div', { class: 'row end dialog-close' },
      copy ? h('button', { class: 'outline', onclick: () => { close(); copy.run(); } }, copy.label) : null,
      h('button', { onclick: close }, 'Close')),
  ]);
  el.classList.add('answers');
  el.scrollTop = 0;
}
