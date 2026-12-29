/** The data table and chart that belong to a question. Charts are SVG without inline styles (CSP). */
import { datasetOf, type ChartSpec, type Exercise } from '../content';
import { buildChart, type ChartData } from '../engine/charts';
import type { QueryResult } from '../engine/database';
import { formatNumber } from '../engine/numbers';
import { runner } from './context';
import { fill, h, resultTable } from './dom';

/** Content queries never change, so each runs once. */
const cache = new Map<string, Promise<QueryResult>>();
function query(exercise: Exercise, sql: string) {
  const dataset = datasetOf(exercise);
  const key = `${dataset.id}\n${sql}`;
  let result = cache.get(key);
  if (!result) {
    result = runner.run({ kind: 'query', dataset, sql });
    cache.set(key, result);
    result.catch(() => cache.delete(key));
  }
  return result;
}

function load(exercise: Exercise, sql: string, show: (result: QueryResult) => Node) {
  const el = h('div', {}, h('p', { class: 'small' }, 'Loading...'));
  query(exercise, sql).then((r) => fill(el, show(r)), (e: Error) => fill(el, h('p', { class: 'error' }, e.message)));
  return el;
}

export const chartFigure = (exercise: Exercise, chart: ChartSpec) => load(exercise, chart.sql, (r) => figure(chart, buildChart(chart, r)));

export function figures(exercise: Exercise) {
  const { data, chart } = exercise;
  return [
    data ? load(exercise, data, (r) => resultTable(r, 'Data')) : null,
    chart ? chartFigure(exercise, chart) : null,
  ];
}

function s(tag: string, attributes: Record<string, string | number>, text?: string) {
  const el = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [name, value] of Object.entries(attributes)) el.setAttribute(name, String(value));
  if (text !== undefined) el.textContent = text;
  return el;
}

const WIDTH = 320;
const HEIGHT = 210;
/** Rough width of one character of the 11px chart font. */
const CHAR = 6.4;
const MAX_VALUED_BARS = 10;

function figure(spec: ChartSpec, data: ChartData) {
  const svg = s('svg', { viewBox: `0 0 ${WIDTH} ${HEIGHT}`, role: 'img', 'aria-label': data.description, class: `chart chart-${spec.kind}` });
  const left = Math.max(...data.yTicks.map((t) => formatNumber(t).length)) * CHAR + 8;
  const right = WIDTH - 8;
  // Bars carry their values, so that they can be read exactly; values too wide for a bar are turned upright.
  const valued = (spec.kind === 'bar' || spec.kind === 'histogram') && data.points.length <= MAX_VALUED_BARS;
  const widest = valued ? Math.max(0, ...data.points.map((p) => formatNumber(p.y).length)) * CHAR : 0;
  const upright = widest > (right - left) / Math.max(1, data.points.length);
  const top = upright ? widest + 8 : 18;
  const bottom = HEIGHT - 34;
  const low = data.yTicks[0];
  const span = data.yTicks[data.yTicks.length - 1] - low;
  const y = (v: number) => bottom - ((v - low) / span) * (bottom - top);
  for (const tick of data.yTicks) {
    svg.append(
      s('line', { x1: left, x2: right, y1: y(tick), y2: y(tick), class: 'grid' }),
      s('text', { x: left - 4, y: y(tick) + 4, 'text-anchor': 'end' }, formatNumber(tick)),
    );
  }
  svg.append(s('line', { x1: left, x2: left, y1: top, y2: bottom, class: 'axis' }));
  const zero = y(Math.max(low, 0));
  if (spec.kind === 'scatter') {
    const first = data.xTicks[0];
    const width = data.xTicks[data.xTicks.length - 1] - first;
    const x = (v: number) => left + 8 + ((v - first) / width) * (right - left - 8);
    for (const tick of data.xTicks) svg.append(s('text', { x: x(tick), y: bottom + 15, 'text-anchor': 'middle' }, formatNumber(tick)));
    for (const p of data.points) svg.append(s('circle', { cx: x(p.x), cy: y(p.y), r: 3, class: 'mark point' }));
  } else {
    const slot = (right - left) / Math.max(1, data.points.length);
    const centre = (i: number) => left + slot * (i + 0.5);
    // Labels go on two rows when they are wide, and only every few when that is not enough.
    const needed = Math.max(1, Math.ceil((Math.max(0, ...data.points.map((p) => p.label.length)) * CHAR + 4) / slot));
    const rows = needed > 1 ? 2 : 1;
    const every = Math.max(1, Math.ceil(needed / rows));
    data.points.forEach((p, i) => {
      if (i % every) return;
      const half = (p.label.length * CHAR) / 2;
      const at = Math.min(Math.max(centre(i), half), WIDTH - half);
      svg.append(s('text', { x: at, y: bottom + 14 + ((i / every) % rows) * 13, 'text-anchor': 'middle' }, p.label));
    });
    if (spec.kind === 'line') {
      svg.append(s('polyline', { points: data.points.map((p, i) => `${centre(i)},${y(p.y)}`).join(' '), class: 'line' }));
      data.points.forEach((p, i) => svg.append(s('circle', { cx: centre(i), cy: y(p.y), r: 2.5, class: 'mark' })));
    } else {
      const width = spec.kind === 'histogram' ? slot - 1 : slot * 0.65;
      data.points.forEach((p, i) => {
        const end = y(p.y);
        svg.append(s('rect', { x: centre(i) - width / 2, y: Math.min(end, zero), width, height: Math.abs(zero - end), class: 'mark' }));
        if (!valued) return;
        const above = Math.min(end, zero) - 4;
        svg.append(s('text', upright
          ? { x: centre(i), y: above + 4, transform: `rotate(-90 ${centre(i)} ${above})` }
          : { x: centre(i), y: above, 'text-anchor': 'middle' }, formatNumber(p.y)));
      });
    }
  }
  // Title and axis names are ordinary text, so they follow the font size.
  return h('figure', {},
    h('figcaption', { class: 'strong' }, spec.title),
    h('p', { class: 'small', 'aria-hidden': 'true' }, `\u2191 ${spec.y}`),
    svg,
    h('p', { class: 'small x-title', 'aria-hidden': 'true' }, `${spec.x} \u2192`));
}
