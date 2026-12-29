/** The inputs for one question. */
import { datasetOf, type Exercise } from '../content';
import { rowsLabel, type QueryResult, type TableInfo } from '../engine/database';
import type { Answer } from '../progress/exams';
import { add, codeBlock, dialog, fill, h, resultTable, rich } from './dom';
import { draft, runner, setDraft } from './context';
import { figures } from './figures';
import { buildInput, measureContext, orderInput } from './interactive';

const snippets = ['SELECT ', 'FROM ', 'WHERE ', '*', ', ', "'", '(', ')', '=', '<', '>', 'AND ', 'OR ', 'JOIN ', 'ON ',
  'GROUP BY ', 'HAVING ', 'ORDER BY ', 'DESC', 'LIMIT ', 'COUNT(', 'SUM(', '_', '%', ';', '||'];

const daxSnippets = ['SUM(', 'CALCULATE(', 'DIVIDE(', '(', ')', '[', ']', ',', "'", '"', '=', '<', '>', '&&', '||', '+', '-', '*', '/',
  'VAR ', 'RETURN ', 'COUNTROWS(', 'DISTINCTCOUNT(', 'FILTER(', 'ALL(', 'SUMX(', 'RELATED('];

/** Smart punctuation from keyboards would be a syntax error. */
function straighten(field: HTMLInputElement | HTMLTextAreaElement) {
  const clean = field.value.replace(/[‘’]/g, "'").replace(/[“”]/g, '"');
  if (clean === field.value) return;
  const at = field.selectionStart;
  field.value = clean;
  field.setSelectionRange(at, at);
}

const plain = { autocomplete: 'off', autocorrect: 'off', autocapitalize: 'off', spellcheck: 'false' };

export interface Editor { el: HTMLElement; area: HTMLTextAreaElement; set(text: string): void }

export function editor(label: string, initial: string, changed: (text: string) => void, run?: () => void, dax = false): Editor {
  const area = h('textarea', { ...plain, rows: 6, class: 'sql' });
  area.value = initial;
  const input = () => { straighten(area); changed(area.value); };
  area.addEventListener('input', input);
  area.addEventListener('keydown', (e) => {
    if (run && e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
      e.preventDefault();
      run();
    }
  });
  const insert = (snippet: string) => {
    area.setRangeText(snippet, area.selectionStart, area.selectionEnd, 'end');
    area.focus();
    input();
  };
  const el = h('div', { class: 'editor' },
    h('label', {}, h('span', {}, label), area),
    h('div', { class: 'snippets', role: 'group', 'aria-label': dax ? 'Insert DAX' : 'Insert SQL' },
      (dax ? daxSnippets : snippets).map((s) => h('button', { type: 'button', class: 'quiet', onpointerdown: (e: Event) => e.preventDefault(), onclick: () => insert(s) }, s.trim()))),
    run && h('p', { class: 'small keys' }, 'Ctrl+Enter or Cmd+Enter runs.'),
  );
  return { el, area, set: (text) => { area.value = text; input(); } };
}

export interface AnswerInput {
  el: HTMLElement;
  editor?: Editor;
  answer(): Answer;
  /** Sets the choices of a "build" or "order" question, as indices joined by commas. */
  pick?(picks: string): void;
}

