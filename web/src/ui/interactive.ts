/** The inputs of the Power BI exercises: what a measure is shown with, pickers, ordering and the "Try it" card. */
import type { Exercise, Unit } from '../content';
import { indices, previewSpec } from '../engine/steps';
import { codeBlock, fill, h, rich } from './dom';
import { chartFigure } from './figures';

/** The matrix's rows, the filters on it and the measures already there. */
export function measureContext(exercise: Exercise) {
  return [
    h('p', {}, rich(exercise.rows ? `Shown in a matrix with \`${exercise.rows}\` as rows.` : 'One value, as in a card visual.')),
    exercise.filters?.map((f) => h('p', {}, rich(`Filter on this visual: \`${f.column}\` is ${f.values.join(' or ')}.`))),
    exercise.measures?.length ? [
      h('p', { class: 'small strong' }, 'Measures in the model'),
      codeBlock(exercise.measures.map((m) => `${m.name} = ${m.dax}`).join('\n'), true),
    ] : null,
  ];
}

/** One picker per box, and a preview of the visual when the choices can be drawn. */
export function buildInput(exercise: Exercise, initial: string, changed: (picks: string) => void) {
  let chosen = exercise.slots!.map((_, i) => indices(initial)[i] ?? -1);
  const preview = h('div', { class: 'preview' });
  let drawn = '';
  // A closed picker cuts a long choice off on a narrow screen, so it is repeated in full below it.
  const full = exercise.slots!.map(() => h('span', { class: 'small chosen', 'aria-hidden': 'true' }));
  const draw = () => {
    full.forEach((line, i) => {
      const text = exercise.slots![i].options[chosen[i]]?.text ?? '';
      line.textContent = text.length > 34 ? text : '';
    });
    const spec = previewSpec(exercise, chosen.join());
    const key = spec ? `${spec.kind}\n${spec.sql}` : '';
    if (key === drawn) return;
    drawn = key;
    fill(preview, spec ? chartFigure(exercise, spec) : null);
  };
  const selects = exercise.slots!.map((slot, i) => {
    const select = h('select', {
      onchange: () => {
        chosen[i] = Number(select.value);
        changed(chosen.join());
        draw();
      },
    }, h('option', { value: -1 }, 'Choose...'), slot.options.map((o, n) => h('option', { value: n }, o.text)));
    select.value = String(chosen[i]);
    return select;
  });
  draw();
  const el = h('div', { class: 'slots' }, exercise.slots!.map((slot, i) => h('label', {}, h('span', {}, slot.label), selects[i], full[i])), preview);
  const set = (picks: string) => {
    chosen = indices(picks);
    selects.forEach((s, i) => { s.value = String(chosen[i]); });
    changed(picks);
    draw();
  };
  return { el, set };
}

/** Steps that are moved up and down with buttons, so that no dragging is needed. */
export function orderInput(exercise: Exercise, initial: string, changed: (picks: string) => void) {
  let order = initial ? indices(initial) : exercise.start!;
  const list = h('ol', { class: 'steps' });
  const live = h('p', { class: 'hidden', role: 'status' });
  const move = (from: number, to: number, direction: 'up' | 'down') => {
    const next = [...order];
    next.splice(to, 0, ...next.splice(from, 1));
    order = next;
    draw();
    changed(order.join());
    live.textContent = `Moved to position ${to + 1} of ${order.length}.`;
    // Focus stays with the step, on the other button once it reaches an end.
    const buttons = list.children[to].querySelectorAll<HTMLButtonElement>('button');
    const same = buttons[direction === 'up' ? 0 : 1];
    (same.disabled ? buttons[direction === 'up' ? 1 : 0] : same).focus();
  };
  const draw = () => fill(list, order.map((step, at) => {
    const text = exercise.steps![step].text;
    const button = (direction: 'up' | 'down', enabled: boolean, to: number) => {
      const b = h('button', {
        type: 'button', class: 'quiet move', 'aria-label': `Move ${direction}: ${text}`,
        onclick: () => move(at, to, direction),
      }, direction === 'up' ? '\u2191' : '\u2193');
      b.disabled = !enabled;
      return b;
    };
    return h('li', {},
      h('span', { class: 'strong', 'aria-hidden': 'true' }, `${at + 1}.`),
      h('span', { class: 'grow' }, rich(text)),
      button('up', at > 0, at - 1),
      button('down', at < order.length - 1, at + 1));
  }));
  draw();
  const set = (picks: string) => {
    order = indices(picks);
    draw();
    changed(picks);
  };
  return { el: h('div', {}, list, live), set };
}

const csvTables = ['Sales', 'Product', 'Store', 'Customer', 'Dates'];

/** How to do the same in the real tool, with the course data to load into it. */
export function tryIt(unit: Unit) {
  if (!unit.tryIt?.length) return null;
  return h('section', { class: 'panel try-it', 'aria-label': 'Try it in Power BI Desktop' },
    h('h3', {}, 'Try it in Power BI Desktop'),
    h('ol', {}, unit.tryIt.map((step) => h('li', {}, rich(step)))),
    h('p', { class: 'small strong' }, 'Course data as CSV files:'),
    h('p', { class: 'row' }, csvTables.map((t) => h('a', { href: `data/${t}.csv`, download: `${t}.csv` }, `${t}.csv`))));
}
