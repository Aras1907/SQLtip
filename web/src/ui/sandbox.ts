import { datasets } from '../content';
import { app, draft, runner, setDraft, type View } from './context';
import { fill, h, resultTable, rich } from './dom';
import { editor, schemaButton, schemaPane } from './question';
import { twoPanes } from './game';

export function sandbox(): View {
  const dataset = datasets.get('shop')!;
  let busy = false;
  const out = h('div', { class: 'stack', role: 'status' });
  const button = h('button', { onclick: () => void run() }, 'Run');
  const input = editor('Your SQL', draft('sandbox') ?? 'SELECT * FROM products', (t) => setDraft('sandbox', t), () => void run());
  const draw = () => {
    const o = app.sandbox;
    fill(out, o ? [
      h('p', { class: o.failed ? 'error' : '' }, rich((o.failed ? 'Error: ' : '') + o.message)),
      o.result ? resultTable(o.result, 'Result table', 100, false) : null,
    ] : null);
  };

  async function run() {
    if (busy) return;
    busy = true;
    button.disabled = true;
    button.textContent = 'Running...';
    fill(out);
    try {
      app.sandbox = await runner.run({ kind: 'sandbox', dataset, sql: input.area.value });
    } catch (e) {
      app.sandbox = { message: (e as Error).message, failed: true };
    }
    busy = false;
    button.disabled = false;
    button.textContent = 'Run';
    draw();
  }

  draw();
  const schema = schemaPane({ dataset: 'shop' });
  const wide = twoPanes();
  const showSchema = () => { if (wide.matches) schema.load(); };
  wide.addEventListener('change', showSchema);
  showSchema();
  const el = h('div', { class: 'panes' },
    h('p', {}, 'Try anything. Every run starts from a fresh copy of the shop database.'),
    h('div', { class: 'task stack' },
      input.el,
      h('div', { class: 'row' }, button, h('button', { class: 'outline', onclick: () => input.set('') }, 'Clear'), schemaButton({ dataset: 'shop' }))),
    h('div', { class: 'side stack' }, out, schema.el));
  return { title: 'Sandbox', el, destroy: () => wide.removeEventListener('change', showSchema) };
}
