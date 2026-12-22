/** What the agent was shown about a button: the page's heading, what the button is and says, and its row. The look sends
 *  the model exactly this, and the guard compares exactly this, so the two can't drift apart. */
export interface Identity { page: string; role: string; name: string; row: string }

/** What the guard heard of one press: how many of its events it let through, whether the click was one of them, what
 *  it found in the button's place when it stopped the press, and whether the page had been reopened (document.open()),
 *  so that a listener of the page's may have heard the press before the guard did. */
export interface Delivery { passed: number; clicked: boolean; found: Identity | null; reopened: boolean }

declare global {
  interface Window {
    __guard: {
      heading(): string;
      identity(node: Element): Identity;
      arm(node: Element, seen: Identity): string | null;
      delivery(): Delivery | null;
    };
  }
}

/**
 * Runs in every page before the page's own scripts. Once a press is armed, every one of its events is checked twice on
 * its way to the button: first on the window, then on the button itself, after the page's own capture listeners: is this
 * still the node, and does it still read as it did when the agent chose it? The page runs one task at a time, so nothing
 * but listeners on the button itself, added before the press, gets between the last check and the button's own handler.
 */
export function installGuard(): void {
  const ROW = 'tr, li, [role=row], [role=listitem]';
  const FIELD = 'input:not([type=hidden], [type=password]), select, textarea';
  const tidy = (text: string) => text.replace(/[\u200b-\u200d\u2060\ufeff]/g, '').replace(/\s+/g, ' ').trim();
  const shown = (node: Element) => node.checkVisibility(); // a hidden element's innerText is its whole text
  const text = (node: Element) => shown(node) ? tidy((node as HTMLElement).innerText ?? '') : '';
  /** A clock or a count in a heading changes all the time and says nothing about which page this is. */
  const steady = (heading: string) => tidy(heading.replace(/\b\d{1,2}:\d{2}(:\d{2})?(\s?[ap]\.?m\.?)?/gi, '').replace(/\(\d+\)/g, ''));

  /** What is read out of it: the visible text, what the fields hold, and what pictures and icons are described as. */
  const readable = (node: Element) => tidy([
    text(node),
    ...[...node.querySelectorAll<HTMLInputElement>(FIELD)].filter(shown)
      .map(field => ['checkbox', 'radio'].includes(field.type) ? (field.checked ? '[x]' : '[ ]') : field.value),
    ...[...node.querySelectorAll('img, svg, [role=img]')].filter(shown).map(picture => picture.getAttribute('alt')
      ?? picture.getAttribute('aria-label') ?? picture.querySelector(':scope > title')?.textContent ?? ''),
  ].join(' '));

  const heading = () => steady([...document.querySelectorAll('h1')].map(text).join(' | ') || document.title);
  const identity = (node: Element): Identity => {
    const role = node.getAttribute('role') ?? ({ A: 'link', TR: 'row' }[node.tagName] ?? 'button');
    const name = role === 'row' ? '' : node.getAttribute('aria-label') ?? (node instanceof HTMLInputElement ? node.value : text(node));
    let row = node.closest(ROW); // a row that holds nothing but the button (a menu in a cell) stands for the row around it
    while (row?.parentElement?.closest(ROW) && readable(row) === name) row = row.parentElement.closest(ROW);
    const cells = row === null ? [] : row instanceof HTMLTableRowElement ? [...row.cells] : [row];
    return {
      page: heading(),
      role,
      name,
      // The button's own name is compared as its name. Anything else in its cell belongs to the row.
      row: cells.map(cell => cell.contains(node) ? tidy(readable(cell).replace(name, '')) : readable(cell))
        .filter(cell => cell !== '').join(' | '),
    };
  };
  const same = (a: Identity, b: Identity) =>
    a.page === b.page && a.role === b.role && a.name === b.name && a.row === b.row;

  let armed: { node: Element; seen: Identity } | null = null;
  let heard: Delivery = { passed: 0, clicked: false, found: null, reopened: false };

  const check = (event: Event) => {
    if (armed === null || !event.isTrusted) return; // events the page makes itself are its own business
    const now = identity(armed.node);
    if (heard.found === null && armed.node.contains(event.target as Node) && same(now, armed.seen)) {
      heard.passed++;
      heard.clicked ||= event.type === 'click' && event.currentTarget === armed.node; // the button's own check came last
      return;
    }
    heard.found ??= now; // once stopped, the rest of this press is stopped too
    event.preventDefault();
    event.stopImmediatePropagation();
  };
  const listen = (target: EventTarget) => ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click']
    .forEach(type => target.addEventListener(type, check, { capture: true }));
  listen(window);
  // A listener only the guard has, added once: document.open() takes it away with the guard's own, and a listener the
  // new page adds afterwards would come ahead of the guard's. So arm() and delivery() ask whether this one is still there.
  const probe = `guard-${Math.random()}`;
  let answered = false;
  window.addEventListener(probe, () => { answered = true; });
  const reopened = () => { answered = false; window.dispatchEvent(new Event(probe)); return !answered; };

  const guard = Object.freeze({
    heading,
    identity,
    /** Returns why the button can't be pressed now, or null. It stays armed, so a press that arrives late is checked too. */
    arm(node: Element, seen: Identity) {
      const box = node.getBoundingClientRect();
      const front = document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2);
      if (!node.contains(front)) return 'something covers it';
      const before = reopened();
      listen(window); // adds nothing while they are there; document.open() takes them away
      listen(node);
      armed = { node, seen };
      heard = { passed: 0, clicked: false, found: null, reopened: before };
      return null;
    },
    /** null: no press was armed in this page, so the page that was pressed is gone. */
    delivery: () => armed === null ? null : { ...heard, reopened: heard.reopened || reopened() }, // also during the press
  });
  Object.defineProperty(window, '__guard', { value: guard }); // read-only: the page can't swap it
}
