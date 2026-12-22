import { createInterface } from 'node:readline';
import { chromium, type ElementHandle, type Page } from 'playwright';
import { installGuard, type Identity } from './guard.ts';
import { Wall } from './wall.ts';

/**
 * One browser for one run. It reads one JSON command per line and answers each with one line: open, look, press. It
 * decides nothing: what to press, whether that is allowed and whether it worked are the caller's questions. When its
 * input closes, because the run is over or the caller died, it goes away with its browser and everything in it.
 *
 *   node src/driver.ts http://127.0.0.1:8116
 */
type Command =
  | { cmd: 'open'; url: string }
  | { cmd: 'look'; screenshot?: string }
  | { cmd: 'press'; number: number; guarded: boolean };
/** CHANGED and NOT_PRESSED: no down, up or click can have reached the page (hover isn't checked). Any doubt is UNKNOWN. */
type Verdict = 'PRESSED' | 'CHANGED' | 'NOT_PRESSED' | 'UNKNOWN';

const limit = { timeout: 2_000 };
const allowed = new URL(process.argv[2] ?? '');

const wall = new Wall();
// WebRTC sends UDP, which no HTTP proxy carries: confine it to the proxy too, which forwards nothing.
const browser = await chromium.launch({ args: ['--force-webrtc-ip-handling-policy=disable_non_proxied_udp'] });
const context = await browser.newContext({
  viewport: { width: 1280, height: 720 },
  proxy: { server: await wall.start(), bypass: allowed.host },
  acceptDownloads: false,
});
await context.addInitScript(installGuard);
const page: Page = await context.newPage();

/** The numbers of the last look. They keep counting up, so a number from an older page is simply unknown. */
let seen = new Map<number, { handle: ElementHandle<Element>; identity: Identity }>();
let lastNumber = 0;

async function look(screenshot?: string) {
  await page.waitForLoadState('load', limit).catch(() => {}); // an error page may still be on its way in
  const guarded = await page.evaluate(() => '__guard' in window).catch(() => false);
  if (!guarded) return { url: page.url(), page: '', elements: [], refused: wall.takeRefused() }; // nothing to press here
  const controls = page.getByRole('link').or(page.getByRole('button')); // what is visible and has that role
  const plainRows = page.getByRole('row').filter({ has: page.getByRole('cell'), hasNot: page.getByRole('button') });
  const elements: (Identity & { number: number | null })[] = [];
  seen = new Map();
  for (const handle of await controls.or(plainRows).elementHandles() as ElementHandle<Element>[]) {
    const identity = await handle.evaluate(node => window.__guard.identity(node));
    const number = identity.role === 'row' ? null : ++lastNumber; // a row without a button is only there to be read
    if (number !== null) seen.set(number, { handle, identity });
    elements.push({ number, ...identity });
  }
  if (screenshot) await page.screenshot({ path: screenshot });
  const heading = elements[0]?.page ?? await page.evaluate(() => window.__guard.heading()); // what the guard compares
  return { url: page.url(), page: heading, elements, refused: wall.takeRefused() };
}

async function press(number: number, guarded: boolean): Promise<{ verdict: Verdict; detail: string }> {
  const target = seen.get(number);
  if (target === undefined) return { verdict: 'NOT_PRESSED', detail: `no element ${number} in the last look` };
  const { handle, identity } = target;

  // Nothing here uses the mouse, so when it fails, the driver knows that nothing was pressed.
  try {
    await handle.waitForElementState('enabled', limit);
    await handle.scrollIntoViewIfNeeded(limit); // waits until it stops moving, too
    const obstacle = guarded ? await handle.evaluate((node, was) => window.__guard.arm(node, was), identity) : null;
    if (obstacle !== null) return { verdict: 'NOT_PRESSED', detail: obstacle };
  } catch (error) {
    return { verdict: 'NOT_PRESSED', detail: firstLine(error) };
  }

  // From here on only the guard can tell. An error isn't proof: the press may be on its way.
  const failure = await handle.click(limit).then(() => '', firstLine); // with all of Playwright's own checks
  await page.waitForLoadState('load', limit).catch(() => {});
  if (!guarded) return { verdict: failure === '' ? 'PRESSED' : 'UNKNOWN', detail: failure };
  const heard = await page.evaluate(() => window.__guard.delivery()).catch(() => null);
  if (heard === null) return { verdict: 'UNKNOWN', detail: 'the page was replaced' };
  if (heard.clicked) return { verdict: 'PRESSED', detail: failure };
  if (heard.passed > 0) return { verdict: 'UNKNOWN', detail: 'the page changed halfway through the press' };
  if (heard.found === null) return { verdict: 'UNKNOWN', detail: failure || 'the guard heard nothing of the press' };
  if (heard.reopened) return { verdict: 'UNKNOWN', detail: 'the page was reopened, so it may have heard the press first' };
  return { verdict: 'CHANGED', detail: `now "${heard.found.name}" in ${heard.found.row} (${heard.found.page})` };
}

async function run(command: Command): Promise<unknown> {
  switch (command.cmd) {
    case 'open': return { status: (await page.goto(command.url))?.status() ?? 0 };
    case 'look': return look(command.screenshot);
    case 'press': return press(command.number, command.guarded);
  }
}

const firstLine = (error: unknown) => String(error).split('\n')[0] ?? '';

for await (const line of createInterface({ input: process.stdin })) {
  let answer: unknown;
  try {
    answer = await run(JSON.parse(line) as Command);
  } catch (error) {
    answer = { error: firstLine(error) };
  }
  process.stdout.write(JSON.stringify(answer) + '\n');
}
await browser.close();
process.exit(0);