export function question(
  key: string,
  exercise: Exercise,
  options: { initial?: Answer; changed?: (a: Answer) => void; run?: () => void; heading?: 'h2' | 'p' } = {},
): AnswerInput {
  const { initial, changed, run } = options;
  const gapCount = exercise.type === 'blank' ? exercise.template!.split('___').length - 1 : 0;
  let choice = Number(draft(`${key}:choice`) ?? initial?.choice ?? -1);
  let edit: Editor | undefined;
  const gaps: HTMLInputElement[] = [];
  let number: HTMLInputElement | undefined;
  let interactive: { el: HTMLElement; set(picks: string): void } | undefined;
  let picks = exercise.type === 'build' || exercise.type === 'order' ? draft(key) ?? initial?.text ?? '' : '';
  const answer = (): Answer => ({ text: edit?.area.value ?? number?.value ?? picks, blanks: gaps.map((g) => g.value), choice });
  const notify = () => changed?.(answer());
  const el = h('div', { class: 'question' }, h(options.heading ?? 'h2', { class: 'prompt', tabindex: -1 }, rich(exercise.prompt)));
  add(el, figures(exercise));

  if (exercise.type === 'number') {
    if (exercise.sql) el.append(codeBlock(exercise.sql));
    const input = h('input', { ...plain, class: 'sql', type: 'text', inputmode: 'decimal' });
    input.value = draft(key) ?? initial?.text ?? '';
    input.addEventListener('input', () => { setDraft(key, input.value); notify(); });
    input.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); run?.(); } });
    number = input;
    el.append(h('label', {}, h('span', {}, exercise.unit ? `Your answer (${exercise.unit})` : 'Your answer'), input));
  } else if (exercise.type === 'write' || exercise.type === 'fix') {
    edit = editor(exercise.type === 'fix' ? 'Fix this SQL' : 'Your SQL', draft(key) ?? initial?.text ?? exercise.starter ?? '',
      (text) => { setDraft(key, text); notify(); }, run);
    el.append(edit.el);
  } else if (exercise.type === 'dax') {
    edit = editor('Your DAX measure', draft(key) ?? initial?.text ?? exercise.starter ?? '', (text) => { setDraft(key, text); notify(); }, run, true);
    add(el, [measureContext(exercise), edit.el]);
  } else if (exercise.type === 'build' || exercise.type === 'order') {
    const changedPicks = (next: string) => {
      picks = next;
      setDraft(key, next);
      // Closes the feedback panel, as typing does.
      el.dispatchEvent(new Event('input'));
      notify();
    };
    interactive = (exercise.type === 'build' ? buildInput : orderInput)(exercise, picks, changedPicks);
    el.append(interactive.el);
  } else if (exercise.type === 'blank') {
    el.append(codeBlock(exercise.template!));
    for (let i = 0; i < gapCount; i++) {
      const gap = h('input', { ...plain, class: 'sql', type: 'text' });
      gap.value = draft(`${key}:${i}`) ?? initial?.blanks[i] ?? '';
      gap.addEventListener('input', () => { straighten(gap); setDraft(`${key}:${i}`, gap.value); notify(); });
      gap.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); run?.(); } });
      gaps.push(gap);
      el.append(h('label', {}, h('span', {}, `Gap ${i + 1}`), gap));
    }
  } else {
    if (exercise.sql) el.append(codeBlock(exercise.sql));
    el.append(h('fieldset', { class: 'options' }, h('legend', { class: 'hidden' }, 'Answer'),
      exercise.options!.map((o, i) => {
        const radio = h('input', { type: 'radio', name: key, value: i });
        radio.checked = choice === i;
        radio.addEventListener('change', () => { choice = i; setDraft(`${key}:choice`, String(i)); notify(); });
        return h('label', { class: 'option' }, radio, h('span', {}, rich(o.text)));
      })));
  }
  const made = interactive;
  return { el, editor: edit, answer, pick: made && ((next) => made.set(next)) };
}

/** One table of the schema: every row, or the first page of a long table and a button for the rest. */
function schemaTable(dataset: ReturnType<typeof datasetOf>, t: TableInfo, open: boolean) {
  const count = h('span', { class: 'small' }, rowsLabel(t.rows.rows.length, t.total));
  const body = h('div', { class: 'stack' });
  const toggle = h('button', { type: 'button', class: 'outline table-toggle', 'aria-expanded': String(open) }, h('span', { class: 'strong' }, t.name), count);
  const show = (rows: QueryResult) => {
    count.textContent = rowsLabel(rows.rows.length, t.total);
    const more = rows.rows.length < t.total && h('button', {
      type: 'button',
      class: 'outline',
      onclick: () => {
        more && (more.disabled = true);
        runner.run({ kind: 'table', dataset, name: t.name }).then(show, (e: Error) => body.append(h('p', { class: 'error' }, e.message)));
      },
    }, `Show all ${t.total} rows`);
    fill(body,
      h('p', { class: 'mono small' }, t.columns.join(', ')),
      resultTable(rows, t.name, rows.rows.length, false),
      more);
  };
  show(t.rows);
  body.hidden = !open;
  toggle.addEventListener('click', () => {
    body.hidden = !body.hidden;
    toggle.setAttribute('aria-expanded', String(!body.hidden));
  });
  return h('section', { class: 'schema-table', 'data-table': t.name }, h('h3', {}, toggle), body);
}

const schemaTables = (dataset: ReturnType<typeof datasetOf>) => {
  const tables = h('div', { class: 'stack', role: 'status' }, h('p', {}, 'Loading...'));
  runner.run({ kind: 'schema', dataset }).then(
    (list) => fill(tables,
      h('p', { class: 'small' }, 'Tap a table name to open or close it. Wide tables scroll sideways.'),
      list.map((t, i) => schemaTable(dataset, t, i === 0))),
    (e: Error) => fill(tables, h('p', {}, e.message)),
  );
  return tables;
};

/** The schema as a part of the page, for the second pane of wide screens. [load] is called only when it shows. */
export function schemaPane(exercise: Pick<Exercise, 'dataset'>) {
  const dataset = datasetOf(exercise as Exercise);
  const el = h('section', { class: 'panel schema-pane', 'aria-label': 'Schema' });
  let loaded = false;
  return {
    el,
    load() {
      if (loaded) return;
      loaded = true;
      fill(el, h('h2', {}, 'Schema'), h('p', {}, dataset.description), schemaTables(dataset));
    },
  };
}

export function schemaButton(exercise: Pick<Exercise, 'dataset'>) {
  const dataset = datasetOf(exercise as Exercise);
  return h('button', {
    type: 'button',
    class: 'quiet schema-open',
    onclick: () => dialog('Schema', (close) => [
      h('p', {}, dataset.description), schemaTables(dataset),
      h('div', { class: 'row end dialog-close' }, h('button', { onclick: close }, 'Close')),
    ]),
  }, 'Schema');
}
