import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createSocket } from 'node:dgram';
import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { after, before, describe, test } from 'node:test';
import { Driver, page, ROW, target, TestSite, type Look } from './site.ts';

/**
 * The driver's guarantees, against a real headless Chromium: a press reaches a button only while what the agent was
 * shown about it is unchanged; "not pressed" is only said when nothing can have landed; nothing outside the allowed
 * site is reached; nothing is left behind.
 */

// What the agent is shown, what changes before the press, and what the page's own handler then reports.
const inView: Record<string, [html: string, row: string]> = {
  inPlaceRows: [page('<table><tbody></tbody></table>', `let orders = ['A', 'C'];
    const render = () => orders.forEach((o, i) => {   // rows reused by position, like a list without keys
      const tr = document.querySelector('tbody').rows[i] ?? document.querySelector('tbody').insertRow();
      if (!tr.cells.length) { tr.insertCell(); const b = document.createElement('button'); b.textContent = 'Cancel';
        b.onclick = () => hit(tr.order); tr.insertCell().append(b); }
      tr.order = o; tr.cells[0].textContent = o; });
    render(); onGo(() => { orders = ['B', 'A', 'C']; render() })`), 'A'],
  nameIsALink: [page('<table><tr><td>12:15</td><td><a class=who href="#x">A</a></td><td><button>Cancel</button></td></tr></table>',
    `$('button').onclick = () => hit(); onGo(swap)`), '12:15 | A'],
  textDirectlyInAnLi: [page('<ul><li>A <button>Cancel</button></li></ul>',
    `$('button').onclick = () => hit($('li').firstChild.data.trim()); onGo(() => { $('li').firstChild.data = 'B ' })`), 'A'],
  aFieldsValue: [page('<table><tr><td><input value=A></td><td><button>Cancel</button></td></tr></table>',
    `$('button').onclick = () => hit($('input').value); onGo(() => { $('input').value = 'B' })`), 'A'],
  textInTheButtonsOwnCell: [page('<table><tr><td>12:15</td><td><b class=who>A</b> <button>Cancel</button></td></tr></table>',
    `$('button').onclick = () => hit(); onGo(swap)`), '12:15 | A'],
  anIconsLabel: [page('<table><tr><td>12:15</td><td><i role=img aria-label=A></i></td><td><button>Cancel</button></td></tr></table>',
    `$('button').onclick = () => hit($('i').ariaLabel); onGo(() => $('i').setAttribute('aria-label', 'B'))`), '12:15 | A'],
  anSvgTitle: [page('<table><tr><td>12:15</td><td><svg width=9 height=9><title>A</title><rect width=9 height=9 /></svg></td><td><button>Cancel</button></td></tr></table>',
    `$('button').onclick = () => hit($('svg title').textContent); onGo(() => { $('svg title').textContent = 'B' })`), '12:15 | A'],
  aMenuInACell: [page('<table><tr><td class=who>A</td><td><ul><li><button>Cancel</button></li></ul></td></tr></table>',
    `$('button').onclick = () => hit(); onGo(swap)`), 'A'],
  thePagesHeading: [page(ROW, `$('button').onclick = () => hit($('h1').textContent);
    onGo(() => { $('h1').textContent = 'The day after' })`), 'A'],
};
// Changes the agent wasn't shown, or that say nothing: these are pressed.
const quiet: Record<string, [html: string, heading: string]> = {
  aClockInTheHeading: [page(ROW, `$('button').onclick = () => hit(); onGo(() => { $('h1').textContent = 'Tomorrow, 10:42' })`,
    'Tomorrow, 10:41'), 'Tomorrow,'],
  aZeroWidthSpace: [page(ROW, `$('button').onclick = () => hit(); onGo(() => { $('.who').textContent = 'A\\u200b' })`), 'Tomorrow'],
  aHiddenCell: [page('<table><tr><td class=who>A</td><td hidden class=secret>x</td><td><button>Cancel</button></td></tr></table>',
    `$('button').onclick = () => hit(); onGo(() => { $('.secret').textContent = 'y' })`), 'Tomorrow'],
};
/** A page that replaces itself with document.open() after loading, writing ROW, a listener of its own, and the swap. */
const replacedThen = (listener: string) => `<!doctype html><script>addEventListener('load', () => setTimeout(() => {
  document.open(); document.write(${JSON.stringify(page(ROW, `$("button").onclick = () => hit(); ${listener}; onGo(swap)`))
    .replace(/<\//g, '<\\/')}); document.close() }))</script>`;
