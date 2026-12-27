import { exams, units, type Exam } from '../content';
import { get, has } from '../progress/progress';
import * as rules from '../progress/rules';
import { account, repository, today, type View } from './context';
import { fill, h, icon, type Child } from './dom';

export const APK_URL = 'https://github.com/Aras1907/SQLtip/releases/latest';

export function levelCard() {
  const p = repository.progress;
  const xp = rules.xp(p);
  const level = rules.level(xp);
  const from = rules.levelStart(level);
  const to = rules.levelStart(level + 1);
  return h('div', { class: 'level' },
    h('p', { class: 'strong' }, `Level ${level}  ·  ${xp} XP  ·  ${rules.streak(p, today())}-day streak`),
    h('progress', { max: to - from, value: xp - from, 'aria-label': `Progress to level ${level + 1}` }),
    h('p', { class: 'small' }, `${to - xp} XP to level ${level + 1}`));
}

export function stars(count: number) {
  return h('span', { class: 'stars', role: 'img', 'aria-label': `${count} of 3 stars` },
    [0, 1, 2].map((i) => { const s = icon('star'); s.classList.toggle('on', i < count); return s; }));
}

function pathRow(title: string, status: string, href: string | null, done: boolean, count = 0): Child {
  const content = [
    icon(done ? 'check' : href ? 'play' : 'lock'),
    h('span', { class: 'grow' }, h('span', { class: 'strong' }, title), h('span', { class: 'small' }, status)),
    count > 0 && stars(count),
  ];
  return h('li', {}, href
    ? h('a', { class: `path${done ? ' done' : ''}`, href }, content)
    : h('div', { class: 'path locked' }, content));
}

function landing() {
  return h('section', { class: 'landing', 'aria-label': 'About SQLtip' },
    h('h2', {}, 'Learn SQL by writing it'),
    h('p', {}, 'Short lessons, real queries against a real database, and feedback that says what went wrong. 12 units from SELECT to window functions and query plans, with four timed exams. Free, no account needed.'),
    h('div', { class: 'row' },
      h('a', { class: 'button', href: '#/unit/u01' }, 'Start learning'),
      h('a', { class: 'button outline', href: APK_URL }, 'Download for Android')));
}

export function home(): View {
  const el = h('div', { class: 'stack' });
  const draw = () => {
    const focused = document.activeElement instanceof HTMLAnchorElement && el.contains(document.activeElement)
      ? document.activeElement.getAttribute('href') : null;
    const p = repository.progress;
    const review = rules.reviewQueue(p);
    const newcomer = !Object.keys(p.solved).length && !repository.owner && !account().user;
    const examRow = (exam: Exam) => {
      const open = rules.examUnlocked(p, exam);
      const record = get(p.exams, exam.id);
      const passed = rules.passed(p, exam.id);
      const state = passed ? `Medal earned · best ${record!.best}%`
        : record ? `Best ${record.best}% · pass mark ${exam.passPercent}%`
          : open ? `${exam.questions.length} questions · ${exam.minutes} minutes` : 'Locked';
      return pathRow(exam.title, state, open ? `#/exam/${exam.id}` : null, passed);
    };
    fill(el,
      newcomer && landing(),
      levelCard(),
      h('ol', { class: 'paths' },
        review.length > 0 && pathRow('Daily review', `${review.length} to revisit from past mistakes`, `#/review/${review.join(',')}`, false),
        units.map((unit, i) => {
          const unlocked = rules.unitUnlocked(p, unit.id);
          const complete = rules.complete(p, unit);
          const solved = unit.exercises.filter((e) => has(p.solved, e.id)).length;
          const status = complete ? 'Completed' : unlocked ? `${solved} of ${unit.exercises.length} solved` : 'Locked';
          return [
            pathRow(`${i + 1}. ${unit.title}`, status, unlocked ? `#/unit/${unit.id}` : null, complete, rules.stars(p, unit)),
            exams.filter((e) => e.units.at(-1) === unit.id).map(examRow),
          ];
        })));
    if (focused) el.querySelector<HTMLElement>(`a[href="${CSS.escape(focused)}"]`)?.focus();
  };
  draw();
  return { title: 'SQLtip', el, update: draw };
}
