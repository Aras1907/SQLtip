/** The schema viewer: every row of the base data, and a label that says when a table is cut. */
import { describe, expect, it } from 'vitest';
import { datasets } from '../src/content';
import { Database, PAGE_ROWS, rowsLabel } from '../src/engine/database';
import { sqlite } from './sqlite';

describe('schema', () => {
  it.each([...datasets.keys()])('%s: shows the first page of every table and counts all of it', (id) => {
    new Database(sqlite, datasets.get(id)!).use((db) => {
      for (const t of db.schema()) {
        const all = db.run(`SELECT * FROM "${t.name}"`, undefined, 100_000)!.rows;
        expect(t.total, t.name).toBe(all.length);
        expect(t.rows.rows, t.name).toEqual(all.slice(0, PAGE_ROWS));
        expect(db.table(t.name).rows, t.name).toEqual(all);
      }
    });
  });

  it('gives all 400 rows of the longest table', () => {
    new Database(sqlite, datasets.get('product')!).use((db) => {
      const experiment = db.schema().find((t) => t.name === 'experiment')!;
      expect([experiment.rows.rows.length, experiment.total, db.table('experiment').rows.length]).toEqual([50, 400, 400]);
    });
  });

  it('says how much of a table is shown', () => {
    expect([rowsLabel(9, 9), rowsLabel(1, 1), rowsLabel(0, 0), rowsLabel(50, 385), rowsLabel(385, 385)])
      .toEqual(['9 rows', '1 row', '0 rows', 'First 50 of 385 rows', '385 rows']);
  });
});
