import { unit as findUnit, type Exam, type Track, type Unit } from '../content';
import { get } from '../progress/progress';
import * as rules from '../progress/rules';
import { icon, mascot, svg } from './art';
import { account, repository, type View } from './context';
import { dialog, fill, h } from './dom';
import { accountCard } from './account';
import { bar, hud, stars } from './game';
import { questCard, reviewCard } from './practice';

export const APK_URL = 'https://github.com/Aras1907/SQLtip/releases/latest';

/** Sideways offset of each node along the path, repeating. The same as the app (HomeScreen.kt). */
const wind = [0, 0.6, 1, 0.6, 0, -0.6, -1, -0.6];
const x = (step: number) => 50 + 18 * wind[step % wind.length];

function welcome(track: Track) {
  return h('section', { class: 'welcome', 'aria-label': 'About SQLtip' },
    mascot('happy', 'medium'),
    h('div', {},
      h('h2', {}, track === 'powerbi' ? 'Learn Power BI by doing it' : 'Learn SQL by writing it'),
      h('p', { class: 'small' }, `${track === 'powerbi' ? 'Real tasks' : 'Real queries'}, feedback on every mistake, boss exams. Free, no account needed.`),
      h('div', { class: 'row' },
        h('a', { class: 'button', href: `#/unit/${rules.chapters(track)[0].units[0].id}` }, 'Start learning'),
        h('a', { class: 'button outline', href: APK_URL }, 'Download for Android'))));
}

function trackSwitch(current: Track, choose: (track: Track) => void) {
  const button = (track: Track, label: string) => h('button', {
    type: 'button',
    class: 'segment',
    'aria-pressed': String(current === track),
    'data-track': track,
    onclick: () => choose(track),
  }, label);
  return h('div', { class: 'switch', role: 'group', 'aria-label': 'Course' }, button('sql', 'SQL'), button('analyst', 'Analyst'), button('powerbi', 'Power BI'));
}

interface Step { id: string; accent: string; unit?: Unit; boss?: Exam; index: number; first: boolean }

/** Three whole dots in the space between the node above and this one, so they never run behind a label or bubble. */
const road = (from: number, to: number, done: boolean) =>
  svg('svg', { class: `road${done ? ' done' : ''}`, 'aria-hidden': 'true' },
    ...[1, 2, 3].map((i) => svg('circle', { cx: `${from + ((to - from) * i) / 4}%`, cy: `${i * 25}%`, r: 5 })));

function sheet(step: Step) {
  const p = repository.progress;
  const u = step.unit;
  const reason = rules.lockReason(p, step.id);
  const solved = u ? rules.solvedCount(p, u) : 0;
  const { el } = dialog(u?.title ?? step.boss!.title, (close) => [
    u && !reason ? [
      h('p', {}, `${solved} of ${u.exercises.length} solved`),
      bar(solved, u.exercises.length, 'Level progress'),
      rules.complete(p, u) ? stars(rules.stars(p, u)) : null,
    ] : null,
    u?.advice ? h('p', { class: 'small' }, u.advice) : null,
    reason ? h('p', { class: 'locked-note' }, icon('lock'), reason) : null,
    h('div', { class: 'row end' },
      h('button', { class: 'quiet', onclick: close }, 'Close'),
      !reason && u ? h('a', { class: 'button', href: `#/unit/${u.id}`, autofocus: true },
        solved === 0 ? 'Start' : solved === u.exercises.length ? 'Practise again' : 'Continue') : null),
  ]);
  el.classList.add('sheet', `accent-${step.accent}`);
  el.addEventListener('click', (e) => { if (e.target === el) el.close(); });
}

