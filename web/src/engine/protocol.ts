import type { Dataset, Exercise } from '../content';
import type { Answer } from '../progress/exams';
import type { QueryResult, TableInfo } from './database';
import type { Grade } from './grader';

export type Request =
  | { kind: 'grade'; exercise: Exercise; dataset: Dataset; answer: Answer }
  | { kind: 'sandbox'; dataset: Dataset; sql: string }
  | { kind: 'schema'; dataset: Dataset };

export interface SandboxOutput { message: string; result?: QueryResult; failed?: boolean }
export type Response<R extends Request> = R extends { kind: 'grade' } ? Grade : R extends { kind: 'sandbox' } ? SandboxOutput : TableInfo[];
