/**
 * 5-field cron expressions ("minute hour day-of-month month day-of-week"), as in
 * Unix cron: `*`, numbers, ranges `a-b`, steps `* /n` and `a-b/n`, lists `a,b`,
 * month/day names (`jan`, `mon`) and the macros `@hourly`, `@daily`, `@weekly`,
 * `@monthly`, `@yearly`. Day-of-week 0 and 7 are both Sunday. When both day
 * fields are restricted, a day matches if EITHER matches (classic cron rule).
 *
 * Keep in sync with `android/.../triggers/Cron.kt`.
 */

export const CRON_MACROS: Record<string, string> = {
  "@yearly": "0 0 1 1 *",
  "@annually": "0 0 1 1 *",
  "@monthly": "0 0 1 * *",
  "@weekly": "0 0 * * 0",
  "@daily": "0 0 * * *",
  "@midnight": "0 0 * * *",
  "@hourly": "0 * * * *",
};

const MONTHS = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"];
const DAYS = ["sun", "mon", "tue", "wed", "thu", "fri", "sat"];

interface FieldSpec { name: string; min: number; max: number; names?: string[]; namesFrom?: number }

const FIELDS: FieldSpec[] = [
  { name: "dakika", min: 0, max: 59 },
  { name: "saat", min: 0, max: 23 },
  { name: "ayın günü", min: 1, max: 31 },
  { name: "ay", min: 1, max: 12, names: MONTHS, namesFrom: 1 },
  { name: "haftanın günü", min: 0, max: 7, names: DAYS, namesFrom: 0 },
];

export interface CronSchedule {
  minutes: Set<number>;
  hours: Set<number>;
  days: Set<number>;
  months: Set<number>;
  weekdays: Set<number>; // 0 = Sunday
  dayRestricted: boolean;
  weekdayRestricted: boolean;
}

export class CronError extends Error {}

/** Expands macros and lower-cases; returns the canonical 5-field text. */
export function normalizeCron(expr: string): string {
  const e = expr.trim().toLowerCase().replace(/\s+/g, " ");
  return CRON_MACROS[e] ?? e;
}

export function parseCron(expr: string): CronSchedule {
  const parts = normalizeCron(expr).split(" ");
  if (parts.length !== 5) throw new CronError("cron ifadesi 5 alan olmalı: 'dakika saat gün ay haftanın-günü', ör. '*/15 9-18 * * mon-fri'");
  const sets = parts.map((p, i) => parseField(p, FIELDS[i]!));
  const weekdays = new Set([...sets[4]!].map((d) => (d === 7 ? 0 : d)));
  return {
    minutes: sets[0]!, hours: sets[1]!, days: sets[2]!, months: sets[3]!, weekdays,
    dayRestricted: parts[2] !== "*" && !parts[2]!.startsWith("*/"),
    weekdayRestricted: parts[4] !== "*" && !parts[4]!.startsWith("*/"),
  };
}

function parseField(text: string, f: FieldSpec): Set<number> {
  const out = new Set<number>();
  for (const item of text.split(",")) {
    const [rangeText, stepText] = item.split("/");
    if (rangeText === undefined || rangeText === "" || item.split("/").length > 2) throw new CronError(`${f.name} alanı geçersiz: '${text}'`);
    let step = 1;
    if (stepText !== undefined) {
      if (!/^\d+$/.test(stepText) || Number(stepText) === 0) throw new CronError(`${f.name} alanında adım geçersiz: '${item}'`);
      step = Number(stepText);
    }
    let lo: number, hi: number;
    if (rangeText === "*") {
      lo = f.min; hi = f.max;
    } else if (rangeText.includes("-")) {
      const [a, b] = rangeText.split("-");
      lo = value(a!, f); hi = value(b!, f);
      if (lo > hi) throw new CronError(`${f.name} aralığı ters: '${rangeText}'`);
    } else {
      lo = value(rangeText, f);
      hi = stepText !== undefined ? f.max : lo;
    }
    for (let v = lo; v <= hi; v += step) out.add(v);
  }
  return out;
}

function value(text: string, f: FieldSpec): number {
  let n: number;
  if (/^\d+$/.test(text)) n = Number(text);
  else {
    const idx = f.names?.indexOf(text) ?? -1;
    if (idx < 0) throw new CronError(`${f.name} alanında bilinmeyen değer: '${text}'`);
    n = idx + (f.namesFrom ?? 0);
  }
  if (n < f.min || n > f.max) throw new CronError(`${f.name} ${f.min}-${f.max} arasında olmalı: '${text}'`);
  return n;
}

function dayMatches(s: CronSchedule, d: Date): boolean {
  const dom = s.days.has(d.getDate());
  const dow = s.weekdays.has(d.getDay());
  if (s.dayRestricted && s.weekdayRestricted) return dom || dow;
  return dom && dow;
}

/** Next local time strictly after `after` that matches, or null within ~5 years. */
export function nextCron(expr: string | CronSchedule, after: Date = new Date()): Date | null {
  const s = typeof expr === "string" ? parseCron(expr) : expr;
  const d = new Date(after.getTime());
  d.setSeconds(0, 0);
  d.setMinutes(d.getMinutes() + 1);
  const limit = after.getTime() + 5 * 366 * 24 * 3600 * 1000;
  while (d.getTime() <= limit) {
    if (!s.months.has(d.getMonth() + 1)) { d.setMonth(d.getMonth() + 1, 1); d.setHours(0, 0, 0, 0); continue; }
    if (!dayMatches(s, d)) { d.setDate(d.getDate() + 1); d.setHours(0, 0, 0, 0); continue; }
    if (!s.hours.has(d.getHours())) { d.setHours(d.getHours() + 1, 0, 0, 0); continue; }
    if (!s.minutes.has(d.getMinutes())) { d.setMinutes(d.getMinutes() + 1, 0, 0); continue; }
    return d;
  }
  return null;
}
