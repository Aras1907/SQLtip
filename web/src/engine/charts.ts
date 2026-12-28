import type { ChartSpec } from '../content';
import type { QueryResult, Value } from './database';
import { formatNumber } from './numbers';

export interface ChartPoint { label: string; x: number; y: number }
/** What both platforms draw: the points, the axis values and a text version of the chart. */
export interface ChartData { points: ChartPoint[]; yTicks: number[]; xTicks: number[]; description: string }

/** Round axis values covering [min]..[max]. With [fixed] the axis starts exactly at [min]. */
export function ticks(min: number, max: number, fixed: boolean): number[] {
  const top = max > min ? max : min + 1;
  const raw = (top - min) / 4;
  const magnitude = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].find((s) => s * magnitude >= raw * (1 - 1e-9))! * magnitude;
  const start = fixed ? min : Math.floor(min / step) * step;
  const out = [start];
  while (out[out.length - 1] < top - step * 1e-9) out.push(start + out.length * step);
  return out;
}

const names = { bar: 'Bar chart', line: 'Line chart', scatter: 'Scatter chart', histogram: 'Histogram' };

export function buildChart(spec: ChartSpec, result: QueryResult): ChartData {
  const number = (v: Value) => (typeof v === 'number' || typeof v === 'bigint' ? Number(v) : 0);
  const scatter = spec.kind === 'scatter';
  const points = result.rows.map((row, i) => {
    const first = row.v[0];
    const label = typeof first === 'number' || typeof first === 'bigint' ? formatNumber(Number(first)) : row.t[0];
    return { label, x: scatter ? number(first) : i, y: number(row.v[1]) };
  });
  const values = points.map((p) => p.y);
  const low = values.length ? Math.min(...values) : 0;
  const high = values.length ? Math.max(...values) : 0;
  const yTicks = spec.yMin !== undefined ? ticks(spec.yMin, high, true)
    : scatter ? ticks(low, high, false) : ticks(Math.min(0, low), Math.max(0, high), false);
  const xs = points.map((p) => p.x);
  const xTicks = scatter ? ticks(xs.length ? Math.min(...xs) : 0, xs.length ? Math.max(...xs) : 0, false) : [];
  const data = scatter
    ? `Points: ${points.map((p) => `(${formatNumber(p.x)}, ${formatNumber(p.y)})`).join('; ')}`
    : `Data: ${points.map((p) => `${p.label}: ${formatNumber(p.y)}`).join('; ')}`;
  const description = `${names[spec.kind]}: ${spec.title}. Horizontal axis: ${spec.x}. Vertical axis: ${spec.y}, ` +
    `from ${formatNumber(yTicks[0])} to ${formatNumber(yTicks[yTicks.length - 1])}. ${data}.`;
  return { points, yTicks, xTicks, description };
}
