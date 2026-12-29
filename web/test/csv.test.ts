/** The CSV files offered with the Power BI course are made from content/, table by table. */
import { describe, expect, it } from 'vitest';
import { cell, csvFiles } from '../csv.ts';
import { datasets } from '../src/content';
import { Database } from '../src/engine/database';
import { sqlite } from './sqlite';

describe('course data as CSV', () => {
  it('has every table of the Power BI data with all its rows', async () => {
    const files = await csvFiles();
    expect([...files.keys()].sort()).toEqual(['Customer.csv', 'Dates.csv', 'Product.csv', 'Sales.csv', 'Store.csv']);
    new Database(sqlite, datasets.get('retail')!).use((db) => {
      for (const [name, text] of files) {
        const table = db.run(`SELECT * FROM "${name.slice(0, -4)}"`, undefined, Infinity)!;
        const lines = text.trimEnd().split('\r\n');
        expect(lines[0]).toBe(table.columns.join(','));
        expect(lines).toHaveLength(table.rows.length + 1);
        expect(lines.at(-1)).toBe(table.rows.at(-1)!.v.join(','));
      }
    });
  });

  it('quotes what a CSV reader would otherwise split', () => {
    expect(['a,b', 'say "hi"', 'two\nlines', 'plain'].map(cell)).toEqual(['"a,b"', '"say ""hi"""', '"two\nlines"', 'plain']);
  });

  it('uses only example.com addresses', async () => {
    const emails = (await csvFiles()).get('Customer.csv')!.match(/[^,\s]+@[^,\s]+/g)!;
    expect(emails.length).toBeGreaterThan(0);
    expect(emails.filter((e) => !e.endsWith('@example.com'))).toEqual([]);
  });
});
