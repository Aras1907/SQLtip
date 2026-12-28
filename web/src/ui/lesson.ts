import { answerText, datasetOf, type Exercise, type Unit } from '../content';
import { correct, unanswered, type Grade } from '../engine/grader';
import { get, has } from '../progress/progress';
import * as rules from '../progress/rules';
import { failures, feedback, now, repository, revealedInReview, runner, shown, today, type View } from './context';
import { codeBlock, fill, h, icon, resultTable, rich } from './dom';
import { stars } from './home';
import { question, schemaButton } from './question';
import { answered, computation } from './solution';

export function feedbackBox(exercise: Exercise, grade: Grade) {
  const good = correct(grade);
  return h('div', { class: `feedback ${good ? 'good' : 'bad'}`, 'data-code': grade.code },
    // Icon and words, so the outcome never depends on colour.
    h('p', { class: 'verdict' }, icon(good ? 'check' : 'warn'), good ? 'Correct' : 'Not quite'),
    !(good && grade.message === 'Correct.') && h('p', {}, rich(grade.message)),
    grade.tip ? h('p', {}, rich(`Tip: ${grade.tip}`)) : null,
    good && exercise.explain ? h('p', {}, rich(exercise.explain)) : null,
    grade.actual ? resultTable(grade.actual, 'Your result', good ? 8 : 12) : null,
    !good && grade.expected ? resultTable(grade.expected, 'Expected', 12) : null);
}

export function unitView(unit: Unit): View {
  const firstOpen = unit.exercises.findIndex((e) => !has(repository.progress.solved, e.id));
  return exercisePages(unit, unit.exercises, Math.max(0, firstOpen), false);
}

export const reviewView = (ids: Exercise[]): View => exercisePages(null, ids, 0, true);

function exercisePages(unit: Unit | null, list: Exercise[], start: number, review: boolean): View {
  let index = start;
  let cardOpen: boolean | null = null;
  let page: ReturnType<typeof exercisePage>;
  const el = h('div');
  const view: View = {
    title: '',
    el,
    update: () => page.refresh(),
  };
  const go = (next: number) => {
    index = next;
    open();
    el.querySelector<HTMLElement>('.prompt')?.scrollIntoView({ block: 'center' });
  };
  const open = () => {
    const exercise = list[index];
    cardOpen ??= !has(repository.progress.solved, exercise.id);
    view.title = `${index + 1}/${list.length} · ${unit?.title ?? 'Daily review'}`;
    page = exercisePage({
      unit, exercise, review, index, total: list.length, go,
      cardOpen: () => cardOpen!,
      toggleCard: () => { cardOpen = !cardOpen; },
    });
    fill(el, page.el);
    const title = document.querySelector('#title');
    if (title) title.textContent = view.title;
  };
  open();
  return view;
}