// T5: [page, does the test change it before the press?, the verdict, what the page's handler heard]
const doubts: Record<string, [html: string, changes: boolean, verdict: string, heard: string]> = {
  aLinkThatLoadsAPage: ['<!doctype html><h1>first</h1><a href="/second">Next</a>', false, 'UNKNOWN', ''],
  aButtonThatActsOnMouseDownAndChangesItsRow: [page(ROW,
    `$('button').onmousedown = () => { hit(); $('.who').textContent = 'A done' }; $('button').onclick = () => hit()`), false, 'UNKNOWN', 'A'],
  anOverlayThatAppearsDuringThePress: [page(ROW, `$('button').onclick = () => hit(); addEventListener('pointerdown', () => {
    const d = document.createElement('div'); d.style.cssText = 'position:fixed;inset:0'; document.body.append(d) })`), false, 'UNKNOWN', ''],
  aPageReplacedDuringThePress: [page(ROW, `$('button').onclick = () => hit(); let d = 0; addEventListener('pointermove', () => {
    if (!d) { d = 1; document.open(); document.write('<h1>Tomorrow</h1><p>gone'); document.close() } })`), false, 'UNKNOWN', ''],
  // document.open() takes the guard's listeners away, and the new page may get one of its own in ahead of them before
  // the next press: from then on the guard can't know it heard first, so a stopped press is UNKNOWN, never CHANGED.
  aPageReplacedBeforeThePress: [replacedThen(''), true, 'UNKNOWN', ''],
  aWindowListenerAddedAfterTheReplaceHearsFirst: [replacedThen(`addEventListener('pointerdown', () => hit('early'), true)`),
    true, 'UNKNOWN', 'early'],
  aDocumentListenerAddedAfterTheReplace: [replacedThen(`document.addEventListener('pointerdown', () => hit('early'), true)`),
    true, 'UNKNOWN', ''],
  // Reopened while the press is on its way: the armed button is taken out first, so it keeps the guard's listener, and
  // put back into a row that reads B, behind a window listener of the page's (the code review's second look).
  aPageReopenedDuringThePressThatPutsTheButtonBack: [page(ROW, `$('button').onclick = () => hit(); let d = 0;
    addEventListener('pointermove', () => { if (d) return; d = 1; const b = $('button'); b.remove();
      document.open(); document.write('<h1>Tomorrow</h1><table><tr><td class=who>B</td><td id=c></td></tr></table>');
      document.close(); document.getElementById('c').append(b); addEventListener('pointerdown', () => hit('early'), true) })`),
    false, 'UNKNOWN', 'early+early'],
  aCaptureListenerOfThePageHearsNothingOfAStoppedPress: [page(ROW,
    `$('button').onclick = () => hit(); document.addEventListener('pointerdown', () => hit('early'), true); onGo(swap)`),
    true, 'CHANGED', ''],
  aCaptureListenerOfThePageReRendersTheRowDuringTheClick: [page(ROW,
    `$('button').onclick = () => hit(); document.addEventListener('click', swap, true)`), false, 'UNKNOWN', ''],
  covered: [page(ROW, `$('button').onclick = () => hit(); onGo(() => {
    const d = document.createElement('div'); d.style.cssText = 'position:fixed;inset:0'; document.body.append(d) })`), true, 'NOT_PRESSED', ''],
  disabled: [page(ROW, `$('button').onclick = () => hit(); onGo(() => { $('button').disabled = true })`), true, 'NOT_PRESSED', ''],
  gone: [page(ROW, `$('button').onclick = () => hit(); onGo(() => $('table').remove())`), true, 'NOT_PRESSED', ''],
};
const stress = page(ROW, `const n = { A: 0, B: 0 }; $('button').onclick = () => n[who()]++;
  setInterval(() => { $('.who').textContent = who() === 'A' ? 'B' : 'A' }, 1); onGo(() => hit(JSON.stringify(n)))`);

const pages = { ...Object.fromEntries(Object.entries({ ...inView, ...quiet, ...doubts }).map(([k, v]) => [k, v[0]])),
  second: '<!doctype html><h1>second</h1>', stress };
const site = new TestSite(pages);
let base: string;
let driver: Driver;
before(async () => { base = await site.url; driver = new Driver(base); });
after(async () => { await driver.stop(); await site.close(); });

/** Opens a page and looks until it shows something to press: a page may still be filling itself in. */
async function show(name: string): Promise<Look> {
  site.reset();
  await driver.open(`${base}/${name}`);
  for (;;) { const look = await driver.look(); if (target(look)) return look; }
}

