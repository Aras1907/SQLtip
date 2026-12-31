import { datasetOf, type Exercise, type Unit } from '../content';
import { correct, unanswered, type Grade } from '../engine/grader';
import { get, has } from '../progress/progress';
import * as rules from '../progress/rules';
import { openAnswerSheet } from './answer';
import { mascot } from './art';
import { clearDrafts, failures, feedback, now, repository, revealedInReview, runner, shown, submitted, today, type View } from './context';
import { codeBlock, fill, h, placeDock, resultTable, rich } from './dom';
import { confetti, levelFigures, stars, twoPanes } from './game';
import { tryIt } from './interactive';
import { referenceButton, referencePane } from './datamodel';
import { question } from './question';

/** The panel that rises after a check: the outcome, the whole explanation (it scrolls) and one button. */
function feedbackPanel(exercise: Exercise, grade: Grade, xp: number, combo: number, button: string, press: () => void, answer: HTMLElement | null) {
  const good = correct(grade);
  return h('section', { class: `feedback ${good ? 'good' : 'bad'}`, 'data-code': grade.code, 'aria-label': 'Feedback' },
    // Mascot and words, so the outcome never depends on colour.
    h('div', { class: 'verdict' },
      mascot(good ? 'happy' : 'thinking', 'small'),
      h('p', { class: 'grow' }, good ? 'Correct' : 'Not quite', good && combo >= 2 ? h('span', { class: 'combo' }, `combo x${combo}`) : null),
      good && xp > 0 ? h('p', { class: 'xp' }, `+${xp} XP`) : null),
    h('div', { class: 'explain', tabindex: 0, role: 'group', 'aria-label': 'Explanation' },
      !(good && grade.message === 'Correct.') && h('p', {}, rich(grade.message)),
      grade.tip ? h('p', {}, rich(`Tip: ${grade.tip}`)) : null,
      good && exercise.explain ? h('p', {}, rich(exercise.explain)) : null,
      grade.actual ? resultTable(grade.actual, 'Your result', good ? 8 : 12) : null,
      !good && grade.expected ? resultTable(grade.expected, 'Expected', 12) : null),
    h('div', { class: 'choices' }, h('button', { class: 'primary-action', onclick: press }, button), answer));
}

const chapterOf = (unit: Unit) => rules.chapters(unit.track ?? 'sql').find((c) => c.units.includes(unit))?.exam?.id;

const setTitle = (text: string) => {
  const title = document.querySelector('#title');
  if (title) title.textContent = text;
};

export function unitView(unit: Unit): View {
  const p = repository.progress;
  const firstOpen = unit.exercises.findIndex((e) => !has(p.solved, e.id));
  return lesson(unit, unit.exercises, Math.max(0, firstOpen), false);
}

export const reviewView = (ids: Exercise[]): View => lesson(null, ids, 0, true);