function exercisePage(o: {
  unit: Unit | null; exercise: Exercise; review: boolean; index: number; total: number; go(i: number): void;
  cardOpen(): boolean; toggleCard(): void;
}) {
  const { unit, exercise, review, index, total } = o;
  const key = `${review ? 'review' : 'unit'}:${exercise.id}`;
  let busy = false;
  const input = question(key, exercise, { run: () => void check() });
  const bar = h('progress', { max: total, value: 0, 'aria-label': 'Unit progress' });
  const card = h('div', { class: 'card' });
  const solvedNote = h('p', { class: 'small strong' }, 'Solved. Practising again earns no XP.');
  const actions = h('div', { class: 'row' });
  const help = h('div', { class: 'stack' });
  const live = h('div', { role: 'status' });
  const nav = h('div', { class: 'row' });
  const done = h('div');

  function drawCard() {
    if (!unit) return;
    fill(card,
      h('button', { class: 'quiet', 'aria-expanded': String(o.cardOpen()), onclick: () => { o.toggleCard(); drawCard(); card.querySelector('button')!.focus(); } },
        o.cardOpen() ? 'Hide concept' : 'Show concept'),
      o.cardOpen() && [h('p', {}, rich(unit.card.text)), codeBlock(unit.card.example), unit.card.note ? h('p', { class: 'small' }, rich(unit.card.note)) : null]);
  }

  function refresh() {
    const p = repository.progress;
    const solved = has(p.solved, exercise.id);
    const tries = get(p.tries, exercise.id);
    const grade = feedback.get(key);
    bar.value = review ? index : unit!.exercises.filter((e) => has(p.solved, e.id)).length;
    solvedNote.hidden = !solved || review;
    const failed = Math.max(tries?.wrong ?? 0, failures.get(key) ?? 0);

    fill(actions,
      h('button', { id: 'check', disabled: busy, onclick: () => void check() }, busy ? 'Checking...' : 'Check'),
      exercise.hint && !shown.hint.has(key) ? h('button', {
        class: 'outline',
        onclick: () => {
          shown.hint.add(key);
          if (!review && !has(repository.progress.solved, exercise.id)) repository.update((x) => rules.recordHint(x, exercise.id, now()));
          refresh();
        },
      }, solved || review ? 'Hint' : `Hint (-${rules.HINT_COST} XP)`) : null,
      !shown.solution.has(key) && (failed >= rules.REVEAL_AFTER || tries?.revealed) ? h('button', {
        class: 'outline',
        onclick: () => {
          shown.solution.add(key);
          if (review) revealedInReview.add(key);
          else if (!has(repository.progress.solved, exercise.id)) repository.update((x) => rules.recordReveal(x, exercise.id, now()));
          refresh();
        },
      }, 'Show solution (no XP)') : null,
      schemaButton(exercise));

    fill(help,
      shown.hint.has(key) ? h('p', {}, rich(`Hint: ${exercise.hint}`)) : null,
      shown.solution.has(key) ? [
        h('h3', {}, 'Solution'),
        answered(exercise, answerText(exercise)),
        computation(exercise),
        h('p', {}, rich(exercise.explain ?? '')),
        input.editor ? h('button', { class: 'quiet', onclick: () => input.editor!.set(exercise.solution!) }, 'Copy into editor') : null,
      ] : null);

    if (live.dataset.code !== (grade ? `${grade.code}:${grade.message}` : '')) {
      live.dataset.code = grade ? `${grade.code}:${grade.message}` : '';
      fill(live, grade ? feedbackBox(exercise, grade) : null);
    }

    const passed = (grade && correct(grade)) || (solved && !review);
    fill(nav,
      !review && index > 0 ? h('button', { class: 'quiet', onclick: () => o.go(index - 1) }, 'Previous') : null,
      index < total - 1
        ? h('button', { class: passed ? '' : 'quiet', onclick: () => o.go(index + 1) }, passed ? 'Next' : 'Skip')
        : passed ? h('a', { class: 'button', href: '#/' }, 'Finish') : null);

    fill(done, unit && rules.complete(p, unit) && grade && correct(grade)
      ? h('div', { class: 'card' }, h('p', { class: 'strong' }, 'Unit complete'), stars(rules.stars(p, unit)))
      : null);
  }

  async function check() {
    if (busy) return;
    busy = true;
    live.dataset.code = '-';
    feedback.delete(key);
    refresh();
    let grade: Grade;
    try {
      grade = await runner.run({ kind: 'grade', exercise, dataset: datasetOf(exercise), answer: input.answer() });
    } catch (e) {
      grade = { code: 'SQL_ERROR', message: (e as Error).message };
    }
    busy = false;
    feedback.set(key, grade);
    if (!unanswered(grade)) {
      if (!correct(grade)) failures.set(key, (failures.get(key) ?? 0) + 1);
      repository.update((p) => {
        if (correct(grade) && review && revealedInReview.has(key)) return p;
        if (!correct(grade)) return rules.recordWrong(p, exercise.id, now(), today());
        if (review) return rules.recordReviewCorrect(p, exercise, now(), today());
        return rules.recordSolved(p, exercise, now(), today());
      });
    }
    refresh();
  }

  drawCard();
  refresh();
  const advice = unit?.advice ? h('p', { class: 'small' }, unit.advice) : null;
  const el = h('div', { class: 'stack' }, bar, unit ? card : null, advice, solvedNote, input.el, actions, help, live, nav, done);
  return { el, refresh };
}