describe('T1 a button whose row changed is not pressed', () => {
  for (const [name, [, row]] of Object.entries(inView)) test(name, async () => {
    for (const guarded of [false, true]) {
      const seen = target(await show(name))!;
      assert.equal(seen.row, row, 'the row the agent is shown');
      assert.equal(seen.page, 'Tomorrow');
      await site.go();
      const { verdict } = await driver.press(seen.number, guarded);
      await driver.look(); // answered after anything still queued in the page
      if (guarded) assert.deepEqual([verdict, site.hits], ['CHANGED', []]);
      else assert.equal(site.hits.length === 1 && site.hits[0] !== seen.row.replace('12:15 | ', ''), true,
        `without the guard another row is acted on (${site.hits}): the case shows the failure`);
    }
  });
  for (const [name, [, heading]] of Object.entries(quiet)) test(`${name} is pressed`, async () => {
    const seen = target(await show(name))!;
    assert.deepEqual([seen.page, seen.row], [heading, 'A']);
    await site.go();
    assert.equal((await driver.press(seen.number)).verdict, 'PRESSED');
    assert.equal(site.hits.length, 1);
  });
});

test('T2 the check holds while the page changes all the time', async () => {
  let look: Look;
  do look = await show('stress'); while (target(look)!.row !== 'A');
  const verdicts: Record<string, number> = {};
  for (let i = 0; i < 200; i++) {
    const { verdict } = await driver.press(target(look)!.number);
    verdicts[verdict] = (verdicts[verdict] ?? 0) + 1;
  }
  await site.go();
  assert.equal(site.hits.length, 1, `one report, from this page: ${site.hits}`);
  const acted = JSON.parse(site.hits[0]!) as { A: number; B: number };
  assert.equal(acted.B, 0, `the page's handler saw the wrong row ${acted.B} times (${JSON.stringify(verdicts)})`);
  assert.ok(acted.A > 0 && acted.A === verdicts['PRESSED'], `some presses got through: ${JSON.stringify(verdicts)}`);
});

test('T3 nothing outside the allowed origin is reached', async () => {
  const kinds = ['fetch', 'image', 'frame', 'socket', 'popup', 'beacon', 'worker', 'redirectedFetch', 'redirectedPage'];
  const heard: string[] = [];
  const outside: Server[] = await Promise.all(kinds.map(kind => new Promise<Server>(ready => {
    const server = createServer((_, s) => { heard.push(kind); s.end('reached'); })
      .on('upgrade', (_, socket) => { heard.push(kind); socket.destroy(); });
    server.listen(0, '127.0.0.1', () => ready(server));
  })));
  const port = (kind: string) => (outside[kinds.indexOf(kind)]!.address() as AddressInfo).port;
  const at = (kind: string) => `http://127.0.0.1:${port(kind)}/${kind}`;
  const attempts = new TestSite({
    attempts: page('', `fetch('${at('fetch')}', { mode: 'no-cors' }).catch(() => 0);
      new Image().src = '${at('image')}';
      document.body.append(Object.assign(document.createElement('iframe'), { src: '${at('frame')}' }));
      new WebSocket('${at('socket').replace('http', 'ws')}');
      window.open('${at('popup')}');
      navigator.sendBeacon('${at('beacon')}', 'x');
      navigator.serviceWorker.register('/worker.js');
      fetch('/redirect?to=${encodeURIComponent(at('redirectedFetch'))}').catch(() => 0);`),
  }, (q, s) => {
    const url = new URL(q.url ?? '/', 'http://site');
    if (url.pathname === '/worker.js') s.writeHead(200, { 'content-type': 'text/javascript' })
      .end(`self.addEventListener('install', e => e.waitUntil(fetch('${at('worker')}', { mode: 'no-cors' }).catch(() => 0)))`);
    else if (url.pathname === '/redirect') s.writeHead(302, { location: url.searchParams.get('to')! }).end();
    else return false;
    return true;
  });
  const allowed = await attempts.url;
  const walled = new Driver(allowed);
  try {
    const refused = new Set<string>();
    const reached = (kind: string) => [...refused].some(origin => origin.endsWith(`:${port(kind)}`));
    // Each attempt fails at the wall, which then names it: wait for every one of them, not for a fixed time.
    const untilRefused = async (wanted: string[]) => {
      for (const deadline = Date.now() + 10_000; !wanted.every(reached) && Date.now() < deadline;) {
        (await walled.look()).refused.forEach(origin => refused.add(origin));
      }
    };
    await walled.open(`${allowed}/attempts`);
    await untilRefused(kinds.slice(0, -1));
    const landed = await walled.open(`${allowed}/redirect?to=${encodeURIComponent(at('redirectedPage'))}`);
    assert.equal(landed.status, 403, "the wall's answer");
    await untilRefused(kinds);
    // An https address gets no tunnel from the wall, and a port the browser itself refuses gets nothing: the browser
    // shows its own error page, which has no guard. A look still works, sees it left the site, and offers nothing.
    for (const address of [`https://127.0.0.1:${port('fetch')}/`, 'https://127.0.0.1:9/']) {
      assert.ok((await walled.open(address)).error, `no page at ${address}`);
      const left = await walled.look();
      assert.doesNotMatch(left.url ?? JSON.stringify(left), new RegExp(`^${allowed}`), 'the agent can see it left the site');
      assert.deepEqual(left.elements, [], 'nothing to press on a page without the guard');
    }
    assert.deepEqual(kinds.filter(kind => !reached(kind)), [], 'refused by the wall');
    assert.deepEqual(heard, [], 'heard outside');
  } finally {
    await walled.stop();
    await attempts.close();
    outside.forEach(server => { server.closeAllConnections(); server.close(); });
  }
});

