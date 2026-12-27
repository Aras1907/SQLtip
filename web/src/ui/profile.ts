import { exams, units } from '../content';
import { get } from '../progress/progress';
import * as rules from '../progress/rules';
import { accountSection } from './account';
import { account, forgetLocalState, now, repository, type View } from './context';
import { confirmDialog, fill, h, icon } from './dom';
import { levelCard } from './home';

function achievement(title: string, description: string, earned: boolean) {
  return h('li', { class: `achievement${earned ? ' earned' : ''}` },
    icon(earned ? 'check' : 'lock', earned ? 'Earned' : 'Not yet earned'),
    h('span', {}, h('span', { class: 'strong' }, title), h('span', { class: 'small' }, description)));
}

export function profile(): View {
  const stats = h('div', { class: 'stack' });
  const section = accountSection();
  const draw = () => {
    const p = repository.progress;
    const total = units.reduce((n, u) => n + u.exercises.length, 0);
    const solved = units.reduce((n, u) => n + rules.solvedCount(p, u), 0);
    fill(stats,
      levelCard(),
      h('p', {}, `Exercises solved: ${solved} of ${total}`),
      h('p', {}, `Longest streak: ${rules.longestStreak(p)} day(s)`),
      h('h2', {}, 'Exam medals'),
      h('ul', { class: 'plain' }, exams.map((e) => {
        const record = get(p.exams, e.id);
        return achievement(`${e.title.replace(/ exam$/, '')} medal`, record ? `Best score ${record.best}%` : 'Not attempted', rules.passed(p, e.id));
      })),
      h('h2', {}, 'Badges'),
      h('ul', { class: 'plain' }, rules.badges(p).map((b) => achievement(b.title, b.description, b.earned))));
  };
  const reset = h('div', { class: 'row' }, h('button', {
    class: 'outline',
    onclick: () => confirmDialog(
      'Reset all progress?',
      'XP, streak, stars, medals and badges will be erased. This cannot be undone.' + (account().user ? ' This also resets your account on all your devices.' : ''),
      'Reset', 'Cancel',
      () => {
        repository.reset(now());
        forgetLocalState();
        location.hash = '#/';
      }),
  }, 'Reset progress'));
  draw();
  return { title: 'Profile', el: h('div', { class: 'stack' }, stats, section.el, reset), update: () => { draw(); section.update(); } };
}