function lesson(unit: Unit | null, list: Exercise[], start: number, review: boolean): View {
  let index = start;
  let page: { el: HTMLElement; refresh(): void; destroy(): void } | null = null;
  // As the lesson was entered, to know what happened during it.
  const startLevel = levelFigures().level;
  const wasComplete = !!unit && rules.complete(repository.progress, unit);
  /** Right answers in a row in this lesson. Shown only, never stored. */
  let combo = 0;
  /** A finished level starts a new round: empty answers, and the better result counts. */
  const round = wasComplete ? new Map<string, rules.Attempt>(list.map((e) => [e.id, rules.freshAttempt])) : null;
  if (round) {
    for (const e of list) {
      for (const map of [feedback, failures, shown.hint, submitted]) map.delete(`unit:${e.id}`);
      clearDrafts(`unit:${e.id}`);
    }
  }
  const done = (id: string) => (round ? round.get(id)!.solved : has(repository.progress.solved, id));
  const combed = new Set<string>();
  const count = (key: string, right: boolean) => {
    if (!right) { combo = 0; combed.clear(); } else if (!combed.has(key)) { combed.add(key); combo++; }
    return combo;
  };
  const el = h('div', { class: 'lesson' });
  const view: View = { title: '', el, accent: unit ? chapterOf(unit) : undefined, update: () => page?.refresh(), destroy: () => page?.destroy() };

  const show = (title: string, content: HTMLElement) => {
    view.title = title;
    fill(el, content);
    setTitle(title);
  };

  const leavePage = () => {
    page?.destroy();
    page = null;
  };

  function briefing(reopened: boolean) {
    leavePage();
    const card = unit!.card;
    const go = () => { open(); el.querySelector<HTMLElement>('.prompt')?.focus(); };
    show('Briefing', h('div', { class: 'stack fill narrow' },
      h('div', { class: 'centre' }, mascot('idle', 'large')),
      h('h2', {}, unit!.title),
      h('div', { class: 'panel' }, h('p', {}, rich(card.text)), card.example ? codeBlock(card.example, unit!.track === 'powerbi') : null, card.note ? h('p', { class: 'small' }, rich(card.note)) : null),
      unit!.advice ? h('p', { class: 'small' }, unit!.advice) : null,
      tryIt(unit!),
      h('div', { class: 'dock' }, h('button', { class: 'primary-action begin', onclick: go }, reopened ? 'Back to exercise' : 'Start'))));
  }

  function complete() {
    leavePage();
    const p = repository.progress;
    const f = levelFigures();
    const next = rules.current(p, unit!.track ?? 'sql');
    const boss = next !== null && rules.chapters(unit!.track ?? 'sql').some((c) => c.exam?.id === next);
    const heading = h('h2', { tabindex: -1 }, unit!.title);
    show('Level complete', h('div', { class: 'stack fill complete narrow' },
      h('div', { class: 'centre stack' },
        mascot('celebrating', 'large'),
        heading,
        stars(round ? rules.roundStars([...round.values()]) : rules.stars(p, unit!), true),
        round && rules.roundStars([...round.values()]) < rules.stars(p, unit!) ? h('p', { class: 'small' }, `Your best stays ${rules.stars(p, unit!)} of 3 stars.`) : null,
        h('p', { class: 'earned-xp' }, `+${rules.unitXp(p, unit!)} XP in this level`),
        f.level > startLevel ? h('p', { class: 'level-up' }, `Level up! You are level ${f.level}, ${rules.rank(f.level)}.`) : null,
        h('p', { class: 'strong' }, `${f.streak}-day streak`)),
      tryIt(unit!),
      h('div', { class: 'dock stack' },
        next ? h('a', { class: 'button', href: boss ? `#/exam/${next}` : `#/unit/${next}` }, boss ? 'Face the boss' : 'Next level') : null,
        h('a', { class: 'button outline', href: '#/' }, 'Back to map')),
      confetti()));
    heading.focus();
    window.scrollTo(0, 0);
  }

  const go = (next: number) => {
    index = next;
    open();
    window.scrollTo(0, 0);
    el.querySelector<HTMLElement>('.prompt')?.focus({ preventScroll: true });
  };

  /** After a right answer: on to what is still open, or to the end of the level. */
  const onward = () => {
    if (!unit) return index < list.length - 1 ? go(index + 1) : location.assign('#/practice');
    const order = [...list.keys()];
    const open_ = [...order.slice(index + 1), ...order.slice(0, index)].find((i) => !done(list[i].id));
    const all = list.every((e) => done(e.id));
    if (all && (round || !wasComplete)) return complete();
    if (!all && open_ !== undefined) return go(open_);
    if (index < list.length - 1) return go(index + 1);
    location.assign('#/');
  };

  function open() {
    const exercise = list[index];
    leavePage();
    page = exercisePage({
      unit, exercise, review, index, list, go, onward, count, round, done,
      briefing: () => { briefing(true); el.querySelector<HTMLElement>('.begin')?.focus(); },
    });
    show(`${index + 1}/${list.length} · ${unit?.title ?? 'Daily review'}`, page.el);
  }

  if (unit && rules.solvedCount(repository.progress, unit) === 0) briefing(false);
  else open();
  return view;
}