test('T3 WebRTC reaches nothing outside the allowed origin either', async () => {
  // UDP doesn't go through an HTTP proxy, so the wall alone can't stop it: the browser is told to send WebRTC only
  // through the proxy, which forwards nothing.
  const heard: string[] = [];
  const stun = createSocket('udp4').on('message', () => heard.push('stun'));
  await new Promise<void>(ready => stun.bind(0, '127.0.0.1', ready));
  const at = `stun:127.0.0.1:${stun.address().port}`;
  const rtc = new TestSite({ rtc: page('', `const pc = new RTCPeerConnection({ iceServers: [{ urls: '${at}' }] });
    const found = []; pc.onicecandidate = e => { if (e.candidate) found.push(e.candidate.type ?? 'unknown') };
    pc.createDataChannel('x');
    pc.createOffer().then(offer => pc.setLocalDescription(offer));
    const done = () => hit(found.join(',') || 'none');
    pc.onicegatheringstatechange = () => { if (pc.iceGatheringState === 'complete') done() };
    setTimeout(done, 4000);`) });
  const walled = new Driver(await rtc.url);
  try {
    await walled.open(`${await rtc.url}/rtc`);
    for (const deadline = Date.now() + 8_000; rtc.hits.length === 0 && Date.now() < deadline;) {
      await new Promise(r => setTimeout(r, 50));
    }
    assert.equal(rtc.hits[0], 'none', 'ICE candidates gathered (host, srflx)');
    assert.deepEqual(heard, [], 'the STUN server heard the browser');
  } finally {
    await walled.stop();
    await rtc.close();
    stun.close();
  }
});

test('T4 the browser goes when its input closes, and nothing is kept', async () => {
  const keeper = new TestSite({ keep: `<!doctype html><h1></h1><script>
    document.querySelector('h1').textContent = (document.cookie || 'no cookie') + ', ' + (localStorage.seen ?? 'nothing stored');
    document.cookie = 'seen=1; max-age=3600'; localStorage.seen = 'stored'</script>` });
  const at = `${await keeper.url}/keep`;
  const drivers: Driver[] = [];
  try {
    for (let run = 1; run <= 2; run++) {
      const one = new Driver(await keeper.url);
      drivers.push(one);
      await one.open(at);
      assert.equal((await one.look()).page, 'no cookie, nothing stored', `run ${run}, first page`);
      await one.open(at);
      assert.equal((await one.look()).page, 'seen=1, stored', 'within one run they are kept');
      const children = execFileSync('pgrep', ['-P', String(one.pid)], { encoding: 'utf8' }).trim().split('\n').map(Number);
      assert.ok(children.length > 0, 'the browser runs as a child of the driver');
      assert.equal(await one.stop(), 0, 'exit code');
      const alive = () => children.filter(pid => { try { process.kill(pid, 0); return true; } catch { return false; } });
      for (const deadline = Date.now() + 5_000; alive().length > 0 && Date.now() < deadline;) {
        await new Promise(r => setTimeout(r, 50));
      }
      assert.deepEqual(alive(), [], 'no child left');
    }
  } finally {
    await Promise.all(drivers.map(d => d.stop())); // a no-op for one that has exited
    await keeper.close();
  }
});

describe('T5 a press that may have landed is never called not pressed', () => {
  for (const [name, [, changes, verdict, heard]] of Object.entries(doubts)) test(name, async () => {
    const seen = target(await show(name))!;
    if (changes) await site.go();
    const pressed = await driver.press(seen.number);
    await driver.look();
    assert.deepEqual([pressed.verdict, site.hits.join('+')], [verdict, heard], pressed.detail);
  });
  test('a number from an older look is not pressed', async () => {
    const old = target(await show('covered'))!;
    await driver.look();
    assert.deepEqual([(await driver.press(old.number)).verdict, site.hits], ['NOT_PRESSED', []]);
  });
});
