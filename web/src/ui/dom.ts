/** Builds DOM nodes. Strings always become text nodes, so nothing typed or queried is ever parsed as HTML. */
import { tokenize } from '../engine/sql';
import type { QueryResult } from '../engine/database';

export type Child = Node | string | number | false | null | undefined | Child[];
type Props = Record<string, string | number | boolean | EventListener | null | undefined>;

export function h<K extends keyof HTMLElementTagNameMap>(tag: K, props: Props = {}, ...children: Child[]): HTMLElementTagNameMap[K] {
  const el = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (value === null || value === undefined || value === false) continue;
    if (typeof value === 'function') el.addEventListener(key.slice(2), value);
    else el.setAttribute(key, value === true ? '' : String(value));
  }
  add(el, children);
  return el;
}

export function add(el: Node, children: Child[]) {
  for (const child of children) {
    if (child === null || child === undefined || child === false) continue;
    if (Array.isArray(child)) add(el, child);
    else el.appendChild(child instanceof Node ? child : document.createTextNode(String(child)));
  }
}

export const fill = (el: Element, ...children: Child[]) => {
  el.replaceChildren();
  add(el, children);
};

/** Text in which `backticked` parts are shown as code. */
export function rich(text: string): Child[] {
  return text.split(/`([^`]+)`/).map((part, i) => (i % 2 ? h('code', {}, part) : part));
}

const icons = {
  check: 'M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20Zm-2 15-5-5 1.4-1.4L10 14.2l7.6-7.6L19 8l-9 9Z',
  warn: 'M1 21h22L12 2 1 21Zm12-3h-2v-2h2v2Zm0-4h-2v-4h2v4Z',
  lock: 'M18 8h-1V6A5 5 0 0 0 7 6v2H6a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V10a2 2 0 0 0-2-2ZM9 6a3 3 0 0 1 6 0v2H9V6Z',
  play: 'M8 5v14l11-7L8 5Z',
  star: 'M12 17.3 18.2 21l-1.6-7L22 9.2l-7.2-.6L12 2 9.2 8.6 2 9.2 7.5 14l-1.7 7 6.2-3.7Z',
};

export function icon(name: keyof typeof icons, label?: string) {
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('class', `icon icon-${name}`);
  if (label) {
    svg.setAttribute('role', 'img');
    svg.setAttribute('aria-label', label);
  } else svg.setAttribute('aria-hidden', 'true');
  const path = document.createElementNS(ns, 'path');
  path.setAttribute('d', icons[name]);
  svg.append(path);
  return svg;
}

export function codeBlock(sql: string) {
  return h(
    'pre',
    { class: 'code', tabindex: 0 },
    h('code', {}, tokenize(sql).map((t) =>
      t.kind === 'keyword' || t.kind === 'string' || t.kind === 'number' || t.kind === 'comment' ? h('span', { class: `t-${t.kind}` }, t.text) : t.text)),
  );
}

export function resultTable(result: QueryResult, caption = 'Result table', maxRows = 50, showCaption = true) {
  const shown = result.rows.slice(0, maxRows);
  const more = result.rows.length - shown.length;
  return h(
    'div',
    { class: 'result' },
    h('div', { class: 'scroll', tabindex: 0, role: 'group', 'aria-label': caption },
      h('table', {},
        h('caption', { class: showCaption ? '' : 'hidden' }, caption),
        h('thead', {}, h('tr', {}, result.columns.map((c) => h('th', { scope: 'col' }, c)))),
        h('tbody', {}, shown.map((r) => h('tr', {}, r.t.map((v) => h('td', {}, v))))),
      ),
    ),
    !result.rows.length && h('p', { class: 'small' }, '(no rows)'),
    more > 0 && h('p', { class: 'small' }, `${more} more row(s) not shown`),
  );
}

/** A modal <dialog>: focus is trapped, Escape closes it and focus returns to where it was. */
export function dialog(title: string, body: (close: () => void) => Child[]) {
  const el = h('dialog', { 'aria-labelledby': 'dialog-title' });
  const close = () => el.close();
  el.addEventListener('close', () => el.remove());
  add(el, [h('h2', { id: 'dialog-title' }, title), body(close)]);
  document.body.append(el);
  el.showModal();
  return { el, close };
}

export function confirmDialog(title: string, text: string, yes: string, no: string, onYes: () => void) {
  dialog(title, (close) => [
    h('p', {}, text),
    h('div', { class: 'row end' },
      h('button', { class: 'quiet', onclick: close, autofocus: true }, no),
      h('button', { onclick: () => { close(); onYes(); } }, yes)),
  ]);
}