function exercisePage(o: {
  unit: Unit | null; exercise: Exercise; review: boolean; index: number; list: Exercise[];
  go(i: number): void; onward(): void; briefing(): void; count(key: string, right: boolean): number;
  round: Map<string, rules.Attempt> | null; done(id: string): boolean;
}) {
  const { unit, exercise, review, index, list } = o;
  const key = `${review ? 'review' : 'unit'}:${exercise.id}`;
  let busy = false;
  /** The panel steps aside as soon as the answer is being changed. */
  let dismissed: Grade | null = null;
  let gained = 0;
  let combo = 0;
  let drawn: Grade | null = null;
  const input = question(key, exercise, { run: () => void check() });

  const segments = h('div', { class: 'segments', role: 'img' });
  const top = h('div', { class: 'lesson-top' }, segments, unit ? h('button', { class: 'quiet', onclick: o.briefing }, 'Briefing') : null);
  const solvedNote = h('p', { class: 'small strong' });
  const round = o.round;
  const attempt = () => round?.get(exercise.id);
  const change = (next: (a: rules.Attempt) => Partial<rules.Attempt>) => {
    const a = attempt();
    if (a && !a.solved) round!.set(exercise.id, { ...a, ...next(a) });
  };
  const actions = h('div', { class: 'row' });
  const help = h('div', { class: 'stack' });
  const nav = h('div', { class: 'row end nav' });
  const live = h('div', { role: 'status' });
  const checkButton = h('button', { id: 'check', class: 'primary-action', onclick: () => void check() }, 'Check');
  const dock = h('div', { class: 'dock check-bar' }, checkButton);
  const schema = referencePane(exercise);
  const wide = twoPanes();

  const dismiss = () => {
    const grade = feedback.get(key);
    if (grade && dismissed !== grade) { dismissed = grade; refresh(); }
  };
  input.el.addEventListener('input', dismiss);
  // A text field also reports "change" when focus leaves it, so only choices count here.
  input.el.addEventListener('change', (e) => { if ((e.target as Element).matches('input[type=radio]')) dismiss(); });
  input.el.addEventListener('focusin', (e) => { if ((e.target as Element).matches('textarea, input[type=text]')) dismiss(); });

  const focusAnswer = () => (input.el.querySelector<HTMLElement>('textarea, input[type=text], input:checked, input, select, .steps button:enabled') ?? checkButton).focus();

  /** Puts the right answer into the inputs, where that is more than one tap. */
  function copyAnswer() {
    const put = (label: string, set: () => void) => ({ label, run: () => { set(); dismiss(); } });
    if (input.editor) return put('Copy into editor', () => input.editor!.set(exercise.solution!));
    if (exercise.type === 'build') return put('Fill in the answer', () => input.pick!(exercise.answers![0].join()));
    if (exercise.type === 'order') return put('Show in this order', () => input.pick!(exercise.steps!.map((_, i) => i).join()));
    return undefined;
  }

  /** Seeing the answer gives up the XP, or in the review the chance to clear the mistake. */
  function answerButton(look: string) {
    const free = review || o.done(exercise.id) || (attempt() ?? get(repository.progress.tries, exercise.id))?.revealed;
    return h('button', {
      type: 'button',
      class: look,
      onclick: () => {
        const grade = feedback.get(key) ?? null;
        const answer = (grade && submitted.get(key)) || input.answer();
        if (review) revealedInReview.add(key);
        else if (!has(repository.progress.solved, exercise.id)) repository.update((x) => rules.recordReveal(x, exercise.id, now()));
        change(() => ({ revealed: true }));
        openAnswerSheet(exercise, answer, grade, copyAnswer());
        // The label no longer warns; the button stays, so that focus returns to it.
        document.querySelectorAll('.show-answer').forEach((b) => (b.textContent = 'Show answer'));
      },
    }, free ? 'Show answer' : round ? 'Show answer (costs stars)' : 'Show answer (no XP)');
  }

  function refresh() {
    const p = repository.progress;
    const solved = review ? has(p.solved, exercise.id) : o.done(exercise.id);
    const tries = attempt() ?? get(p.tries, exercise.id);
    const grade = feedback.get(key) ?? null;
    const panel = grade !== null && grade !== dismissed;
    const done = list.map((e, i) => (review ? i < index : o.done(e.id)));
    segments.setAttribute('aria-label', `Exercise ${index + 1} of ${list.length}, ${done.filter(Boolean).length} solved`);
    fill(segments, done.map((d, i) => h('span', { class: `${d ? 'done' : ''}${i === index ? ' here' : ''}` })));
    solvedNote.textContent = !round ? 'Solved. Practising again earns no XP.' : solved ? 'Solved in this round.' : 'New round: a better result replaces your old one.';
    solvedNote.hidden = review || (!round && !solved) || (!!grade && correct(grade));
    const failed = Math.max(tries?.wrong ?? 0, failures.get(key) ?? 0);

    fill(actions,
      exercise.hint && !shown.hint.has(key) ? h('button', {
        class: 'outline',
        onclick: () => {
          shown.hint.add(key);
        change(() => ({ hint: true }));
          if (!review && !has(repository.progress.solved, exercise.id)) repository.update((x) => rules.recordHint(x, exercise.id, now()));
          refresh();
        },
      }, round || solved || review ? 'Hint' : `Hint (-${rules.HINT_COST} XP)`) : null,
      // The way back to the answer once the panel is gone, as after a reload.
      !panel && (failed >= rules.REVEAL_AFTER || tries?.revealed || (review && revealedInReview.has(key))) ? answerButton('outline') : null,
      referenceButton(exercise),
      grade && !panel ? h('button', { class: 'quiet', onclick: () => { dismissed = null; drawn = null; refresh(); live.querySelector('button')?.focus(); } }, 'Show feedback') : null);

    fill(help, shown.hint.has(key) ? h('p', {}, rich(`Hint: ${exercise.hint}`)) : null);

    fill(nav,
      !review && index > 0 ? h('button', { class: 'quiet', onclick: () => o.go(index - 1) }, 'Previous') : null,
      index < list.length - 1
        ? h('button', { class: 'quiet', onclick: () => o.go(index + 1) }, solved && !review ? 'Next' : 'Skip')
        // The way on when the panel is gone, as after a reload.
        : solved && !review && !panel ? h('button', { class: 'quiet', onclick: o.onward }, 'Finish') : null);

    // Rebuilt only when it changes, so it is announced and animates once.
    if (panel && drawn !== grade) {
      const right = correct(grade);
      fill(live, feedbackPanel(exercise, grade, gained, combo, right ? 'Continue' : 'Try again',
        right ? o.onward : () => { dismiss(); focusAnswer(); },
        right || unanswered(grade) ? null : answerButton('outline show-answer')));
    } else if (!panel) fill(live);
    drawn = panel ? grade : null;
    dock.hidden = panel;
    checkButton.disabled = busy;
    checkButton.textContent = busy ? 'Checking...' : 'Check';
  }

  async function check() {
    if (busy) return;
    busy = true;
    feedback.delete(key);
    dismissed = null;
    refresh();
    let grade: Grade;
    const answer = input.answer();
    submitted.set(key, answer);
    try {
      grade = await runner.run({ kind: 'grade', exercise, dataset: datasetOf(exercise), answer });
    } catch (e) {
      grade = { code: 'SQL_ERROR', message: (e as Error).message };
    }
    busy = false;
    feedback.set(key, grade);
    const before = levelFigures().xp;
    if (!unanswered(grade)) {
      combo = o.count(key, correct(grade));
      if (!correct(grade)) failures.set(key, (failures.get(key) ?? 0) + 1);
      repository.update((p) => {
        if (correct(grade) && review && revealedInReview.has(key)) return p;
        if (!correct(grade)) return rules.recordWrong(p, exercise.id, now(), today());
        if (review) return rules.recordReviewCorrect(p, exercise, now(), today());
        const a = attempt();
        if (a && !a.solved) return rules.recordReplay(p, exercise, a, now(), today());
        return rules.recordSolved(p, exercise, now(), today());
      });
      change((a) => (correct(grade) ? { solved: true } : { wrong: a.wrong + 1 }));
    }
    gained = levelFigures().xp - before;
    drawn = null;
    refresh();
    // In one column the panel sits below the task, never over it, so bring it into sight.
    if (!wide.matches) live.scrollIntoView({ block: 'nearest' });
    live.querySelector<HTMLElement>('button')?.focus({ preventScroll: true });
  }

  refresh();
  // The row with the hints also holds Previous and Skip, so neither stands alone.
  const task = h('div', { class: 'task stack' }, solvedNote, input.el, h('div', { class: 'row actions' }, actions, nav));
  const side = h('div', { class: 'side stack' }, live, help, schema.el);
  const el = h('div', { class: 'panes fill' }, top, task, side);
  return { el, refresh, destroy: placeDock(wide, dock, task, el, schema.load) };
}
