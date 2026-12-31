import { expect, test as base, type Browser, type BrowserContext, type Locator, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';

const content = (file: string) => JSON.parse(readFileSync(new URL(`../../content/${file}`, import.meta.url), 'utf8'));
const unit = (n: number) => content(`units/u${String(n).padStart(2, '0')}.json`);
const exams = content('exams.json').exams;
const shots = new URL('./output/screenshots/', import.meta.url).pathname;

/** Console errors and CSP violations of every page; each test ends with none. */
const problems: string[] = [];
function watch(context: BrowserContext) {
  context.on('console', (m) => {
    if (m.type() !== 'error' && m.type() !== 'warning') return;
    // The browser itself logs refused logins (HTTP 400 from the Auth emulator).
    if (/Failed to load resource/.test(m.text()) && /:9099\//.test(m.location().url)) return;
    problems.push(`${m.type()}: ${m.text()} ${m.location().url}`);
  });
  context.on('weberror', (e) => problems.push(`uncaught: ${e.error()}`));
}
async function newContext(browser: Browser, options = {}) {
  const context = await browser.newContext(options);
  watch(context);
  return context;
}
const test = base.extend<{ clean: void }>({
  clean: [async ({ context }, use) => {
    problems.length = 0;
    watch(context);
    await use();
    expect(problems).toEqual([]);
  }, { auto: true }],
});

async function answer(page: Page, exercise: any, value = exercise.solution) {
  if (exercise.type === 'choice') await page.locator('.option input').nth(exercise.options.findIndex((o: any) => o.correct)).check();
  else if (exercise.type === 'blank') {
    for (const [i, gap] of exercise.blanks.entries()) await page.getByLabel(`Gap ${i + 1}`).fill(gap);
  } else if (exercise.type === 'number') await page.getByLabel(/^Your answer/).fill(String(exercise.answer));
  else await page.locator('textarea').fill(value);
}
const feedback = (page: Page) => page.locator('.feedback');
const check = (page: Page) => page.getByRole('button', { name: 'Check', exact: true }).click();

/** Progress with the first [count] units solved and the given exams passed, written straight to storage. */
async function seed(page: Page, count: number, passed: string[] = []) {
  const solved = Object.fromEntries(Array.from({ length: count }, (_, i) => unit(i + 1).exercises).flat().map((e: any) => [e.id, { xp: 10, penalty: 0, at: 1 }]));
  const records = Object.fromEntries(passed.map((id) => [id, { best: 100, passedAt: 1, xp: 100, at: 1 }]));
  await page.goto('/');
  await page.evaluate((p) => localStorage.setItem('sqltip.progress', p), JSON.stringify({ solved, exams: records }));
  await page.reload();
}
const stored = (page: Page) => page.evaluate(() => JSON.parse(localStorage.getItem('sqltip.progress') ?? '{}'));
/** A node of the map. */
const mapNode = (page: Page, id: string) => page.locator(`li[data-id="${id}"] .node`);
const next = (page: Page) => page.getByRole('button', { name: 'Continue', exact: true }).click();
/** A level that has nothing solved yet opens on its briefing. */
async function begin(page: Page) {
  await page.locator('.begin, .prompt').first().waitFor();
  if (await page.locator('.begin').count()) await page.locator('.begin').click();
}
const solvedIds = async (page: Page) => Object.keys((await stored(page)).solved ?? {}).sort();

test('the built site is served with the security headers', async ({ page }) => {
  const response = (await page.goto('/'))!;
  expect(response.headers()['content-security-policy']).toContain("script-src 'self' 'wasm-unsafe-eval'");
  expect(response.headers()['cache-control']).toBe('no-cache');
  const script = await page.locator('script[type=module]').getAttribute('src');
  expect((await page.request.get(script!)).headers()['cache-control']).toContain('immutable');
});

test('a guest learns: typo, wrong answer, hint, solution, finishing a unit, back button', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Learn SQL by writing it' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Download for Android' })).toHaveAttribute('href', 'https://github.com/Aras1907/SQLtip/releases/latest');
  await page.getByRole('link', { name: 'Start learning' }).click();
  await expect(page.getByRole('heading', { name: unit(1).title })).toBeVisible();
  await begin(page);
  const [first, ...rest] = unit(1).exercises;

  await answer(page, first, 'SELECT name, price FORM products');
  await check(page);
  await expect(feedback(page)).toContainText('looks like a typo for FROM');
  await expect(feedback(page)).toContainText('Not quite');
  await expect(feedback(page).locator('code').first()).toBeVisible();
  await expect(feedback(page)).not.toContainText('`');

  await answer(page, first, 'SELECT name, price FROM products WHERE price > 10');
  await page.locator('textarea').press('Control+Enter');
  await expect(feedback(page)).toHaveAttribute('data-code', 'MISSING_ROWS');
  await expect(feedback(page)).not.toContainText('JOIN');
  await expect(feedback(page)).toContainText('Expected');

  await answer(page, first, "SELECT '<img src=x onerror=alert(1)>' AS a");
  await check(page);
  await expect(feedback(page)).toContainText('<img src=x onerror=alert(1)>');
  await expect(page.locator('main img')).toHaveCount(0);

  await page.getByRole('button', { name: /^Hint/ }).click();
  await expect(page.getByText(/^Hint: /)).toBeVisible();
  await page.getByRole('button', { name: 'Show answer (no XP)' }).click();
  await expect(page.getByRole('heading', { name: 'Correct answer' })).toBeVisible();
  await page.getByRole('button', { name: 'Copy into editor' }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await check(page);
  await expect(feedback(page)).toContainText('Correct');

  for (const exercise of rest) {
    await next(page);
    await answer(page, exercise);
    await check(page);
    await expect(feedback(page), exercise.id).toHaveAttribute('data-code', 'CORRECT');
  }
  await next(page);
  await expect(page.getByRole('heading', { name: 'Level complete', level: 1 })).toBeVisible();
  await page.getByRole('link', { name: 'Back to map' }).click();
  await expect(mapNode(page, 'u02')).toHaveAccessibleName(/^2\. .*current level$/);
  await expect(page.getByRole('heading', { name: 'Learn SQL by writing it' })).toHaveCount(0);

  await page.getByRole('link', { name: 'Profile' }).click();
  await expect(page.getByText(`Exercises solved: ${rest.length + 1} of`)).toBeVisible();
  await page.goBack();
  await expect(mapNode(page, 'u02')).toBeVisible();
  await page.goForward();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Profile', level: 1 })).toBeVisible();
  await page.getByRole('link', { name: 'Learn' }).click();
  await expect(page.getByRole('heading', { name: 'SQLtip', level: 1 })).toBeAttached();
});

