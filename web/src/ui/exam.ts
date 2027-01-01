import { assemble, datasetOf, exercise as findExercise, type Exam, type Exercise } from '../content';
import { expired, remainingMs, score, start, type ExamResult, type QuestionResult } from '../progress/exams';
import * as rules from '../progress/rules';
import { clearDrafts, now, repository, runner, session, today, type View } from './context';
import { icon, mascot, svg } from './art';
import { codeBlock, confirmDialog, fill, h, placeDock, rich } from './dom';
import { reducedMotion, twoPanes } from './game';
import { figures } from './figures';
import { answerSheet } from './answer';
import { isPowerBiTask, yourAnswer } from './answers';
import { referenceButton, referencePane } from './datamodel';
import { question } from './question';
import { answered } from './solution';

export function discardExam() {
  repository.examSession = null;
  clearDrafts('exam:');
}

export function examView(exam: Exam, redraw: () => void): View {
  return session()?.examId === exam.id ? running(exam) : intro(exam, redraw);
}

function intro(exam: Exam, redraw: () => void): View {
  const el = h('div', { class: 'stack fill narrow' },
    h('div', { class: 'centre' }, mascot('idle', 'large', true)),
    h('p', { class: 'strong' }, `${exam.questions.length} questions. ${exam.minutes} minutes. Pass mark ${exam.passPercent}%.`),
    h('p', {}, 'No hints and no feedback until you submit. The clock keeps running if you close the page. If you leave the exam, this attempt is deleted. You can try again as often as you like.'),
    h('p', {}, `Worth ${exam.xp} XP the first time you pass.`),
    h('div', { class: 'dock' }, h('button', {
      class: 'primary-action',
      onclick: () => {
        clearDrafts('exam:');
        repository.examSession = start(exam, now());
        redraw();
      },
    }, 'Start exam')));
  return { title: exam.title, accent: exam.id, el };
}

/** Grading is shared by every exam screen instance, so that leaving and returning cannot submit twice. */
let grading = false;

