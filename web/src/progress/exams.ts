import type { Exam, Exercise } from '../content';
import type { Grade } from '../engine/grader';

/** A running exam. The deadline is a wall-clock time, so it survives reloads. */
export interface ExamSession { examId: string; deadline: number; index: number; answers: Record<string, Answer> }
/** What the user entered: SQL text, the gaps of a blank question, or a chosen option. */
export interface Answer { text: string; blanks: string[]; choice: number }
export interface QuestionResult { id: string; answer: Answer; code: string; message: string }
export interface ExamResult { examId: string; percent: number; passed: boolean; timedOut: boolean; questions: QuestionResult[] }

export const noAnswer = (): Answer => ({ text: '', blanks: [], choice: -1 });
export const start = (exam: Exam, now: number): ExamSession => ({ examId: exam.id, deadline: now + exam.minutes * 60_000, index: 0, answers: {} });
export const remainingMs = (s: ExamSession, now: number) => Math.max(0, s.deadline - now);
export const expired = (s: ExamSession, now: number) => now >= s.deadline;
export const percent = (correct: number, total: number) => (total === 0 ? 0 : Math.floor((correct * 100) / total));

export async function score(
  exam: Exam,
  session: ExamSession,
  grade: (question: Exercise, answer: Answer) => Promise<Grade>,
  timedOut: boolean,
): Promise<ExamResult> {
  const questions: QuestionResult[] = [];
  for (const q of exam.questions) {
    const answer = session.answers[q.id] ?? noAnswer();
    const g = await grade(q, answer);
    questions.push({ id: q.id, answer, code: g.code, message: g.message });
  }
  const result = percent(questions.filter((q) => q.code === 'CORRECT').length, questions.length);
  return { examId: exam.id, percent: result, passed: result >= exam.passPercent, timedOut, questions };
}
