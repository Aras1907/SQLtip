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

/** [id] keeps the labels apart where the card appears a second time, beside the map. */
export function reviewCard(id = 'review-title') {
  const review = rules.reviewQueue(repository.progress);
  return h('section', { class: 'panel', 'aria-labelledby': id },
    h('h2', { id }, 'Daily review'),
    review.length
      ? [h('p', {}, `${review.length} to revisit from past mistakes`), h('a', { class: 'button', href: `#/review/${review.join(',')}` }, 'Start review')]
      : emptyState('Nothing to review. Mistakes come back here.'));
}

export function questCard(id = 'quests-title') {
  const quests = rules.quests(repository.progress, ...dayBounds());
  return quests.length > 0 && h('section', { class: 'panel', 'aria-labelledby': id },
    h('h2', { id }, "Today's quests"),
    h('ul', { class: 'plain' }, quests.map((q) => {
      const done = q.done >= q.target;
      return h('li', { class: `quest${done ? ' done' : ''}`, 'data-quest': q.id },
        h('span', { class: 'dot' }, icon(done ? 'check' : 'star', done ? 'Done' : undefined)),
        h('span', { class: 'grow' }, h('span', { class: 'strong' }, q.title), bar(q.done, q.target, q.title)),
        h('span', { class: 'count' }, `${q.done}/${q.target}`));
    })));
}

export function practice(): View {
  const el = h('div', { class: 'cards' });
  const draw = () => {
    fill(el,
      reviewCard(),
      questCard(),
      h('section', { class: 'panel', 'aria-labelledby': 'sandbox-title' },
        h('h2', { id: 'sandbox-title' }, 'Sandbox'),
        h('p', {}, 'Try any query on the shop database.'),
        h('a', { class: 'button outline', href: '#/sandbox' }, 'Open sandbox')));
  };
  draw();
  return { title: 'Practice', tab: 'practice', el, update: draw };
}
