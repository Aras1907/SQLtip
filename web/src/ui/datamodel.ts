/** The data model of a Power BI task: relationships, measures and every table, with all of its rows within reach. */
import { datasetOf, type Exercise } from '../content';
import { codeBlock, dialog, fill, h, resultTable } from './dom';
import { runner } from './context';
import { schemaButton, schemaPane } from './question';

const PREVIEW_ROWS = 50;

type Referenced = Pick<Exercise, 'dataset' | 'measures'>;

function table(name: string, columns: string[], rows: Parameters<typeof resultTable>[0]) {
  const count = rows.rows.length;
  const body = h('div', {});
  const show = (all: boolean) => fill(body, resultTable(
    all ? rows : { ...rows, rows: rows.rows.slice(0, PREVIEW_ROWS) }, `Rows of ${name}`, Infinity, false));
  show(false);
  const more = count > PREVIEW_ROWS && h('button', {
    type: 'button',
    class: 'quiet',
    onclick: (event: Event) => {
      show(true);
      shown.textContent = `${count} rows`;
      (event.currentTarget as HTMLElement).remove();
    },
  }, `Show all ${count} rows`);
  const shown = h('p', { class: 'small' }, count > PREVIEW_ROWS ? `${count} rows, the first ${PREVIEW_ROWS} shown` : `${count} rows`);
  return h('section', {}, h('h3', {}, name), h('p', { class: 'mono small' }, columns.join(' · ')), shown, body, more);
}

function content(exercise: Referenced) {
  const dataset = datasetOf(exercise as Exercise);
  const model = dataset.model!;
  const tables = h('div', { class: 'stack', role: 'status' }, h('p', {}, 'Loading...'));
  runner.run({ kind: 'tables', dataset }).then(
    (list) => fill(tables, list.map((t) => table(t.name, t.columns, t.rows))),
    (e: Error) => fill(tables, h('p', {}, e.message)),
  );
  return [
    h('p', {}, dataset.description),
    h('section', {},
      h('h3', {}, 'Relationships (many to one, filters flow from the one side)'),
      h('ul', { class: 'mono small answer' }, model.relationships.map((r) => h('li', {}, `${r.from} \u2192 ${r.to}`))),
      model.dateTable ? h('p', { class: 'small' }, `Date table: ${model.dateTable.split('[')[0]}`) : null),
    exercise.measures?.length ? h('section', {},
      h('h3', {}, 'Measures'),
      exercise.measures.map((m) => codeBlock(`${m.name} = ${m.dax}`, true))) : null,
    tables,
  ];
}

const modelled = (exercise: Referenced) => datasetOf(exercise as Exercise).model !== undefined;

/** The second pane of wide screens: the data model for Power BI, the schema otherwise. */
export function referencePane(exercise: Referenced): ReturnType<typeof schemaPane> {
  if (!modelled(exercise)) return schemaPane(exercise);
  const el = h('section', { class: 'panel schema-pane', 'aria-label': 'Data model' });
  let loaded = false;
  return {
    el,
    load() {
      if (loaded) return;
      loaded = true;
      fill(el, h('h2', {}, 'Data model'), content(exercise));
    },
  };
}

export function referenceButton(exercise: Referenced) {
  if (!modelled(exercise)) return schemaButton(exercise);
  return h('button', {
    type: 'button',
    class: 'quiet schema-open',
    onclick: () => dialog('Data model', (close) => [
      content(exercise),
      h('div', { class: 'row end' }, h('button', { onclick: close }, 'Close')),
    ]),
  }, 'Data model');
}
