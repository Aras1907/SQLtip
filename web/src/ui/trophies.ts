import { exams } from '../content';
import { get } from '../progress/progress';
import * as rules from '../progress/rules';
import { icon, type Glyph } from './art';
import { repository, type View } from './context';
import { fill, h } from './dom';

/** An earned medal is filled; one still to earn is a grey silhouette with a lock. */
function medal(title: string, detail: string, earned: boolean, glyph: Glyph, accent: string) {
  return h('li', { class: `medal accent-${accent}${earned ? ' earned' : ''}` },
    h('span', { class: 'disc' }, icon(earned ? glyph : 'lock', earned ? 'Earned' : 'Not yet earned')),
    h('span', { class: 'strong' }, title),
    h('span', { class: 'small' }, detail));
}

export function trophies(): View {
  const el = h('div', { class: 'stack' });
  const draw = () => {
    const p = repository.progress;
    fill(el,
      h('p', { class: 'strong' }, `Longest streak: ${rules.longestStreak(p)} day(s)`),
      h('h2', {}, 'Boss trophies'),
      h('ul', { class: 'medals' }, exams.map((e) => {
        const record = get(p.exams, e.id);
        return medal(`${e.title.replace(/ exam$/, '')} medal`, record ? `Best score ${record.best}%` : 'Beat the boss', rules.passed(p, e.id), 'trophy', e.id);
      })),
      h('h2', {}, 'Badges'),
      h('ul', { class: 'medals' }, rules.badges(p).map((b) => medal(b.title, b.description, b.earned, 'star', 'gold'))));
  };
  draw();
  return { title: 'Trophies', tab: 'trophies', el, update: draw };
}
