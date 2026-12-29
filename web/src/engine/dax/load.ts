/** Reads a dataset's tables out of SQLite into the model measures are evaluated on. */
import type { Dataset } from '../../content';
import type { Database } from '../database';
import { Model, type Scalar, type Table } from './model';

export function daxModel(db: Database, dataset: Dataset): Model {
  const tables: Table[] = db.tableNames().map((name) => ({
    name,
    columns: db.columns(name),
    types: [],
    rows: db.run(`SELECT * FROM "${name}"`, 10_000, 20_000)!.rows.map((r) => r.v.map((v) => (typeof v === 'bigint' ? Number(v) : v) as Scalar)),
  }));
  return new Model(tables, dataset.model ?? { relationships: [] });
}
