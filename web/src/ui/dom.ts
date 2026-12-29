/** Builds DOM nodes. Strings always become text nodes, so nothing typed or queried is ever parsed as HTML. */
import { daxTokens } from '../engine/dax/lexer';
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

const sqlTokens = (sql: string) => tokenize(sql).map((t) =>
  t.kind === 'keyword' || t.kind === 'string' || t.kind === 'number' || t.kind === 'comment' ? h('span', { class: `t-${t.kind}` }, t.text) : t.text);

/** Function names and the words VAR, RETURN and IN stand out; texts, numbers and comments as in SQL. */
function daxSpans(dax: string) {
  const tokens = daxTokens(dax);
  return tokens.map((t, i) => {
    const call = () => tokens.slice(i + 1).find((x) => x.kind !== 'space')?.text === '(';
    const kind = t.kind === 'string' || t.kind === 'number' || t.kind === 'comment' ? t.kind
      : t.kind === 'word' && (['VAR', 'RETURN', 'IN', 'NOT', 'TRUE', 'FALSE'].includes(t.text.toUpperCase()) || call()) ? 'keyword' : null;
    return kind ? h('span', { class: `t-${kind}` }, t.text) : t.text;
  });
}

export function codeBlock(code: string, dax = false) {
  return h('pre', { class: 'code', tabindex: 0 }, h('code', {}, dax ? daxSpans(code) : sqlTokens(code)));
}

/** With [mark] a first column points at that row. */
export function resultTable(result: QueryResult, caption = 'Result table', maxRows = 50, showCaption = true, mark: number | null = null) {
  const shown = result.rows.slice(0, maxRows);
  const more = result.rows.length - shown.length;
  return h(
    'div',
    { class: 'result' },
    h('div', { class: 'scroll', tabindex: 0, role: 'group', 'aria-label': caption },
      h('table', {},
        h('caption', { class: showCaption ? '' : 'hidden' }, caption),
        h('thead', {}, h('tr', {},
          mark === null ? null : h('th', { scope: 'col' }, h('span', { class: 'hidden' }, 'Differs')),
          result.columns.map((c) => h('th', { scope: 'col' }, c)))),
        h('tbody', {}, shown.map((r, row) => h('tr', { class: row === mark ? 'differs' : null },
          mark === null ? null : h('td', {}, row === mark ? h('span', { role: 'img', 'aria-label': 'first row that differs' }, '≠') : ''),
          r.t.map((v, i) =>
            // NULL and empty text are marked, so neither looks like the other or like the word.
            r.v[i] === null || r.v[i] === '' ? h('td', { class: 'null' }, v || '(empty)') : h('td', {}, v))))),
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

/** Keeps [dock] under the task on wide screens and at the end of the page on narrow ones, so reading order matches the layout. */
export function placeDock(wide: MediaQueryList, dock: HTMLElement, task: HTMLElement, page: HTMLElement, shown?: () => void) {
  const place = () => {
    (wide.matches ? task : page).append(dock);
    if (wide.matches) shown?.();
  };
  wide.addEventListener('change', place);
  place();
  return () => wide.removeEventListener('change', place);
}

export function confirmDialog(title: string, text: string, yes: string, no: string, onYes: () => void) {
  dialog(title, (close) => [
    h('p', {}, text),
    h('div', { class: 'row end' },
      h('button', { class: 'quiet', onclick: close, autofocus: true }, no),
      h('button', { onclick: () => { close(); onYes(); } }, yes)),
  ]);
}
