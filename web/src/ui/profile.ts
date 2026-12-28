import { units } from '../content';
import * as rules from '../progress/rules';
import { accountSection } from './account';
import { account, forgetLocalState, now, repository, type View } from './context';
import { confirmDialog, fill, h } from './dom';
import { bar, levelFigures, levelRing } from './game';
import { APK_URL } from './home';

export function profile(): View {
  const rank = h('section', { class: 'panel rank', 'aria-label': 'Level' });
  const stats = h('section', { class: 'panel stats', 'aria-label': 'Statistics' });
  const section = accountSection();
  const draw = () => {
    const p = repository.progress;
    const f = levelFigures();
    const total = units.reduce((n, u) => n + u.exercises.length, 0);
    const solved = units.reduce((n, u) => n + rules.solvedCount(p, u), 0);
    fill(rank,
        levelRing(),
        h('div', { class: 'grow' },
          h('h2', {}, rules.rank(f.level)),
          h('p', { class: 'strong' }, `Level ${f.level}  ·  ${f.xp} XP`),
          bar(f.done, f.span, `Progress to level ${f.level + 1}`),
          h('p', { class: 'small' }, `${f.left} XP to level ${f.level + 1}`)));
    fill(stats,
      h('h2', {}, 'Statistics'),
      h('p', {}, `Exercises solved: ${solved} of ${total}`),
      h('p', {}, `Current streak: ${f.streak} day(s)`),
      h('p', {}, `Longest streak: ${rules.longestStreak(p)} day(s)`));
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
  const links = h('p', { class: 'links' },
    h('a', { href: '#/privacy' }, 'Privacy'), h('a', { href: APK_URL }, 'Android app'), h('a', { href: 'https://github.com/Aras1907/SQLtip' }, 'Source'));
  draw();
  return { title: 'Profile', tab: 'profile', el: h('div', { class: 'cards' }, rank, section.el, stats, h('div', { class: 'stack' }, reset, links)), update: () => { draw(); section.update(); } };
}
