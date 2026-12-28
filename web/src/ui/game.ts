/** The game's small parts: ring, bar, stars, confetti, level figures. No inline styles: the CSP forbids them. */
import * as rules from '../progress/rules';
import { icon, mascot, svg } from './art';
import { repository, today } from './context';
import { h } from './dom';

/** Room for two panes; the same condition as in style.css. */
export const twoPanes = () => matchMedia('(min-width: 68.75rem) and (min-height: 30rem)');

export const reducedMotion = () => matchMedia('(prefers-reduced-motion: reduce)').matches;

export function levelFigures() {
  const p = repository.progress;
  const xp = rules.xp(p);
  const level = rules.level(xp);
  const from = rules.levelStart(level);
  const to = rules.levelStart(level + 1);
  return { xp, level, done: xp - from, span: to - from, left: to - xp, streak: rules.streak(p, today()) };
}

export function levelRing() {
  const f = levelFigures();
  const length = 2 * Math.PI * 21;
  return h('span', { class: 'ring' },
    svg('svg', { viewBox: '0 0 48 48', 'aria-hidden': 'true' },
      svg('circle', { cx: 24, cy: 24, r: 21, class: 'ring-back' }),
      // A round line cap would draw a dot for an empty arc.
      ...(f.done === 0 ? [] : [svg('circle', { cx: 24, cy: 24, r: 21, class: 'ring-fill', 'stroke-dasharray': `${(f.done / f.span) * length} ${length}`, transform: 'rotate(-90 24 24)' })])),
    h('span', { 'aria-hidden': 'true' }, f.level));
}

/** The line at the top of the map: level, XP and streak. */
export function hud() {
  const f = levelFigures();
  return h('div', { class: 'hud' },
    levelRing(),
    h('span', { class: 'grow', 'aria-hidden': 'true' }, h('span', { class: 'strong' }, `${f.xp} XP`), h('span', { class: 'small' }, `${f.left} to level ${f.level + 1}`)),
    h('span', { class: `flame${f.streak ? ' lit' : ''}`, 'aria-hidden': 'true' }, icon('flame'), f.streak),
    h('span', { class: 'hidden' }, `Level ${f.level}, ${f.xp} XP, ${f.left} XP to level ${f.level + 1}, ${f.streak}-day streak`));
}

export const bar = (value: number, max: number, label: string) => h('progress', { max, value, 'aria-label': label });

/** With [landing] the stars drop in one after the other; CSS shows them at once with reduced motion. */
export function stars(count: number, landing = false) {
  return h('span', { class: `stars${landing ? ' landing-stars' : ''}`, role: 'img', 'aria-label': `${count} of 3 stars` },
    [0, 1, 2].map((i) => { const s = icon('star'); s.classList.toggle('on', i < count); return s; }));
}

/** One short burst. Nothing with reduced motion. */
export function confetti() {
  if (reducedMotion()) return null;
  return svg('svg', { class: 'confetti', 'aria-hidden': 'true' }, ...Array.from({ length: 40 }, (_, i) =>
    svg('rect', { x: `${(i * 61.8) % 100}%`, y: -14, width: 7, height: 11, class: `c${i % 5} s${i % 4}` })));
}

export const emptyState = (text: string) => h('div', { class: 'with-mascot' }, mascot('idle', 'small'), h('p', {}, text));