function node(step: Step, track: Track, current: string | null, before: boolean) {
  const p = repository.progress;
  const { unit: u, boss } = step;
  const locked = rules.lockReason(p, step.id) !== null;
  const done = u ? rules.complete(p, u) : rules.passed(p, step.id);
  const state = done ? 'done' : step.id === current ? 'current' : locked ? 'locked' : 'open';
  const title = u ? `${rules.chapters(track).flatMap((c) => c.units).indexOf(u) + 1}. ${u.title}` : boss!.title;
  const earned = u ? rules.stars(p, u) : 0;
  const record = boss ? get(p.exams, boss.id) : undefined;
  const here = x(step.index);
  const label = [
    title,
    state === 'done' ? (u ? `completed, ${earned} of 3 stars` : 'passed') : state === 'current' ? 'current level' : state,
    record ? `best ${record.best}%` : '',
  ].filter(Boolean).join(', ');

  const face = h('span', { class: 'face' },
    boss
      ? locked && !done ? icon('lock') : [mascot(done ? 'defeated' : 'idle', 'medium', true), done ? h('span', { class: 'prize' }, icon('trophy')) : null]
      : icon(state === 'done' ? 'check' : state === 'locked' ? 'lock' : 'play'));
  const content = [
    h('span', { class: 'spot' },
      state === 'current' ? [
        h('span', { class: 'bubble' }, boss ? 'BOSS' : rules.solvedCount(p, u!) === 0 ? 'START' : 'CONTINUE'),
        h('span', { class: 'pulse' }),
      ] : null,
      face),
    earned ? stars(earned) : null,
    h('span', { class: 'name' }, title),
    record ? h('span', { class: 'name small' }, `Best ${record.best}%`) : null,
  ];
  // An open exam has its own intro screen, so it needs no sheet.
  const control = boss && !locked
    ? h('a', { class: 'node', href: `#/exam/${boss.id}`, 'aria-label': label }, content)
    : h('button', { type: 'button', class: 'node', 'aria-label': label, 'aria-haspopup': 'dialog', onclick: () => sheet(step) }, content);
  return h('li', {
    class: `level pos-${step.index % wind.length} ${state}${step.first ? '' : ' linked'}${boss ? ' boss-level' : ''} accent-${step.accent}`,
    'data-id': step.id,
  },
    !step.first && road(x(step.index - 1), here, before),
    control,
    state === 'current' ? h('span', { class: `guide ${here > 50 ? 'left' : 'right'}` }, mascot('idle', 'small')) : null);
}

function map(track: Track) {
  const p = repository.progress;
  const current = rules.current(p, track);
  let index = 0;
  return h('ol', { class: 'map' }, rules.chapters(track).map((chapter, c) => {
    const accent = chapter.exam?.id ?? 'bronze';
    const total = chapter.units.reduce((n, u) => n + u.exercises.length, 0);
    const done = chapter.units.reduce((n, u) => n + rules.solvedCount(p, u), 0);
    const steps: Step[] = [
      ...chapter.units.map((u, i) => ({ id: u.id, accent, unit: u, index: index++, first: i === 0 })),
      ...(chapter.exam ? [{ id: chapter.exam.id, accent, boss: chapter.exam, index: index++, first: !chapter.units.length }] : []),
    ];
    return [
      h('li', { class: `banner accent-${accent}` },
        h('h2', {}, h('span', {}, `Chapter ${c + 1} · ${chapter.exam?.title.replace(/ exam$/, '') ?? 'Extra'}`), h('span', {}, `${done}/${total}`)),
        bar(done, total, 'Chapter progress')),
      steps.map((s, i) => node(s, track, current, i > 0 && (steps[i - 1].unit ? rules.complete(p, steps[i - 1].unit!) : rules.passed(p, steps[i - 1].id)))),
    ];
  }));
}

export function home(): View {
  const main = h('div', { class: 'stack' });
  // Shown beside the map on wide screens only.
  const side = h('aside', { class: 'side', 'aria-label': 'Today' });
  const el = h('div', { class: 'home' }, main, side);
  const top = h('div', { class: 'top' });
  const draw = () => {
    const active = el.contains(document.activeElement) ? document.activeElement : null;
    const focused = active?.closest('[data-id]')?.getAttribute('data-id');
    const focusedTrack = active?.getAttribute('data-track');
    const track = repository.track;
    const newcomer = !Object.keys(repository.progress.solved).length && !repository.owner && !account().user;
    fill(top, hud());
    fill(main,
      trackSwitch(track, (next) => {
        repository.track = next;
        draw();
        el.querySelector<HTMLElement>(`[data-track="${next}"]`)?.focus();
      }),
      track === 'powerbi' ? h('p', { class: 'small centre note' }, 'Practise the real tasks of Power BI in small simulations. Power BI Desktop is free and runs on Windows. SQLtip is not affiliated with Microsoft.') : null,
      newcomer && welcome(track),
      map(track));
    fill(side,
      h('section', { class: 'panel', 'aria-label': 'Level and streak' }, hud()),
      accountCard(),
      questCard('side-quests'),
      reviewCard('side-review'));
    if (focused) el.querySelector<HTMLElement>(`[data-id="${focused}"] .node`)?.focus();
    if (focusedTrack) el.querySelector<HTMLElement>(`[data-track="${focusedTrack}"]`)?.focus();
  };
  draw();
  return {
    title: 'SQLtip',
    tab: 'learn',
    el,
    header: top,
    update: draw,
    // The map opens at the current level; a new learner starts at the top.
    ready: () => {
      const id = rules.current(repository.progress, repository.track);
      if (id && findUnit(id) !== rules.chapters(repository.track)[0].units[0]) el.querySelector(`[data-id="${id}"]`)?.scrollIntoView({ block: 'center' });
    },
  };
}