test('a runaway query is stopped and the page stays usable', async ({ page }) => {
  await page.goto('/#/sandbox');
  await page.locator('textarea').fill('WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n) SELECT count(*) FROM n');
  await page.getByRole('button', { name: 'Run', exact: true }).click();
  await expect(page.getByText('ran longer than 2.5 seconds')).toBeVisible();
  await page.locator('textarea').fill('SELECT 41 + 1 AS answer');
  await page.locator('textarea').press('Control+Enter');
  await expect(page.getByText('1 row(s).')).toBeVisible();
  await expect(page.getByRole('cell', { name: '42' })).toBeVisible();
  // The schema stands beside the editor on a wide window and opens as a dialog on a narrow one.
  await expect(page.locator('.schema-pane').getByRole('heading', { name: 'products' })).toBeVisible();
  await page.setViewportSize({ width: 390, height: 780 });
  await page.getByRole('button', { name: 'Schema' }).click();
  await expect(page.getByRole('dialog').getByRole('heading', { name: 'products' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
});

async function sit(page: Page, exam: any, correct: boolean) {
  for (const [i, q] of exam.questions.entries()) {
    await page.getByRole('button', { name: new RegExp(`^Question ${i + 1}(,|$)`) }).click();
    await expect(page.getByText(`Question ${i + 1} of ${exam.questions.length}`)).toBeVisible();
    if (correct) await answer(page, q);
  }
  await page.getByRole('button', { name: 'Submit exam' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Submit' }).click();
}

test('exam: reload, leaving asks first, fail, retry, pass, timeout', async ({ page }) => {
  const bronze = exams[0];
  await seed(page, 3);
  await page.getByRole('link', { name: /Bronze exam/ }).click();
  await page.getByRole('button', { name: 'Start exam' }).click();
  const timer = page.getByRole('timer');
  await expect(timer).toHaveText(/\d+:\d\d/);

  const written = bronze.questions.findIndex((q: any) => q.type === 'write' || q.type === 'fix');
  await page.getByRole('button', { name: new RegExp(`^Question ${written + 1}(,|$)`) }).click();
  await page.locator('textarea').fill('SELECT kept');
  await page.reload();
  await expect(page.locator('textarea')).toHaveValue('SELECT kept');
  await page.goto('/#/');
  await expect(timer).toBeVisible();

  await page.goBack();
  await page.getByRole('dialog').getByRole('button', { name: 'Stay' }).click();
  await expect(timer).toBeVisible();

  await sit(page, bronze, false);
  await expect(page.getByText(/^Not passed: \d+%$/)).toBeVisible();
  await page.getByRole('link', { name: 'Retry' }).click();
  await page.getByRole('button', { name: 'Start exam' }).click();
  await sit(page, bronze, true);
  await expect(page.getByText('Passed with 100%')).toBeVisible();
  await page.goBack();
  await expect(timer).toHaveCount(0);

  await page.goto('/#/exam/bronze');
  await page.getByRole('button', { name: 'Start exam' }).click();
  await page.evaluate(() => {
    const s = JSON.parse(localStorage.getItem('sqltip.exam')!);
    localStorage.setItem('sqltip.exam', JSON.stringify({ ...s, deadline: Date.now() + 2000 }));
  });
  await page.reload();
  await expect(page.getByText('Time ran out')).toBeVisible();

  await page.goto('/#/exam/bronze');
  await page.getByRole('button', { name: 'Start exam' }).click();
  await page.getByRole('link', { name: 'Close' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Leave' }).click();
  // "Back" goes to the page before the exam, and the attempt is gone.
  await expect(page.getByRole('timer')).toHaveCount(0);
  await expect.poll(() => page.evaluate(() => localStorage.getItem('sqltip.exam'))).toBeNull();
});

const analyst = (n: number) => content(`units/a${String(n).padStart(2, '0')}.json`);
/** Progress with the first [count] analyst units solved. */
async function seedAnalyst(page: Page, count: number) {
  const solved = Object.fromEntries(Array.from({ length: count }, (_, i) => analyst(i + 1).exercises).flat().map((e: any) => [e.id, { xp: 10, penalty: 0, at: 1 }]));
  await page.goto('/');
  await page.evaluate((p) => {
    localStorage.setItem('sqltip.progress', p);
    localStorage.setItem('sqltip.track', 'analyst');
  }, JSON.stringify({ solved }));
  await page.reload();
}

/** Skips forward to the exercise with this id in the open unit. */
async function goTo(page: Page, id: string) {
  const [unitId, n] = id.split('-');
  // Home first: the address of an open unit does not change when it is asked for again.
  await page.goto('/#/');
  await page.getByRole('group', { name: 'Course' }).waitFor();
  await page.goto(`/#/unit/${unitId}`);
  await begin(page);
  await page.getByRole('heading', { level: 1, name: /^1\// }).waitFor();
  for (let i = 1; i < Number(n); i++) await page.getByRole('button', { name: /^(Skip|Next)$/ }).click();
}

test('analyst track: switch, number exercise with trap feedback, chart, exam, remembered', async ({ page }) => {
  await page.goto('/');
  const tracks = page.getByRole('group', { name: 'Course' });
  await expect(tracks.getByRole('button', { name: 'SQL' })).toHaveAttribute('aria-pressed', 'true');
  await tracks.getByRole('button', { name: 'Analyst' }).click();
  await expect(mapNode(page, 'a01')).toHaveAccessibleName(/^1\. Questions and metrics, current level$/);
  await expect(mapNode(page, 'u01')).toHaveCount(0);
  await mapNode(page, 'a01').click();
  await page.getByRole('dialog').getByRole('link', { name: 'Start' }).click();
  const [first, , third] = analyst(1).exercises;
  await expect(page.locator('main').getByText(analyst(1).advice)).toBeVisible();
  await begin(page);
  await answer(page, first);
  await check(page);
  await expect(feedback(page)).toHaveAttribute('data-code', 'CORRECT');
  await next(page);
  await page.getByRole('button', { name: 'Skip', exact: true }).click();

  const input = page.getByLabel(/^Your answer/);
  await expect(page.getByRole('table', { name: 'Data' })).toBeVisible();
  await input.fill('thirty');
  await input.press('Enter');
  await expect(feedback(page)).toHaveAttribute('data-code', 'NOT_A_NUMBER');
  await input.fill(String(third.traps[0].value));
  await check(page);
  await expect(feedback(page)).toContainText(third.traps[0].feedback);
  await input.fill(`${third.answer} %`);
  await check(page);
  await expect(feedback(page)).toHaveAttribute('data-code', 'CORRECT');
  // Text that was not a number is not a try.
  expect((await stored(page)).solved[third.id]).toMatchObject({ xp: 15, penalty: 1 });

  await page.getByRole('link', { name: 'Close' }).click();
  await page.reload();
  await expect(tracks.getByRole('button', { name: 'Analyst' })).toHaveAttribute('aria-pressed', 'true');

  await seedAnalyst(page, 3);
  await goTo(page, 'a04-1');
  const chart = page.getByRole('img', { name: /^Bar chart: Revenue in 2025\./ });
  await expect(chart).toBeVisible();
  await expect(chart.locator('rect')).toHaveCount(6);
  await expect(page.locator('main [style]')).toHaveCount(0);

  await seedAnalyst(page, 4);
  const exam = exams.find((e: any) => e.id === 'analyst-1');
  await page.getByRole('link', { name: /Analyst I/ }).click();
  await page.getByRole('button', { name: 'Start exam' }).click();
  const numbered = exam.questions.findIndex((q: any) => q.type === 'number');
  await page.getByRole('button', { name: new RegExp(`^Question ${numbered + 1}(,|$)`) }).click();
  await input.fill('12,5');
  await page.reload();
  await expect(input).toHaveValue('12,5');
  await sit(page, exam, true);
  await expect(page.getByText('Passed with 100%')).toBeVisible();
  await expect(page.getByRole('img', { name: /chart:/ }).first()).toBeVisible();
  await page.getByRole('link', { name: 'Home' }).click();
  await expect(mapNode(page, 'a05')).toHaveAccessibleName(/^5\. Trends over time, current level$/);

  await page.getByRole('group', { name: 'Course' }).getByRole('button', { name: 'SQL' }).click();
  await expect(mapNode(page, 'u01')).toHaveAccessibleName(/^1\. Select, alias, distinct, current level$/);
  await expect(mapNode(page, 'u02')).toHaveAccessibleName(/locked$/);
});

/** Unit 1 with its last exercise left to solve. */
async function seedAllButLast(page: Page, extraReviews = 0) {
  const list = unit(1).exercises;
  const solved = Object.fromEntries(list.slice(0, -1).map((e: any) => [e.id, { xp: 20, penalty: 0, at: 1 }]));
  const reviewed = Object.fromEntries(Array.from({ length: extraReviews }, (_, i) => [`x${i}`, 1]));
  await page.goto('/');
  await page.evaluate((p) => localStorage.setItem('sqltip.progress', p), JSON.stringify({ solved, reviewed }));
  await page.reload();
}

test('tabs, the node sheet and the close button', async ({ page }) => {
  await page.goto('/');
  const tabs = page.getByRole('navigation', { name: 'Main' });
  await expect(tabs.locator(':scope > a')).toHaveText(['Learn', 'Practice', 'Trophies', 'Profile']);
  for (const [name, heading] of [['Practice', "Today's quests"], ['Trophies', 'Boss trophies'], ['Profile', 'Account']]) {
    await tabs.getByRole('link', { name }).click();
    await expect(tabs.getByRole('link', { name })).toHaveAttribute('aria-current', 'page');
    await expect(page.getByRole('heading', { name: heading })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Close' })).toHaveCount(0);
  }
  await page.goBack();
  await expect(page.getByRole('heading', { level: 1, name: 'Trophies' })).toBeVisible();
  await tabs.getByRole('link', { name: 'Learn' }).click();

  // A locked level says what opens it, and focus returns to it.
  await mapNode(page, 'u02').click();
  const sheet = page.getByRole('dialog');
  await expect(sheet).toContainText('Finish Select, alias, distinct to unlock.');
  await expect(sheet.getByRole('link')).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(sheet).toHaveCount(0);
  await expect(mapNode(page, 'u02')).toBeFocused();
  await mapNode(page, 'bronze').click();
  await expect(sheet).toContainText('Finish Select, alias, distinct to unlock.');
  await sheet.getByRole('button', { name: 'Close' }).click();

  // Lessons are full screen; close goes back where the lesson was opened from.
  await mapNode(page, 'u01').click();
  await sheet.getByRole('link', { name: 'Start' }).click();
  await expect(tabs).toBeHidden();
  await page.getByRole('link', { name: 'Close' }).click();
  await expect(mapNode(page, 'u01')).toBeVisible();
  // Opened directly, close still stays inside the site.
  await page.goto('about:blank');
  await page.goto('/#/sandbox');
  await page.getByRole('link', { name: 'Close' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(/Practice|SQLtip/);
});

test('keyboard only: from the map to a solved exercise, a combo, level complete and level up', async ({ page }) => {
  const list = unit(1).exercises;
  // 100 XP from the solved exercises and 45 from reviews: just under level 3 at 150.
  await seedAllButLast(page, 9);
  await mapNode(page, 'u01').focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('dialog').getByRole('link', { name: 'Continue' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('.segments')).toHaveAttribute('aria-label', 'Exercise 6 of 6, 5 solved');
  await answer(page, list[5]);
  await page.locator('textarea').press('Control+Enter');
  await expect(page.getByRole('button', { name: 'Continue' })).toBeFocused();
  await expect(feedback(page)).toContainText('+20 XP');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { level: 1, name: 'Level complete' })).toBeVisible();
  await expect(page.locator('.level-up')).toHaveText('Level up! You are level 3, Row Scout.');
  await expect(page.getByRole('img', { name: '3 of 3 stars' })).toBeVisible();
  await expect(page.getByText('+120 XP in this level')).toBeVisible();
  await page.getByRole('link', { name: 'Next level' }).click();
  await expect(page.getByRole('heading', { name: unit(2).title })).toBeVisible();
});

test('a combo counts right answers in a row and starts again after a mistake', async ({ page }) => {
  const [a, b, c] = unit(1).exercises;
  await page.goto('/#/unit/u01');
  await begin(page);
  await answer(page, a);
  await check(page);
  await expect(page.locator('.combo')).toHaveCount(0);
  await next(page);
  await answer(page, b);
  await check(page);
  await expect(page.locator('.combo')).toHaveText('combo x2');
  await next(page);
  await answer(page, c, 'SELECT 1');
  await check(page);
  await page.getByRole('button', { name: 'Try again' }).click();
  await expect(feedback(page)).toHaveCount(0);
  await expect(page.locator('textarea')).toBeFocused();
  await page.getByRole('button', { name: 'Show feedback' }).click();
  await expect(feedback(page)).toContainText('Not quite');
  await answer(page, c);
  await expect(feedback(page)).toHaveCount(0);
  await check(page);
  await expect(page.locator('.combo')).toHaveCount(0);
});

test('a finished level can be played again for a better result', async ({ page }) => {
  const list = unit(1).exercises;
  await page.goto('/');
  await page.evaluate((ids) => localStorage.setItem('sqltip.progress', JSON.stringify({
    version: 1, solved: Object.fromEntries(ids.map((id) => [id, { xp: 0, penalty: 3, at: 1 }])),
  })), list.map((e: any) => e.id));
  await page.reload();
  await mapNode(page, 'u01').click();
  await page.getByRole('link', { name: 'Practise again' }).click();
  await expect(page.getByText('New round: a better result replaces your old one.')).toBeVisible();
  for (const [i, exercise] of list.entries()) {
    await expect(page.locator('#title')).toHaveText(`${i + 1}/${list.length} · ${unit(1).title}`);
    await answer(page, exercise);
    await check(page);
    await next(page);
  }
  await expect(page.locator('#title')).toHaveText('Level complete');
  const solved = Object.values((await stored(page)).solved) as { xp: number; penalty: number; at: number }[];
  expect(solved.every((s) => s.xp > 0 && s.penalty === 0 && s.at === 1)).toBe(true);

  // Another round starts empty again.
  await page.getByRole('link', { name: 'Back to map' }).click();
  await mapNode(page, 'u01').click();
  await page.getByRole('link', { name: 'Practise again' }).click();
  await expect(page.getByRole('img', { name: `Exercise 1 of ${list.length}, 0 solved` })).toBeVisible();
  await expect(page.locator('input:checked')).toHaveCount(0);
});

test('quests follow the work of today', async ({ page }) => {
  await page.goto('/#/practice');
  const count = (id: string) => page.locator(`[data-quest="${id}"] .count`);
  await expect(count('solve')).toHaveText('0/5');
  await page.goto('/#/unit/u01');
  await begin(page);
  await answer(page, unit(1).exercises[0]);
  await check(page);
  await page.goto('/#/practice');
  await expect(count('solve')).toHaveText('1/5');
  await expect(count('clean')).toHaveText('1/3');
  await expect(count('xp')).toHaveText('20/50');
});

test('a boss shows its health after a failed and a passed exam', async ({ page }) => {
  await seed(page, 3);
  await mapNode(page, 'bronze').click();
  await page.getByRole('button', { name: 'Start exam' }).click();
  await sit(page, exams[0], false);
  await expect(page.getByRole('img', { name: 'Boss health 100%' })).toBeVisible();
  await expect(page.getByText('The boss still stands: 5 more right answer(s) would beat it.')).toBeVisible();
  await expect(page.locator('.mascot.boss')).toHaveAttribute('data-mood', 'idle');
  await page.getByRole('link', { name: 'Retry' }).click();
  await page.getByRole('button', { name: 'Start exam' }).click();
  await sit(page, exams[0], true);
  await expect(page.getByText('Boss defeated!')).toBeVisible();
  await expect(page.getByRole('img', { name: 'Boss health 0%' })).toBeVisible();
  await expect(page.locator('.mascot.boss')).toHaveAttribute('data-mood', 'defeated');
  await page.goto('/#/trophies');
  await expect(page.locator('.medal.earned').first()).toContainText('Bronze medal');
});

for (const motion of ['no-preference', 'reduce'] as const) {
  test(`level complete with motion: ${motion}`, async ({ browser }) => {
    const context = await newContext(browser, { reducedMotion: motion });
    const page = await context.newPage();
    await seedAllButLast(page);
    await page.goto('/#/unit/u01');
    await answer(page, unit(1).exercises[5]);
    await check(page);
    const animation = (selector: string) => page.locator(selector).first().evaluate((e) => getComputedStyle(e).animationName);
    expect(await animation('.feedback')).toBe(motion === 'reduce' ? 'none' : 'rise');
    await next(page);
    await expect(page.locator('.confetti')).toHaveCount(motion === 'reduce' ? 0 : 1);
    expect(await animation('.landing-stars svg.on')).toBe(motion === 'reduce' ? 'none' : 'land');
    await expect(page.locator('main [style]')).toHaveCount(0);
    await context.close();
  });
}

test('text stays readable on every chapter colour', async ({ browser }) => {
  for (const colorScheme of ['light', 'dark'] as const) {
    const context = await newContext(browser, { colorScheme });
    const page = await context.newPage();
    await page.goto('/');
    const worst = await page.evaluate(() => {
      const probe = document.body.appendChild(document.createElement('div'));
      const rgb = (name: string) => {
        const hex = getComputedStyle(probe).getPropertyValue(name).trim().slice(1);
        const full = hex.length === 3 ? [...hex].map((c) => c + c).join('') : hex;
        return [0, 2, 4].map((i) => parseInt(full.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
      };
      const contrast = (a: string, b: string) => {
        const [x, y] = [a, b].map((n) => { const [r, g, bl] = rgb(n); return 0.2126 * r + 0.7152 * g + 0.0722 * bl; }).sort((m, n) => n - m);
        return (x + 0.05) / (y + 0.05);
      };
      return ['bronze', 'silver', 'gold', 'pro', 'analyst-1', 'analyst-2', 'analyst-pro', 'bi-1', 'bi-2', 'bi-pro'].map((accent) => {
        probe.className = `accent-${accent}`;
        return Math.min(contrast('--accent', '--on-accent'), contrast('--accent', '--bg'), contrast('--accent', '--card'), contrast('--text', '--soft'));
      });
    });
    for (const ratio of worst) expect(ratio, colorScheme).toBeGreaterThanOrEqual(4.5);
    await context.close();
  }
});

const biUnit = (n: number) => content(`units/b${String(n).padStart(2, '0')}.json`);
/** Power BI progress with the first [count] units solved and the given exams passed. */
async function seedBi(page: Page, count: number, passed: string[] = []) {
  const solved = Object.fromEntries(Array.from({ length: count }, (_, i) => biUnit(i + 1).exercises).flat().map((e: any) => [e.id, { xp: 10, penalty: 0, at: 1 }]));
  const records = Object.fromEntries(passed.map((id) => [id, { best: 100, passedAt: 1, xp: 100, at: 1 }]));
  await page.goto('/');
  await page.evaluate((p) => {
    localStorage.setItem('sqltip.progress', p);
    localStorage.setItem('sqltip.track', 'powerbi');
  }, JSON.stringify({ solved, exams: records }));
  await page.reload();
}
const moveUp = (page: Page, text: string) => page.getByRole('button', { name: `Move up: ${text.replaceAll('`', '')}`, exact: true });
/** Puts the steps of an order task into the first accepted order with the buttons, from the keyboard. */
async function arrange(page: Page, exercise: any) {
  for (const [target, step] of exercise.steps.entries()) {
    const items = page.locator('.steps li .grow');
    for (;;) {
      const texts = await items.allInnerTexts();
      const at = texts.indexOf(step.text.replaceAll('`', ''));
      if (at <= target) break;
      await moveUp(page, step.text).focus();
      await page.keyboard.press('Enter');
    }
  }
}
async function answerBi(page: Page, exercise: any) {
  if (exercise.type === 'order') return arrange(page, exercise);
  if (exercise.type === 'build') {
    for (const [i, slot] of exercise.slots.entries()) await page.locator('.slots select').nth(i).selectOption(String(exercise.answers[0][i]));
    return;
  }
  return answer(page, exercise);
}
const noSideways = (page: Page, where: string) => expect.poll(
  () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth), { message: where }).toBeLessThanOrEqual(0);

test('Power BI: a guest starts it, sees the card with CSV files and the data model with every row', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('group', { name: 'Course' }).getByRole('button', { name: 'Power BI' }).click();
  await expect(page.getByText(/not affiliated with Microsoft/)).toBeVisible();
  await mapNode(page, 'b01').click();
  await page.getByRole('dialog').getByRole('link', { name: 'Start' }).click();
  const card = page.getByRole('region', { name: 'Try it in Power BI Desktop' });
  await expect(card.getByRole('listitem')).toHaveCount(biUnit(1).tryIt.length);
  const csv = await page.request.get((await card.getByRole('link', { name: 'Sales.csv' }).evaluate((a: HTMLAnchorElement) => a.href)));
  expect(csv.ok()).toBe(true);
  const lines = (await csv.text()).trim().split('\r\n');
  expect(lines[0]).toBe('SaleID,Date,ProductID,StoreID,CustomerID,Quantity,NetPrice,Amount');
  expect(lines).toHaveLength(1401);
  await begin(page);
  await expect(page.locator('textarea')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Schema' })).toHaveCount(0);

  const pane = page.getByRole('region', { name: 'Data model' });
  const sales = pane.locator('section', { has: page.getByRole('heading', { name: 'Sales', exact: true }) });
  await expect(sales.getByText('1400 rows, the first 50 shown')).toBeVisible();
  await expect(sales.locator('tbody tr')).toHaveCount(50);
  await sales.getByRole('button', { name: 'Show all 1400 rows' }).click();
  await expect(sales.locator('tbody tr')).toHaveCount(1400);
});

test('Power BI: one unit with a measure, a build and an order task, each wrong then right, from the keyboard', async ({ page }) => {
  await seedBi(page, 10, ['bi-1', 'bi-2']);
  const unitB = biUnit(11);
  await page.goto('/#/unit/b11');
  await begin(page);
  const seen = new Set<string>();
  for (const [i, exercise] of unitB.exercises.entries()) {
    seen.add(exercise.type);
    if (exercise.type === 'order') {
      // Untouched, it does not count as a try.
      await check(page);
      await expect(feedback(page)).toHaveAttribute('data-code', 'EMPTY_INPUT');
      await page.locator('.steps li').last().getByRole('button', { name: /^Move up/ }).focus();
      await page.keyboard.press('Enter');
      await page.getByRole('button', { name: 'Check', exact: true }).focus();
      await page.keyboard.press('Enter');
      await expect(feedback(page)).toHaveAttribute('data-code', 'WRONG_ORDER');
      await expect(feedback(page)).toContainText('first one out of place');
    } else if (exercise.type === 'build') {
      await check(page);
      await expect(feedback(page)).toHaveAttribute('data-code', 'EMPTY_INPUT');
      for (const [n] of exercise.slots.entries()) {
        const wrong = exercise.slots[n].options.findIndex((_: any, o: number) => !exercise.answers.some((a: number[]) => a[n] === o));
        const select = page.locator('.slots select').nth(n);
        await select.focus();
        await select.selectOption(String(wrong));
      }
      await check(page);
      await expect(feedback(page)).toHaveAttribute('data-code', 'WRONG_SLOT');
      // A choice is a draft: it is still there after a reload.
      const before = await page.locator('.slots select').first().inputValue();
      await page.reload();
      await begin(page);
      for (let n = 0; n < i; n++) if (await page.locator('.slots select').count() === 0) await page.getByRole('button', { name: /^(Skip|Next)$/ }).click();
      await expect(page.locator('.slots select').first()).toHaveValue(before);
    } else {
      await page.locator('textarea').fill('SUM(Sales[Amont])');
      await page.locator('textarea').press('Control+Enter');
      await expect(feedback(page)).toHaveAttribute('data-code', 'UNKNOWN_COLUMN');
    }
    await answerBi(page, exercise);
    if (exercise.type === 'dax') await page.locator('textarea').press('Control+Enter');
    else await check(page);
    await expect(feedback(page), exercise.id).toHaveAttribute('data-code', 'CORRECT');
    await next(page);
  }
  expect([...seen].sort()).toEqual(['build', 'dax', 'order']);
  await expect(page.getByRole('heading', { name: 'Level complete', level: 1 })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Try it in Power BI Desktop' })).toBeVisible();
});

test('Power BI: an exam with every new type, passed', async ({ page }) => {
  await seedBi(page, 8, ['bi-1']);
  const exam = exams.find((e: any) => e.id === 'bi-2');
  await page.getByRole('link', { name: /Power BI II/ }).click();
  await page.getByRole('button', { name: 'Start exam' }).click();
  for (const [i, q] of exam.questions.entries()) {
    await page.getByRole('button', { name: new RegExp(`^Question ${i + 1}(,|$)`) }).click();
    await expect(page.getByText(`Question ${i + 1} of ${exam.questions.length}`)).toBeVisible();
    await answerBi(page, q);
  }
  await page.getByRole('button', { name: 'Submit exam' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Submit' }).click();
  await expect(page.getByText('Passed with 100%')).toBeVisible({ timeout: 60_000 });
  // Right answers are shown without a comparison.
  await expect(page.getByRole('heading', { name: 'Your answer' })).toHaveCount(exams.find((e: any) => e.id === 'bi-2').questions.length);
  await expect(page.locator('.answer-sheet')).toHaveCount(0);
});

for (const colorScheme of ['light', 'dark'] as const) {
  test(`Power BI: no sideways scrolling from 320 to 2560 px, ${colorScheme}`, async ({ browser }) => {
    const context = await newContext(browser, { colorScheme });
    const page = await context.newPage();
    await seedBi(page, 10, ['bi-1', 'bi-2']);
    const unitB = biUnit(11);
    for (const width of [320, 390, 820, 1366, 1920, 2560]) {
      await page.setViewportSize({ width, height: width < 700 ? 720 : 900 });
      const shot = async (name: string) => {
        await noSideways(page, `${name} at ${width}`);
        await page.screenshot({ path: `${shots}bi-${name}-${width}-${colorScheme}.png`, animations: 'disabled' });
      };
      await seedBi(page, 10, ['bi-1', 'bi-2']);
      await page.goto('/#/');
      await expect(mapNode(page, 'b11')).toBeVisible();
      await shot('map');
      await page.getByRole('group', { name: 'Course' }).scrollIntoViewIfNeeded();
      await shot('top');
      await page.evaluate(() => sessionStorage.clear());
      await page.goto('/#/unit/b11');
      await page.locator('.begin, .prompt').first().waitFor();
      await shot('briefing');
      await begin(page);
      const at = async (type: string) => {
        for (let i = 0; i < unitB.exercises.findIndex((e: any) => e.type === type); i++) await page.getByRole('button', { name: /^(Skip|Next)$/ }).click();
      };
      for (const type of ['order', 'build', 'dax']) {
        // A unit opens at its first unsolved exercise, so start each time from the same progress.
        await seedBi(page, 10, ['bi-1', 'bi-2']);
        await page.evaluate(() => sessionStorage.clear());
        await page.goto('/#/unit/b11');
        await begin(page);
        await at(type);
        const exercise = unitB.exercises.find((e: any) => e.type === type);
        await shot(`${type}-empty`);
        if (type === 'dax') await page.locator('textarea').fill('COUNTROWS(Sales)');
        if (type === 'build') for (const [n, s] of exercise.slots.entries()) await page.locator('.slots select').nth(n).selectOption(String(s.options.length - 1 === exercise.answers[0][n] ? 0 : s.options.length - 1));
        if (type === 'order') await page.locator('.steps li').last().getByRole('button', { name: /^Move up/ }).click();
        await check(page);
        await expect(feedback(page)).toBeVisible();
        await shot(`${type}-wrong`);
        await answerBi(page, exercise);
        await check(page);
        await expect(feedback(page)).toHaveAttribute('data-code', 'CORRECT');
        await shot(`${type}-right`);
      }
      if (width < 1100) {
        await page.getByRole('button', { name: 'Data model' }).click();
        await expect(page.getByRole('dialog').getByRole('heading', { name: 'Sales', exact: true })).toBeVisible();
        await shot('datamodel');
        await page.keyboard.press('Escape');
      }
    }
    await page.setViewportSize({ width: 390, height: 780 });
    await seedBi(page, 12, ['bi-1', 'bi-2']);
    await page.goto('/#/exam/bi-pro');
    await page.getByRole('button', { name: 'Start exam' }).click();
    for (const width of [320, 390, 820, 1366, 1920, 2560]) {
      await page.setViewportSize({ width, height: 800 });
      await noSideways(page, `exam at ${width}`);
      await page.screenshot({ path: `${shots}bi-exam-${width}-${colorScheme}.png` });
    }
    await context.close();
  });
}

const password = 'correct horse 42';
const synced = (page: Page) => expect(page.locator('#sync-status')).toHaveAttribute('data-status', 'synced', { timeout: 15_000 });

const main = (page: Page) => page.locator('main');
/** Log in or create an account from the profile; success returns there. */
async function credentials(page: Page, mode: 'Log in' | 'Create account', email: string, secret = password) {
  await page.goto('/#/profile');
  await main(page).getByRole('link', { name: mode }).click();
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(secret);
  await page.locator('form button[type=submit]').click();
}
const loginError = (page: Page) => page.locator('form [role=alert]');
const signOut = async (page: Page) => {
  await page.goto('/#/profile');
  await main(page).getByRole('button', { name: 'Log out' }).click();
  await expect(main(page).getByRole('link', { name: 'Log in' })).toBeVisible();
};
const documents = async (page: Page) => {
  const response = await page.request.get('http://127.0.0.1:8080/v1/projects/demo-sqltip/databases/(default)/documents/users', { headers: { authorization: 'Bearer owner' } });
  return ((await response.json()).documents ?? []) as any[];
};
async function solveOne(page: Page, n: number) {
  const exercise = unit(1).exercises[n];
  await page.goto('/#/unit/u01');
  await begin(page);
  for (let i = 0; i < 10 && !(await page.getByText(exercise.prompt.split('`')[0]).isVisible()); i++) {
    await page.getByRole('button', { name: /^(Skip|Next)$/ }).click();
  }
  await answer(page, exercise);
  await check(page);
  await expect(feedback(page)).toHaveAttribute('data-code', 'CORRECT');
}

test('accounts: guest progress, no leakage, two devices, reset, password reset, delete', async ({ page, browser }) => {
  const id = (n: number) => unit(1).exercises[n].id;
  await solveOne(page, 0);
  await credentials(page, 'Create account', 'ann@example.com');
  await synced(page);
  await expect(main(page).getByText('Logged in as ann@example.com')).toBeVisible();
  expect(await solvedIds(page)).toEqual([id(0)]);
  expect(await documents(page)).toHaveLength(1);

  await signOut(page);
  expect(await solvedIds(page)).toEqual([]);

  await credentials(page, 'Create account', 'ben@example.com');
  await synced(page);
  expect(await solvedIds(page)).toEqual([]);
  await signOut(page);

  await credentials(page, 'Create account', 'ann@example.com');
  await expect(loginError(page)).toHaveText(/Could not create an account with these details/);
  await credentials(page, 'Log in', 'ann@example.com', 'wrong password');
  await expect(loginError(page)).toHaveText('Email or password is incorrect.');
  await credentials(page, 'Log in', 'nobody@example.com', 'wrong password');
  await expect(loginError(page)).toHaveText('Email or password is incorrect.');
  await page.getByRole('button', { name: 'Forgot password?' }).click();
  await expect(loginError(page)).toHaveText(/If an account exists/);
  await expect(loginError(page)).not.toHaveClass(/error/);
  await page.getByLabel('Email').fill('ann@example.com');
  await page.getByRole('button', { name: 'Forgot password?' }).click();
  await expect(loginError(page)).toHaveText(/If an account exists/);
  await expect.poll(async () => (await (await page.request.get('http://127.0.0.1:9099/emulator/v1/projects/demo-sqltip/oobCodes')).json()).oobCodes.map((c: any) => c.email))
    .toEqual(['ann@example.com']);
  await page.getByRole('link', { name: 'Close' }).click();

  // A second device.
  const other = await newContext(browser);
  const phone = await other.newPage();
  await credentials(phone, 'Log in', 'ann@example.com');
  await synced(phone);
  expect(await solvedIds(phone)).toEqual([id(0)]);
  await solveOne(phone, 1);
  await expect.poll(async () => (await documents(page)).some((d) => d.fields.progress.stringValue.includes(id(1)))).toBe(true);
  await credentials(page, 'Log in', 'ann@example.com');
  await synced(page);
  await expect.poll(() => solvedIds(page)).toEqual([id(0), id(1)]);

  // Offline work catches up.
  await other.setOffline(true);
  await solveOne(phone, 2);
  await phone.goto('/#/profile');
  await expect(phone.locator('#sync-status')).toHaveAttribute('data-status', 'offline', { timeout: 20_000 });
  await main(phone).getByRole('button', { name: 'Log out' }).click();
  await expect(phone.getByRole('dialog')).toContainText('has not reached your account');
  await phone.getByRole('button', { name: 'Stay logged in' }).click();
  problems.splice(0, problems.length, ...problems.filter((p) => !p.includes('ERR_INTERNET_DISCONNECTED')));
  await other.setOffline(false);
  await synced(phone);

  // Reset reaches the other device and is not undone by its older data.
  await page.goto('/#/profile');
  await page.getByRole('button', { name: 'Reset progress' }).click();
  await expect(page.getByRole('dialog')).toContainText('on all your devices');
  await page.getByRole('dialog').getByRole('button', { name: 'Reset' }).click();
  await page.goto('/#/profile');
  await synced(page);
  await expect.poll(async () => (await documents(page)).map((d) => d.fields.progress.stringValue).filter((p) => p.includes('"resetAt":0'))).toHaveLength(1); // only ben's
  await phone.getByRole('button', { name: 'Sync now' }).click();
  await expect.poll(() => solvedIds(phone)).toEqual([]);
  await page.getByRole('button', { name: 'Sync now' }).click();
  await synced(page);
  expect(await solvedIds(page)).toEqual([]);

  // Delete: a wrong password changes nothing.
  await page.getByRole('button', { name: 'Delete account' }).click();
  await page.getByRole('dialog').getByLabel('Password').fill('wrong password');
  await page.getByRole('dialog').getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByRole('dialog').getByRole('alert')).toHaveText('Email or password is incorrect.');
  expect(await documents(page)).toHaveLength(2);
  await page.getByRole('dialog').getByLabel('Password').fill(password);
  await page.getByRole('dialog').getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByText('Your account and its cloud data were deleted.')).toBeVisible();
  expect(await documents(page)).toHaveLength(1);
  // The other device notices and does not recreate the data.
  await phone.getByRole('button', { name: 'Sync now' }).click().catch(() => {});
  await expect(main(phone).getByRole('link', { name: 'Log in' })).toBeVisible();
  expect(await documents(page)).toHaveLength(1);
  await credentials(page, 'Log in', 'ann@example.com');
  await expect(loginError(page)).toHaveText('Email or password is incorrect.');
  await other.close();
});

/** The Auth emulator's own "Google" popup: pick a listed account or make one. */
async function googlePopup(page: Page, start: () => Promise<unknown>) {
  const [popup] = await Promise.all([page.waitForEvent('popup'), start()]);
  await popup.waitForLoadState();
  return popup;
}
async function newGoogleAccount(popup: Page, email: string) {
  await popup.getByRole('button', { name: /add new account/i }).click();
  await popup.locator('#email-input').fill(email);
  await popup.locator('#display-name-input').fill('Test Person');
  await popup.locator('#sign-in').click();
}
const pickGoogleAccount = (popup: Page, email: string) => popup.locator('li', { hasText: email }).click();
const clearAccounts = async (page: Page) => {
  await page.request.delete('http://127.0.0.1:9099/emulator/v1/projects/demo-sqltip/accounts');
  await page.request.delete('http://127.0.0.1:8080/emulator/v1/projects/demo-sqltip/databases/(default)/documents');
};

test('login screen: header button, create, account menu, log out, log in from a lesson', async ({ page }) => {
  await clearAccounts(page);
  await page.setViewportSize({ width: 390, height: 780 });
  const headerLogin = page.locator('header').getByRole('link', { name: 'Log in' });
  for (const tab of ['', 'practice', 'trophies', 'profile']) {
    await page.goto(`/#/${tab}`);
    await expect(headerLogin, tab).toBeVisible();
  }
  // The account card comes directly after the rank card.
  await expect(page.locator('.cards > .rank + .account')).toBeVisible();

  await page.goto('/#/practice');
  await headerLogin.click();
  await expect(page.getByRole('heading', { level: 1, name: 'Log in' })).toBeVisible();
  const email = page.getByLabel('Email');
  const secret = page.getByLabel('Password', { exact: true });
  await expect(email).toHaveAttribute('autocomplete', 'username');
  await expect(secret).toHaveAttribute('autocomplete', 'current-password');
  await page.locator('form').getByRole('group').getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Create account' })).toBeVisible();
  await expect(secret).toHaveAttribute('autocomplete', 'new-password');
  await expect(page.getByRole('button', { name: 'Forgot password?' })).toBeHidden();

  await secret.press('Enter');
  await expect(loginError(page)).toHaveText('Enter your email and password.');
  await email.fill('cara@example.com');
  await secret.fill('123');
  await secret.press('Enter');
  await expect(loginError(page)).toHaveText(/at least 6 characters/);
  await expect(secret).toHaveAttribute('type', 'password');
  await page.getByRole('button', { name: 'Show password' }).click();
  await expect(secret).toHaveAttribute('type', 'text');
  await page.getByRole('button', { name: 'Hide password' }).click();
  await secret.fill(password);
  await secret.press('Enter');

  // Back where we were, now with the initial in the header.
  await expect(page.getByRole('heading', { level: 1, name: 'Practice' })).toBeVisible();
  const avatar = page.locator('header').getByRole('button', { name: 'Account: cara@example.com' });
  await expect(avatar).toHaveText('C');
  await expect(headerLogin).toHaveCount(0);
  expect(await page.evaluate((p) => JSON.stringify([{ ...localStorage }, { ...sessionStorage }]).includes(p), password)).toBe(false);
  await avatar.click();
  await expect(page.getByRole('dialog')).toContainText('Logged in as cara@example.com');
  await page.getByRole('dialog').getByRole('button', { name: 'Log out' }).click();
  await expect(headerLogin).toBeVisible();

  // Guests can leave the login screen, and logging in returns to the lesson it came from.
  await headerLogin.click();
  await page.getByRole('button', { name: 'Continue as guest' }).click();
  await expect(headerLogin).toBeVisible();
  await page.goto('/#/sandbox');
  await page.goto('/#/login');
  await page.getByLabel('Email').fill('cara@example.com');
  await page.getByLabel('Password', { exact: true }).fill('wrong password');
  await page.locator('form button[type=submit]').click();
  await expect(loginError(page)).toHaveText('Email or password is incorrect.');
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.locator('form button[type=submit]').click();
  await expect(page.getByRole('heading', { level: 1, name: 'Sandbox' })).toBeVisible();
  // A logged-in visitor of the login address gets the profile.
  await page.goto('/#/login');
  await expect(main(page).getByText('Logged in as cara@example.com')).toBeVisible();
});

test('google: cancel, blocked popup, success, an email with a password, delete', async ({ page }) => {
  test.setTimeout(150_000);
  await clearAccounts(page);
  await page.goto('/#/login');
  const google = page.getByRole('button', { name: 'Continue with Google' });

  const closed = await googlePopup(page, () => google.click());
  await closed.close();
  await expect(loginError(page)).toHaveText('Log in was cancelled.', { timeout: 20_000 });
  await expect(google).toBeEnabled();

  await page.evaluate(() => { (window as any).realOpen = window.open; window.open = () => null; });
  await google.click();
  await expect(loginError(page)).toHaveText(/blocked the Google window/);
  await page.evaluate(() => { window.open = (window as any).realOpen; });

  const popup = await googlePopup(page, () => google.click());
  await newGoogleAccount(popup, 'gina@example.com');
  await expect(page.getByRole('heading', { level: 1, name: 'SQLtip' })).toBeAttached();
  await page.goto('/#/profile');
  await synced(page);
  await expect(main(page).getByText('Logged in as gina@example.com')).toBeVisible();
  expect(await documents(page)).toHaveLength(1);

  // Deleting asks Google again; closing that window keeps the account.
  await page.getByRole('button', { name: 'Delete account' }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByLabel('Password')).toHaveCount(0);
  const refused = await googlePopup(page, () => dialog.getByRole('button', { name: 'Delete' }).click());
  await refused.close();
  await expect(dialog.getByRole('alert')).toHaveText('Log in was cancelled.', { timeout: 20_000 });
  expect(await documents(page)).toHaveLength(1);
  const again = await googlePopup(page, () => dialog.getByRole('button', { name: 'Delete' }).click());
  await pickGoogleAccount(again, 'gina@example.com');
  await expect(page.getByText('Your account and its cloud data were deleted.')).toBeVisible();
  expect(await documents(page)).toHaveLength(0);

  // Google with the address of a password account: either the same account or a clear refusal, never a second one.
  await credentials(page, 'Create account', 'pat@example.com');
  await synced(page);
  await signOut(page);
  await page.goto('/#/login');
  const same = await googlePopup(page, () => google.click());
  await newGoogleAccount(same, 'pat@example.com');
  // Google vouches for the address, so the emulator hands the same account to Google: still one account, one document.
  await expect(page.locator('header .avatar')).toBeVisible({ timeout: 20_000 });
  expect(await documents(page)).toHaveLength(1);
});

for (const [width, height] of [[320, 640], [390, 780], [820, 1180], [1366, 768], [1920, 1080], [2560, 1440]] as const) {
  test(`layout at ${width}x${height}`, async ({ browser }) => {
    const context = await newContext(browser, { viewport: { width, height } });
    const page = await context.newPage();
    const wide = width >= 1100;
    const fits = async (where: string) =>
      expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth), where).toBeLessThanOrEqual(0);
    const box = async (selector: string) => (await page.locator(selector).first().boundingBox())!;

    // An empty level ring draws no arc (a round cap would leave a dot).
    await page.goto('/');
    await expect(page.locator('.ring-fill')).toHaveCount(0);
    for (const tab of ['', 'practice', 'trophies', 'profile', 'login']) {
      await page.goto(`/#/${tab}`);
      await fits(tab);
    }
    await seed(page, 3, ['bronze']);
    await page.goto('/#/');
    await mapNode(page, 'u04').waitFor();
    await fits('map');
    await expect(page.locator('.home > .side')).toBeVisible({ visible: wide });
    if (wide) expect((await box('.home > .side')).x).toBeGreaterThan((await box('.home > .stack')).x + (await box('.home > .stack')).width);
    if (width >= 700) await expect(page.locator('nav.tabs')).toHaveCSS('flex-direction', 'column');
    // The path: whole dots that touch no node, label, bubble or star.
    const clashes = await page.evaluate(() => {
      const rects = (s: string) => [...document.querySelectorAll(s)].map((e) => e.getBoundingClientRect()).filter((r) => r.width);
      const others = rects('.map .face, .map .name, .map .bubble, .map .node .stars, .map .guide svg, .banner');
      return rects('.road circle').filter((d) => others.some((r) => d.left < r.right && d.right > r.left && d.top < r.bottom && d.bottom > r.top)).length;
    });
    expect(clashes).toBe(0);
    await expect(page.locator('.road circle')).not.toHaveCount(0);
    for (const face of await page.locator('li:not(.boss-level) .face').all()) {
      const r = (await face.boundingBox())!;
      expect(Math.abs(r.width - r.height)).toBeLessThan(1);
    }

    await page.goto('/#/unit/u04');
    await begin(page);
    await answer(page, unit(4).exercises[0], 'SELECT 1');
    // Skip stands with other controls, not alone on a row.
    const skip = await box('.actions button:text-is("Skip")');
    const hint = await box('.actions button:has-text("Hint")');
    expect(Math.abs(skip.y - hint.y) < 8 || width < 420).toBe(true);
    await check(page);
    await expect(feedback(page)).toBeVisible();
    await page.waitForTimeout(600);
    await fits('feedback');
    const task = await box('.panes > .task');
    const panel = await box('.feedback');
    const actions = await box('.actions');
    const editor = await box('.panes textarea, .panes .question input, .panes .question .options');
    if (wide) {
      expect(panel.x).toBeGreaterThanOrEqual(task.x + task.width);
      await expect(page.locator('.schema-pane h2')).toBeVisible();
      await expect(page.locator('.schema-open')).toBeHidden();
    } else {
      // Below the task, never over it, and no wider than the column (phones bleed to the screen edges).
      expect(panel.y).toBeGreaterThanOrEqual(actions.y + actions.height - 1);
      expect(panel.y).toBeGreaterThanOrEqual(editor.y + editor.height);
      if (width >= 700) expect(panel.width).toBeLessThanOrEqual(task.width + 1);
      await expect(page.locator('.schema-pane')).toBeHidden();
    }
    for (const route of ['sandbox', 'exam/bronze', 'privacy']) {
      await page.goto(`/#/${route}`);
      await fits(route);
    }
    await page.getByRole('link', { name: 'Close' }).waitFor();
    // Bounded line length on large screens.
    await page.goto('/#/exam/bronze');
    expect((await box('main > *')).width).toBeLessThanOrEqual(wide ? width * 0.6 : width);
    await context.close();
  });
}

for (const scheme of ['light', 'dark'] as const) {
  for (const [size, viewport] of [['320', { width: 320, height: 640 }], ['390', { width: 390, height: 780 }], ['desktop', { width: 1280, height: 860 }]] as const) {
    test(`screenshots ${size} ${scheme}`, async ({ browser }) => {
      const context = await newContext(browser, { viewport, colorScheme: scheme, hasTouch: size !== 'desktop', isMobile: size !== 'desktop' });
      const page = await context.newPage();
      const shot = async (name: string) => {
        // Nothing may scroll sideways.
        expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth), name).toBeLessThanOrEqual(0);
        await page.screenshot({ path: `${shots}${size}-${scheme}-${name}.png` });
      };
      await page.goto('/');
      await shot('1-landing');
      await seed(page, 3, ['bronze']);
      await shot('2-home');
      await page.goto('/#/practice');
      await shot('2-practice');
      await page.goto('/#/trophies');
      await shot('2-trophies');
      await page.goto('/#/unit/u04');
      await shot('2-briefing');
      await begin(page);
      await page.locator('textarea, .option input, input[type=text]').first().waitFor();
      if (await page.locator('textarea').count()) await page.locator('textarea').fill('SELECT nme FROM custmers');
      await check(page);
      await feedback(page).or(page.getByText('Fill in every gap')).first().waitFor();
      await feedback(page).first().scrollIntoViewIfNeeded();
      await page.waitForTimeout(1200); // past the entrance animations
      await shot('3-feedback');
      await page.goto('/#/exam/silver');
      await seed(page, 6, ['bronze']);
      await page.goto('/#/exam/silver');
      await page.getByRole('button', { name: 'Start exam' }).click();
      await shot('4-exam');
      await page.getByRole('button', { name: 'Submit exam' }).click();
      await page.getByRole('dialog').getByRole('button', { name: 'Submit' }).click();
      await page.getByText(/^Not passed/).waitFor();
      await page.waitForTimeout(1200); // past the entrance animations
      await shot('5-result');
      await page.goto('/#/profile');
      await main(page).getByRole('link', { name: 'Log in' }).waitFor();
      await shot('6-profile');
      await page.goto('/#/login');
      await shot('7-login');
      await page.goto('/#/sandbox');
      await page.getByRole('button', { name: 'Run', exact: true }).click();
      await page.getByText('row(s).').waitFor();
      await shot('8-sandbox');
      await page.goto('/#/privacy');
      await shot('9-privacy');
      await seedAnalyst(page, 3);
      await shot('10-analyst-home');
      for (const [id, kind] of [['a04-1', 'bar'], ['a04-3', 'histogram'], ['a04-4', 'scatter'], ['a04-5', 'line']]) {
        await goTo(page, id);
        await page.locator(`svg.chart-${kind}`).scrollIntoViewIfNeeded();
        await shot(`11-chart-${kind}`);
      }
      await goTo(page, 'a03-4');
      await page.locator('svg.chart-histogram').waitFor();
      await shot('11-chart-long-histogram');
      await goTo(page, 'a01-3');
      await page.getByLabel(/^Your answer/).fill('84');
      await check(page);
      await feedback(page).scrollIntoViewIfNeeded();
      await page.waitForTimeout(1200); // past the entrance animations
      await shot('12-number-wrong');
      await page.getByLabel(/^Your answer/).fill('31');
      await check(page);
      await expect(feedback(page)).toHaveAttribute('data-code', 'CORRECT');
      await page.waitForTimeout(1200); // past the entrance animations
      await shot('13-number-right');
      await page.evaluate(() => localStorage.setItem('sqltip.track', 'sql'));
      await seed(page, 4, ['bronze']);
      await expect(mapNode(page, 'u05')).toBeInViewport();
      await shot('14-map-current');
      await mapNode(page, 'u05').click();
      await page.waitForTimeout(1200); // past the entrance animations
      await shot('15-sheet');
      await page.keyboard.press('Escape');
      await mapNode(page, 'u07').click();
      await page.waitForTimeout(1200); // past the entrance animations
      await shot('16-sheet-locked');
      await seedAllButLast(page, 9);
      await page.goto('/#/unit/u01');
      await answer(page, unit(1).exercises[5]);
      await check(page);
      await expect(feedback(page)).toHaveAttribute('data-code', 'CORRECT');
      await page.waitForTimeout(1200); // past the entrance animations
      await shot('17-right');
      await next(page);
      await page.locator('.confetti').waitFor();
      await page.waitForTimeout(1800);
      await shot('18-level-complete');
      await context.close();
    });
  }
}

/** The last row can be scrolled to, and nothing lies over it. */
async function reachable(row: Locator) {
  // Its first cell: a wide row does not fit sideways, it scrolls inside its table.
  const cell = row.locator('td').first();
  await cell.evaluate((td) => td.scrollIntoView({ block: 'center', inline: 'nearest' }));
  await expect(cell).toBeInViewport({ ratio: 0.95 });
  expect(await cell.evaluate((td) => {
    const box = td.getBoundingClientRect();
    return td.contains(document.elementFromPoint(box.left + 2, box.top + box.height / 2));
  })).toBe(true);
}

for (const [name, viewport] of [['phone-320', { width: 320, height: 640 }], ['phone-390', { width: 390, height: 844 }], ['landscape', { width: 844, height: 390 }], ['desktop', { width: 1280, height: 800 }]] as const) {
  test(`the schema shows every row and says how many (${name})`, async ({ page }) => {
    await page.setViewportSize(viewport);
    await page.goto('/#/unit/a01');
    await begin(page);
    const wide = viewport.width >= 1100;
    if (!wide) await page.getByRole('button', { name: 'Schema' }).click();
    const schema = wide ? page.locator('.schema-pane') : page.getByRole('dialog');
    const table = (t: string) => schema.locator(`[data-table="${t}"]`);
    for (const [t, total] of [['ab_summary', 8], ['events', 385], ['experiment', 400], ['marketing', 18], ['monthly_sales', 31], ['orders', 177], ['raw_signups', 24], ['users', 200]] as const) {
      const toggle = table(t).locator('.table-toggle');
      if ((await toggle.getAttribute('aria-expanded')) === 'false') await toggle.click();
      await expect(toggle).toContainText(total > 50 ? `First 50 of ${total} rows` : `${total} rows`);
      await expect(table(t).locator('tbody tr')).toHaveCount(Math.min(total, 50));
      if (t !== 'experiment') await toggle.click();
    }
    await page.screenshot({ path: `${shots}schema-${name}-first-page.png` });
    await table('experiment').getByRole('button', { name: 'Show all 400 rows' }).click();
    await expect(table('experiment').locator('tbody tr')).toHaveCount(400);
    await expect(table('experiment').locator('.table-toggle')).toContainText('400 rows');
    await expect(table('experiment').locator('tbody tr').last()).toContainText('400');
    await reachable(table('experiment').locator('tbody tr').last());
    await page.screenshot({ path: `${shots}schema-${name}-last-row.png` });
    // The other tables are still in reach, and a wide table scrolls inside itself, not the page.
    await table('users').locator('.table-toggle').click();
    await reachable(table('users').locator('tbody tr').first());
    await page.screenshot({ path: `${shots}schema-${name}-wide-table.png` });
    const last = table('users').locator('tbody tr').first().locator('td').last();
    await last.scrollIntoViewIfNeeded();
    await expect(last).toBeInViewport({ ratio: 0.95 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  });
}

const phone = { width: 390, height: 844 };
const small = { width: 320, height: 640 };
const desktop = { width: 1280, height: 800 };
const sheet = (page: Page) => page.getByRole('dialog').locator('.answer-sheet');
const showAnswer = (page: Page) => page.getByRole('button', { name: /^Show answer/ });
/** Opens exercise [index] of unit [n], solving nothing. */
async function lessonAt(page: Page, n: number, index: number) {
  await seed(page, n - 1, ['bronze', 'silver'].slice(0, Math.floor((n - 1) / 3)));
  await page.goto(`/#/unit/u${String(n).padStart(2, '0')}`);
  await begin(page);
  for (let i = 0; i < index; i++) await page.getByRole('button', { name: 'Skip' }).click();
}
/** Yours and the right one are one above the other on a phone, side by side on a wide screen, and nothing sticks out. */
async function compared(page: Page, root: Locator, wide: boolean) {
  const [mine, right] = await root.locator('.compare').first().locator('section').all();
  const a = (await mine.boundingBox())!;
  const b = (await right.boundingBox())!;
  if (wide) expect(b.x).toBeGreaterThanOrEqual(a.x + a.width);
  else expect(b.y).toBeGreaterThanOrEqual(a.y + a.height);
  const view = page.viewportSize()!.width;
  for (const box of [a, b]) expect(box.x + box.width).toBeLessThanOrEqual(view);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(view);
}

for (const [name, size] of Object.entries({ small, phone, desktop })) {
  test(`answer sheet of a query, ${name}: sort advice, both results, no XP after seeing it`, async ({ page }) => {
    await page.setViewportSize(size);
    await lessonAt(page, 3, 4);
    const exercise = unit(3).exercises[4];
    // Refused input is not a try, so there is no answer to offer.
    await check(page);
    await expect(feedback(page)).toHaveAttribute('data-code', 'EMPTY_INPUT');
    await expect(showAnswer(page)).toHaveCount(0);

    const typed = 'SELECT name, price FROM products order by name DESC, price ASC LIMIT 4 OFFSET 2';
    await answer(page, exercise, typed);
    await check(page);
    await expect(feedback(page)).toContainText('You sort by name first, so price only matters');
    await expect(feedback(page)).not.toContainText('which columns you select');
    await expect(feedback(page).locator('.explain')).toHaveJSProperty('scrollTop', 0);
    await expect(page.getByRole('button', { name: 'Try again' })).toBeVisible();
    await page.screenshot({ path: `${shots}answer-panel-${name}.png`, animations: 'disabled' });
    expect((await stored(page)).tries[exercise.id].revealed).toBeFalsy();

    await page.getByRole('button', { name: 'Show answer (no XP)' }).click();
    await expect(sheet(page)).toContainText(typed);
    await expect(sheet(page)).toContainText(exercise.solution);
    await expect(sheet(page).getByRole('region', { name: 'Your result' })).toContainText('4 rows');
    await expect(sheet(page).getByRole('region', { name: 'Expected result' })).toContainText('Row 1 is the first that differs');
    await expect(sheet(page).getByRole('img', { name: 'first row that differs' })).toHaveCount(2);
    await compared(page, sheet(page), size === desktop);
    await page.screenshot({ path: `${shots}sheet-query-${name}.png`, animations: 'disabled' });
    await page.getByRole('button', { name: 'Close' }).click();
    expect((await stored(page)).tries[exercise.id].revealed).toBe(true);
    await expect(showAnswer(page)).toHaveText('Show answer');

    await answer(page, exercise);
    await check(page);
    await expect(feedback(page)).toContainText('Correct');
    await expect(showAnswer(page)).toHaveCount(0);
    expect((await stored(page)).solved[exercise.id].xp ?? 0).toBe(0);
  });
}

test('answer sheet: an error in place of a result, and the changed rows when only those expose the answer', async ({ page }) => {
  await lessonAt(page, 7, 0);
  await answer(page, unit(7).exercises[0], 'SELECT name, price FORM products');
  await check(page);
  await page.getByRole('button', { name: 'Show answer (no XP)' }).click();
  await expect(sheet(page).getByRole('region', { name: 'Your result' })).toContainText('looks like a typo for FROM');
  await expect(sheet(page).getByRole('region', { name: 'Expected result' })).toContainText(/\d+ rows?/);
  await page.getByRole('button', { name: 'Close' }).click();
  await answer(page, unit(7).exercises[0], 'SELECT name, price FROM products WHERE price > 224');
  await check(page);
  await expect(feedback(page)).toHaveAttribute('data-code', 'HARDCODED');
  await showAnswer(page).click();
  await expect(sheet(page)).toContainText('wrong when the rows change');
  await expect(sheet(page).getByRole('region', { name: 'Your result on changed data' })).toContainText('first that differs');
});

for (const [name, size] of Object.entries({ phone, desktop })) {
  test(`answer sheet of a choice, ${name}: both options with their reasons`, async ({ page }) => {
    await page.setViewportSize(size);
    await lessonAt(page, 1, 3);
    const options = unit(1).exercises[3].options;
    const chosen = options.findIndex((o: any) => !o.correct);
    await page.locator('.option input').nth(chosen).check();
    await check(page);
    await page.getByRole('button', { name: 'Show answer (no XP)' }).click();
    const plain = (text: string) => text.replaceAll('`', '');
    await expect(sheet(page).getByRole('region', { name: 'Your answer' })).toContainText(plain(options[chosen].why));
    await expect(sheet(page).getByRole('region', { name: 'Correct answer' })).toContainText(plain(options.find((o: any) => o.correct).why));
    await compared(page, sheet(page), size === desktop);
    await page.screenshot({ path: `${shots}sheet-choice-${name}.png`, animations: 'disabled' });
  });

  test(`exam review, ${name}: a sheet for every wrong or empty question, none before`, async ({ page }) => {
    await page.setViewportSize(size);
    await seed(page, 3);
    await page.goto('/#/exam/bronze');
    await page.getByRole('button', { name: 'Start exam' }).click();
    await expect(showAnswer(page)).toHaveCount(0);
    await expect(page.locator('.answer-sheet')).toHaveCount(0);
    // One right, one wrong, the rest empty.
    await answer(page, exams[0].questions[0]);
    await page.getByRole('button', { name: /^Question 2/ }).click();
    await answer(page, exams[0].questions[1], 'SELECT 1');
    await page.getByRole('button', { name: 'Submit exam' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Submit' }).click();
    const sheets = page.locator('.answer-sheet');
    await expect(sheets).toHaveCount(exams[0].questions.length - 1);
    await expect(sheets.getByRole('region', { name: 'Correct answer' })).toHaveCount(exams[0].questions.length - 1);
    await expect(sheets.first()).toContainText('SELECT 1');
    await expect(sheets.nth(1)).toContainText('No answer');
    await compared(page, sheets.first(), size === desktop);
    await sheets.first().scrollIntoViewIfNeeded();
    await page.screenshot({ path: `${shots}sheet-exam-${name}.png`, animations: 'disabled' });
  });
}

for (const [name, size] of Object.entries({ small, phone, desktop })) {
  test(`answer sheet of Power BI tasks, ${name}: order, build and measure, each filled in from the sheet`, async ({ page }) => {
    await page.setViewportSize(size);
    await seedBi(page, 10, ['bi-1', 'bi-2']);
    await page.goto('/#/unit/b11');
    await begin(page);
    const [order, build, dax] = biUnit(11).exercises;
    const mine = sheet(page).getByRole('region', { name: 'Your answer' });
    const right = sheet(page).getByRole('region', { name: 'Correct answer' });
    const shot = (what: string) => page.screenshot({ path: `${shots}sheet-bi-${what}-${name}.png`, animations: 'disabled' });
    const solve = async (copy: string) => {
      await page.getByRole('dialog').getByRole('button', { name: copy }).click();
      await check(page);
      await expect(feedback(page)).toContainText('Correct');
      await next(page);
    };

    await moveUp(page, order.steps[order.start.at(-1)].text).click();
    await check(page);
    await page.getByRole('button', { name: 'Show answer (no XP)' }).click();
    await expect(mine.getByRole('listitem')).toHaveCount(order.steps.length);
    await expect(right.getByRole('listitem').first()).toContainText(order.steps[0].text);
    await compared(page, sheet(page), size === desktop);
    await shot('order');
    await solve('Show in this order');

    for (const i of build.slots.keys()) await page.locator('.slots select').nth(i).selectOption(String(build.answers[0][i] === 0 ? 1 : 0));
    await check(page);
    await page.getByRole('button', { name: 'Show answer (no XP)' }).click();
    await expect(right).toContainText(build.slots[0].options[build.answers[0][0]].text);
    await expect(mine).not.toContainText(build.slots[0].options[build.answers[0][0]].text);
    await compared(page, sheet(page), size === desktop);
    await shot('build');
    await solve('Fill in the answer');

    await answer(page, dax, 'SUM(Sales[Amount]');
    await check(page);
    await page.getByRole('button', { name: 'Show answer (no XP)' }).click();
    // The measure did not run, so its error stands beside the result of the right one.
    await expect(sheet(page).locator('.error')).toBeVisible();
    await expect(sheet(page).getByRole('region', { name: 'Expected result' })).toContainText('Total');
    await page.getByRole('button', { name: 'Close' }).click();
    await answer(page, dax, 'COUNTROWS(Sales)');
    await check(page);
    await showAnswer(page).first().click();
    await expect(sheet(page).getByRole('region', { name: 'Your result' })).toContainText('1400');
    await expect(sheet(page).getByRole('region', { name: 'Expected result' })).toContainText('Row 1 is the first that differs');
    await compared(page, sheet(page), size === desktop);
    await shot('dax');
    await solve('Copy into editor');
    const { solved } = await stored(page);
    for (const e of [order, build, dax]) expect(solved[e.id].xp ?? 0).toBe(0);
  });
}

test('Power BI exam review: a sheet for every wrong or empty question', async ({ page }) => {
  await seedBi(page, 8, ['bi-1']);
  await page.goto('/#/exam/bi-2');
  await page.getByRole('button', { name: 'Start exam' }).click();
  const { questions } = exams.find((e: any) => e.id === 'bi-2');
  await answerBi(page, questions[0]);
  await page.getByRole('button', { name: /^Question 2/ }).click();
  await answer(page, questions[1], 'COUNTROWS(Sales)');
  await page.getByRole('button', { name: 'Submit exam' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Submit' }).click();
  const sheets = page.locator('.answer-sheet');
  await expect(sheets).toHaveCount(questions.length - 1);
  await expect(sheets.getByRole('region', { name: 'Correct answer' })).toHaveCount(questions.length - 1);
  await expect(sheets.first().getByRole('region', { name: 'Expected result' })).toContainText('Total');
  await expect(sheets.nth(1)).toContainText('No answer');
  await noSideways(page, 'review');
});

test('every prompt fits a 320 px screen', async ({ page }) => {
  await page.setViewportSize(small);
  await lessonAt(page, 1, 0);
  const prompts = [
    ...Array.from({ length: 12 }, (_, i) => [unit(i + 1), content(`units/a${String(i + 1).padStart(2, '0')}.json`)]).flat().flatMap((u: any) => u.exercises),
    ...exams.flatMap((e: any) => e.questions),
  ].map((e: any) => e.prompt as string);
  const wide = await page.locator('.prompt').evaluate((el, all) => all.filter((text) => {
    el.textContent = text.replaceAll('`', '');
    return document.documentElement.scrollWidth > window.innerWidth || el.scrollWidth > el.clientWidth;
  }), prompts);
  expect(wide).toEqual([]);
});
