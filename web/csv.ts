/** Makes the CSV files of the Power BI course data from content/, so that there is never a second copy of it. */
import { readFileSync } from 'node:fs';
import sqlite3InitModule from '@sqlite.org/sqlite-wasm';
import type { Plugin } from 'vite';

export const cell = (value: unknown) => {
  const text = value === null || value === undefined ? '' : String(value);
  return /[",\r\n]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
};

/** File name to text for every table of the "retail" dataset, without its variants. */
export async function csvFiles(): Promise<Map<string, string>> {
  const content = JSON.parse(readFileSync(new URL('../content/datasets.json', import.meta.url), 'utf8'));
  const dataset = content.datasets.find((d: { id: string }) => d.id === 'retail');
  const sqlite = await sqlite3InitModule();
  const db = new sqlite.oo1.DB(':memory:');
  try {
    db.exec(dataset.schema);
    db.exec(dataset.data);
    const tables = db.selectValues("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name") as string[];
    return new Map(tables.map((table) => {
      const columns: string[] = [];
      const rows: unknown[][] = [];
      db.exec({ sql: `SELECT * FROM "${table}"`, columnNames: columns, rowMode: 'array', resultRows: rows as never });
      return [`${table}.csv`, [columns, ...rows].map((r) => r.map(cell).join(',')).join('\r\n') + '\r\n'];
    }));
  } finally {
    db.close();
  }
}

/** Serves the files under data/ in development and writes them into the build. */
export function courseData(): Plugin {
  return {
    name: 'sqltip-course-data',
    async generateBundle() {
      for (const [name, source] of await csvFiles()) this.emitFile({ type: 'asset', fileName: `data/${name}`, source });
    },
    configureServer(server) {
      server.middlewares.use('/data', (request, response, next) => {
        void csvFiles().then((files) => {
          const text = files.get((request.url ?? '').slice(1));
          if (text === undefined) return next();
          response.setHeader('Content-Type', 'text/csv; charset=utf-8');
          response.end(text);
        }, next);
      });
    },
  };
}
