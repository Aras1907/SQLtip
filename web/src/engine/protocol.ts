import type { Dataset, Exercise } from '../content';
import type { Answer } from '../progress/exams';
import type { QueryResult, TableInfo } from './database';
import type { Grade } from './grader';

export type Request =
  | { kind: 'grade'; exercise: Exercise; dataset: Dataset; answer: Answer }
  | { kind: 'sandbox'; dataset: Dataset; sql: string }
  | { kind: 'schema'; dataset: Dataset }
  | { kind: 'table'; dataset: Dataset; name: string }
  | { kind: 'query'; dataset: Dataset; sql: string }
  | { kind: 'tables'; dataset: Dataset };

/** A whole table of a data model. */
export interface ModelTable { name: string; columns: string[]; rows: QueryResult }

export interface SandboxOutput { message: string; result?: QueryResult; failed?: boolean }
export type Response<R extends Request> = R extends { kind: 'grade' } ? Grade : R extends { kind: 'sandbox' } ? SandboxOutput : R extends { kind: 'query' | 'table' } ? QueryResult : R extends { kind: 'tables' } ? ModelTable[] : TableInfo[];