function running(exam: Exam): View {
  const timer = h('p', { class: 'timer', role: 'timer' });
  const body = h('div', { class: 'task stack' });
  const side = h('div', { class: 'side stack' });
  const el = h('div', { class: 'panes' }, timer, body, side);
  const wide = twoPanes();
  let pane: ReturnType<typeof referencePane> | undefined;
  const showSchema = () => { if (wide.matches) pane?.load(); };
  wide.addEventListener('change', showSchema);
  let interval: ReturnType<typeof setInterval> | undefined;

  const update = (change: (s: NonNullable<ReturnType<typeof session>>) => void) => {
    const s = session();
    if (!s || grading) return;
    change(s);
    repository.examSession = s;
  };

  async function submit(timedOut: boolean) {
    const s = session();
    if (!s || grading) return;
    grading = true;
    clearInterval(interval);
    document.querySelectorAll('dialog').forEach((d) => d.close());
    fill(body, h('p', { class: 'strong', role: 'status' }, 'Grading...'));
    try {
      const graded = await score(exam, s, (q, answer) => runner.run({ kind: 'grade', exercise: q, dataset: datasetOf(q), answer }), timedOut);
      // Signing out while grading throws the attempt away.
      if (session()?.deadline !== s.deadline) return;
      repository.lastResult = graded;
      discardExam();
      repository.update((start) => graded.questions
        .filter((q) => q.code !== 'CORRECT')
        .reduce((p, q) => rules.recordWrong(p, q.id, now(), today()), rules.recordExam(start, exam, graded.percent, now(), today())));
      location.replace('#/result');
    } catch (e) {
      fill(body, h('p', { role: 'alert' }, (e as Error).message));
    } finally {
      grading = false;
    }
  }

  const tick = () => {
    const s = session();
    if (!s) return;
    const seconds = Math.floor((remainingMs(s, now()) + 999) / 1000);
    const clock = `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
    timer.textContent = clock;
    timer.setAttribute('aria-label', `Time left ${clock}`);
    if (expired(s, now())) void submit(true);
  };

  function draw(focusChip = false) {
    const s = session()!;
    const index = Math.min(Math.max(s.index, 0), exam.questions.length - 1);
    const q = exam.questions[index];
    const answered = (x: Exercise) => {
      const a = session()?.answers[x.id];
      return !!a && ((a.text.trim() !== '' && a.text !== x.starter) || a.blanks.some((b) => b.trim() !== '') || a.choice >= 0);
    };
    const chips = h('div', { class: 'row chips', role: 'group', 'aria-label': 'Questions' });
    const drawChips = () => fill(chips, exam.questions.map((x, i) => h('button', {
      class: i === index ? 'chip' : 'chip outline',
      'aria-current': i === index ? 'step' : null,
      'aria-label': `Question ${i + 1}${answered(x) ? ', answered' : ''}`,
      onclick: () => go(i),
    }, answered(x) ? `${i + 1} ✓` : `${i + 1}`)));
    const go = (i: number) => {
      update((x) => { x.index = i; });
      draw(true);
    };
    const input = question(`exam:${q.id}`, q, {
      initial: s.answers[q.id],
      changed: (a) => { update((x) => { x.answers[q.id] = a; }); drawChips(); },
    });
    drawChips();
    pane = referencePane(q);
    fill(side, pane.el);
    showSchema();
    fill(body,
      chips,
      h('p', { class: 'small strong' }, `Question ${index + 1} of ${exam.questions.length}`),
      input.el,
      h('div', { class: 'row' },
        index > 0 ? h('button', { class: 'outline', onclick: () => go(index - 1) }, 'Previous') : null,
        index < exam.questions.length - 1 ? h('button', { class: 'outline', onclick: () => go(index + 1) }, 'Next') : null,
        referenceButton(q)),
      h('div', { class: 'row' }, h('button', {
        class: 'primary-action',
        onclick: () => confirmDialog('Submit the exam?', 'You cannot change your answers afterwards.', 'Submit', 'Keep working', () => void submit(false)),
      }, 'Submit exam')));
    if (focusChip) chips.querySelector<HTMLElement>('[aria-current]')?.focus();
  }

  draw();
  interval = setInterval(tick, 250);
  queueMicrotask(tick);
  return {
    title: exam.title,
    accent: exam.id,
    el,
    destroy: () => {
      clearInterval(interval);
      wide.removeEventListener('change', showSchema);
    },
  };
}

function verdict(good: boolean, text: string) {
  return h('p', { class: `verdict ${good ? 'good' : 'bad'}` }, icon(good ? 'check' : 'warn'), text);
}

function review(number: number, exercise: Exercise, result: QuestionResult) {
  const good = result.code === 'CORRECT';
  return h('section', { class: 'panel', 'aria-label': `Question ${number}` },
    verdict(good, `${number}. ${good ? 'Correct' : 'Wrong'}`),
    h('p', { class: 'prompt' }, rich(exercise.prompt)),
    figures(exercise),
    exercise.sql ? codeBlock(exercise.sql) : null,
    // A right answer needs no comparison; every other one gets the same sheet as in a lesson.
    good ? [
      h('h3', {}, 'Your answer'),
      isPowerBiTask(exercise) ? yourAnswer(exercise, result.answer.text) : answered(exercise, exercise.type === 'choice' ? exercise.options![result.answer.choice].text
        : exercise.type === 'blank' ? assemble(exercise, result.answer.blanks) : result.answer.text),
      h('p', {}, rich(exercise.explain ?? '')),
    ] : answerSheet(exercise, result.answer, null));
}

/** The boss's health after the attempt: it drains by the score, and the mark shows what defeats it. */
function health(percent: number, passPercent: number) {
  const left = 100 - percent;
  const fill = svg('rect', { class: 'health-left', x: 0, y: 3, width: `${left}%`, height: 18, rx: 9 });
  // SMIL, as the CSP allows no inline style; skipped with reduced motion, showing the end state.
  if (!reducedMotion()) fill.append(svg('animate', { attributeName: 'width', from: '100%', to: `${left}%`, dur: '0.9s' }));
  return svg('svg', { class: 'health', role: 'img', 'aria-label': `Boss health ${left}%` },
    svg('rect', { class: 'health-back', x: 0, y: 3, width: '100%', height: 18, rx: 9 }),
    fill,
    svg('rect', { class: 'health-mark', x: `${100 - passPercent}%`, y: 0, width: 3, height: 24 }));
}

export function resultView(exam: Exam, result: ExamResult): View {
  const right = result.questions.filter((q) => q.code === 'CORRECT').length;
  const el = h('div', { class: 'stack narrow' },
    h('div', { class: 'centre' }, mascot(result.passed ? 'defeated' : 'idle', 'large', true)),
    health(result.percent, exam.passPercent),
    h('p', { class: 'strong centre' }, result.passed ? 'Boss defeated!' : `The boss still stands: ${rules.needed(exam) - right} more right answer(s) would beat it.`),
    verdict(result.passed, result.passed ? `Passed with ${result.percent}%` : `Not passed: ${result.percent}%`),
    result.timedOut ? h('p', {}, 'Time ran out, so your answers were submitted as they were.') : null,
    h('p', {}, result.passed ? `You earned the ${exam.title.replace(/ exam$/, '')} medal.` : `You need ${exam.passPercent}%. Read the review, then try again.`),
    h('div', { class: 'row' },
      h('a', { class: 'button', href: '#/' }, 'Home'),
      result.passed ? null : h('a', { class: 'button outline', href: `#/exam/${exam.id}` }, 'Retry')),
    result.questions.map((q, i) => {
      const exercise = findExercise(q.id);
      return exercise ? review(i + 1, exercise, q) : null;
    }));
  return { title: `${exam.title} results`, accent: exam.id, el };
}
