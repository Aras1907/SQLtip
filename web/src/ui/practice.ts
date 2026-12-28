import * as rules from '../progress/rules';
import { icon } from './art';
import { repository, type View } from './context';
import { fill, h } from './dom';
import { bar, emptyState } from './game';

/** The bounds of the local day in epoch milliseconds: start included, end not. */
export function dayBounds(): [number, number] {
  const d = new Date();
  return [new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime(), new Date(d.getFullYear(), d.getMonth(), d.getDate() + 1).getTime()];
}

export function practice(): View {
  const el = h('div', { class: 'stack' });
  const draw = () => {
    const p = repository.progress;
    const review = rules.reviewQueue(p);
    const quests = rules.quests(p, ...dayBounds());
    fill(el,
      h('section', { class: 'panel', 'aria-labelledby': 'review-title' },
        h('h2', { id: 'review-title' }, 'Daily review'),
        review.length
          ? [h('p', {}, `${review.length} to revisit from past mistakes`), h('a', { class: 'button', href: `#/review/${review.join(',')}` }, 'Start review')]
          : emptyState('Nothing to review. Mistakes come back here.')),
      quests.length > 0 && h('section', { class: 'panel', 'aria-labelledby': 'quests-title' },
        h('h2', { id: 'quests-title' }, "Today's quests"),
        h('ul', { class: 'plain' }, quests.map((q) => {
          const done = q.done >= q.target;
          return h('li', { class: `quest${done ? ' done' : ''}`, 'data-quest': q.id },
            h('span', { class: 'dot' }, icon(done ? 'check' : 'star', done ? 'Done' : undefined)),
            h('span', { class: 'grow' }, h('span', { class: 'strong' }, q.title), bar(q.done, q.target, q.title)),
            h('span', { class: 'count' }, `${q.done}/${q.target}`));
        }))),
      h('section', { class: 'panel', 'aria-labelledby': 'sandbox-title' },
        h('h2', { id: 'sandbox-title' }, 'Sandbox'),
        h('p', {}, 'Try any query on the shop database.'),
        h('a', { class: 'button outline', href: '#/sandbox' }, 'Open sandbox')));
  };
  draw();
  return { title: 'Practice', tab: 'practice', el, update: draw };
}
