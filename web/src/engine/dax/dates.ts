/** Calendar arithmetic on ISO dates, for DATEADD and friends. */
const ms = 86_400_000;
export const dayNumber = (iso: string) => Date.UTC(+iso.slice(0, 4), +iso.slice(5, 7) - 1, +iso.slice(8, 10)) / ms;
export const isoOf = (n: number) => new Date(n * ms).toISOString().slice(0, 10);
const lastOfMonth = (year: number, month0: number) => new Date(Date.UTC(year, month0 + 1, 0)).getUTCDate();

/** Moves a date by whole months, keeping the day where the month has it. */
export function addMonths(iso: string, months: number): string {
  const total = +iso.slice(0, 4) * 12 + +iso.slice(5, 7) - 1 + months;
  const year = Math.floor(total / 12);
  const month0 = total - year * 12;
  const day = Math.min(+iso.slice(8, 10), lastOfMonth(year, month0));
  return isoOf(Date.UTC(year, month0, day) / ms);
}

export const monthStart = (iso: string) => `${iso.slice(0, 7)}-01`;
export const monthEnd = (iso: string) => `${iso.slice(0, 7)}-${lastOfMonth(+iso.slice(0, 4), +iso.slice(5, 7) - 1)}`;
export const isMonthStart = (iso: string) => iso.slice(8) === '01';
export const isMonthEnd = (iso: string) => iso === monthEnd(iso);
