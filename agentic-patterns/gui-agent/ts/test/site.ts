import { spawn } from 'node:child_process';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';

/**
 * The test pages' own helpers. tell() reports synchronously, so a report has arrived before the driver answers its next
 * command. onGo(f) runs f when the test says so (go()), and reports when it has.
 */
const helpers = `const tell = p => { const x = new XMLHttpRequest(); x.open('POST', p, false); x.send() };
  const $ = s => document.querySelector(s);
  const onGo = f => fetch('/go').then(() => { f(); tell('/went') });
  const who = () => $('.who')?.textContent ?? '?';
  const hit = (what = who()) => tell('/hit?' + encodeURIComponent(what));
  const swap = () => { $('.who').textContent = 'B' };`;

/** A page with a heading, some body and a script that may use the helpers above. */
export const page = (body: string, script = '', heading = 'Tomorrow') =>
  `<!doctype html><meta charset=utf-8><title>t</title><h1>${heading}</h1>${body}<script>${helpers}${script}</script>`;

/** One row with one button, the case most tests start from: the row reads "A" until the test changes it. */
export const ROW = '<table><tr><td class=who>A</td><td><button>Cancel</button></td></tr></table>';

/** A small site on a free port: the pages it is given, what they report, and a gate the test opens. */
export class TestSite {
  hits: string[] = [];
  readonly url: Promise<string>;
  private readonly server: Server;
  private waiting: ServerResponse | null = null;
  private arrived: (() => void) | null = null;
  private went: (() => void) | null = null;

  constructor(pages: Record<string, string>, extra?: (q: IncomingMessage, s: ServerResponse) => boolean | void) {
    this.server = createServer((q, s) => {
      const url = new URL(q.url ?? '/', 'http://site');
      if (url.pathname === '/hit') return void (this.hits.push(decodeURIComponent(url.search.slice(1))), s.end());
      if (url.pathname === '/go') return void (this.waiting = s, this.arrived?.());
      if (url.pathname === '/went') return void (s.end(), this.went?.());
      if (extra?.(q, s)) return;
      const html = pages[url.pathname.slice(1)];
      if (html === undefined) return void s.writeHead(404).end();
      s.writeHead(200, { 'content-type': 'text/html' }).end(html);
    });
    this.url = new Promise(ready => this.server.listen(0, '127.0.0.1', () =>
      ready(`http://127.0.0.1:${(this.server.address() as AddressInfo).port}`)));
  }

  /** Lets the page's onGo run, and waits until it has. */
  async go(): Promise<void> {
    while (this.waiting === null) await new Promise<void>(r => this.arrived = r);
    const done = new Promise<void>(r => this.went = r);
    this.waiting.end('go');
    this.waiting = null;
    await done;
  }

  /** Drops what an earlier page reported. Its pending /go is cut off, not answered, so it can't report again later. */
  reset(): void {
    this.hits = [];
    this.waiting?.destroy();
    this.waiting = null;
  }

  close(): Promise<void> {
    this.reset();
    this.server.closeAllConnections();
    return new Promise(done => this.server.close(() => done()));
  }
}

export interface Element { number: number | null; page: string; role: string; name: string; row: string }
export interface Look { url: string; page: string; elements: Element[]; refused: string[] }
export interface Pressed { verdict: string; detail: string }

/** The driver as Java runs it: a child process, one JSON line in, one out. */
export class Driver {
  readonly exited: Promise<number | null>;
  private readonly process;
  private readonly answers: { answer: (line: unknown) => void; fail: (why: Error) => void }[] = [];

  constructor(site: string, script = fileURLToPath(new URL('../src/driver.ts', import.meta.url))) {
    this.process = spawn(process.execPath, [script, site], { stdio: ['pipe', 'pipe', 'inherit'] });
    createInterface({ input: this.process.stdout }).on('line', line => this.answers.shift()?.answer(JSON.parse(line)));
    this.exited = new Promise(done => this.process.on('exit', code => {
      this.answers.splice(0).forEach(waiting => waiting.fail(new Error(`the driver exited (${code}) before answering`)));
      done(code);
    }));
  }

  get pid(): number { return this.process.pid ?? -1; }

  send<T>(command: object): Promise<T> {
    return new Promise((answer, fail) => {
      this.answers.push({ answer: answer as (line: unknown) => void, fail });
      this.process.stdin.write(JSON.stringify(command) + '\n');
    });
  }

  open(url: string) { return this.send<{ status: number; error?: string }>({ cmd: 'open', url }); }
  look() { return this.send<Look>({ cmd: 'look' }); }
  press(number: number | null, guarded = true) { return this.send<Pressed>({ cmd: 'press', number, guarded }); }

  /** Closes its input, as Java does at the end of a run, and waits for the exit code. */
  stop(): Promise<number | null> {
    if (!this.process.stdin.writableEnded) this.process.stdin.end();
    return this.exited;
  }
}

/** The first button in a look, else the first link. */
export const target = (look: Look) =>
  look.elements.find(e => e.role === 'button') ?? look.elements.find(e => e.role === 'link');
