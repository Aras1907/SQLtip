import { expect, test as base, type Browser, type BrowserContext, type Page } from '@playwright/test';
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
  await page.getByRole('button', { name: 'Show solution (no XP)' }).click();
  await expect(page.getByRole('heading', { name: 'Solution' })).toBeVisible();
  await page.getByRole('button', { name: 'Copy into editor' }).click();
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
  await tracks.getByRole('button', { name: 'Data analyst' }).click();
  await expect(mapNode(page, 'a01')).toHaveAccessibleName(/^1\. Questions and metrics, current level$/);
  await expect(mapNode(page, 'u01')).toHaveCount(0);
  await mapNode(page, 'a01').click();
  await page.getByRole('dialog').getByRole('link', { name: 'Start' }).click();
  const [first, , third] = analyst(1).exercises;
  await expect(page.getByText(analyst(1).advice)).toBeVisible();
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
  await expect(tracks.getByRole('button', { name: 'Data analyst' })).toHaveAttribute('aria-pressed', 'true');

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
  await expect(tabs.getByRole('link')).toHaveText(['Learn', 'Practice', 'Trophies', 'Profile']);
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
      return ['bronze', 'silver', 'gold', 'pro', 'analyst-1', 'analyst-2', 'analyst-pro'].map((accent) => {
        probe.className = `accent-${accent}`;
        return Math.min(contrast('--accent', '--on-accent'), contrast('--accent', '--bg'), contrast('--accent', '--card'), contrast('--text', '--soft'));
      });
    });
    for (const ratio of worst) expect(ratio, colorScheme).toBeGreaterThanOrEqual(4.5);
    await context.close();
  }
});

const password = 'correct horse 42';
const synced = (page: Page) => expect(page.locator('#sync-status')).toHaveAttribute('data-status', 'synced', { timeout: 15_000 });

async function credentials(page: Page, button: string, email: string, secret = password) {
  await page.goto('/#/profile');
  await page.getByRole('button', { name: button }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Email').fill(email);
  await dialog.getByLabel('Password').fill(secret);
  await dialog.getByRole('button', { name: button === 'Sign in' ? 'Sign in' : 'Create', exact: true }).click();
}
const signOut = async (page: Page) => {
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();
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
  await expect(page.getByText('Signed in as ann@example.com')).toBeVisible();
  expect(await solvedIds(page)).toEqual([id(0)]);
  expect(await documents(page)).toHaveLength(1);

  await signOut(page);
  expect(await solvedIds(page)).toEqual([]);

  await credentials(page, 'Create account', 'ben@example.com');
  await synced(page);
  expect(await solvedIds(page)).toEqual([]);
  await signOut(page);

  await credentials(page, 'Create account', 'ann@example.com');
  await expect(page.getByRole('dialog').getByRole('alert')).toHaveText(/Could not create an account with these details/);
  await page.keyboard.press('Escape');
  await credentials(page, 'Sign in', 'ann@example.com', 'wrong password');
  await expect(page.getByRole('dialog').getByRole('alert')).toHaveText('Email or password is incorrect.');
  await page.keyboard.press('Escape');
  await credentials(page, 'Sign in', 'nobody@example.com', 'wrong password');
  await expect(page.getByRole('dialog').getByRole('alert')).toHaveText('Email or password is incorrect.');
  await page.getByRole('button', { name: 'Forgot password?' }).click();
  await expect(page.getByRole('dialog').getByRole('alert')).toHaveText(/If an account exists/);
  await page.getByRole('dialog').getByLabel('Email').fill('ann@example.com');
  await page.getByRole('button', { name: 'Forgot password?' }).click();
  await expect(page.getByRole('dialog').getByRole('alert')).toHaveText(/If an account exists/);
  await expect.poll(async () => (await (await page.request.get('http://127.0.0.1:9099/emulator/v1/projects/demo-sqltip/oobCodes')).json()).oobCodes.map((c: any) => c.email))
    .toEqual(['ann@example.com']);
  await page.keyboard.press('Escape');

  // A second device.
  const other = await newContext(browser);
  const phone = await other.newPage();
  await credentials(phone, 'Sign in', 'ann@example.com');
  await synced(phone);
  expect(await solvedIds(phone)).toEqual([id(0)]);
  await solveOne(phone, 1);
  await expect.poll(async () => (await documents(page)).some((d) => d.fields.progress.stringValue.includes(id(1)))).toBe(true);
  await credentials(page, 'Sign in', 'ann@example.com');
  await synced(page);
  await expect.poll(() => solvedIds(page)).toEqual([id(0), id(1)]);

  // Offline work catches up.
  await other.setOffline(true);
  await solveOne(phone, 2);
  await phone.goto('/#/profile');
  await expect(phone.locator('#sync-status')).toHaveAttribute('data-status', 'offline', { timeout: 20_000 });
  await phone.getByRole('button', { name: 'Sign out' }).click();
  await expect(phone.getByRole('dialog')).toContainText('has not reached your account');
  await phone.getByRole('button', { name: 'Stay signed in' }).click();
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
  await expect(phone.getByRole('button', { name: 'Sign in' })).toBeVisible();
  expect(await documents(page)).toHaveLength(1);
  await credentials(page, 'Sign in', 'ann@example.com');
  await expect(page.getByRole('dialog').getByRole('alert')).toHaveText('Email or password is incorrect.');
  await other.close();
});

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
      await page.getByRole('button', { name: 'Sign in' }).waitFor();
      await shot('6-profile');
      await page.getByRole('button', { name: 'Create account' }).click();
      await shot('7-dialog');
      await page.keyboard.press('Escape');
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
