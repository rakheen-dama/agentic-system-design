// Everything here is set as text, never as HTML: titles, code and comments are other people's words.
const $ = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
const get = async path => { const r = await fetch(path); if (!r.ok) throw new Error(`${path}: ${r.status}`); return r.json(); };
const post = (path, body) => fetch(path, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body ?? {}) });
// GitHub would render the comment's Markdown; here its entities are shown as the characters they stand for.
const plain = s => s.replace(/<!--.*?-->/gs, '').replace(/\*\*/g, '').replace(/<\/?code>/g, '`').replace(/&lt;/g, '<').replace(/&gt;/g, '>')
  .replace(/&#91;/g, '[').replace(/&#93;/g, ']').replace(/&#92;/g, '\\').replace(/&#124;/g, '|').replace(/&amp;/g, '&').trim();
let current = null, shown = '', timer;

async function list() {
  const box = document.getElementById('pulls');
  for (const p of await get('/demo/pulls')) {
    const b = $('button', '', `#${p.number} ${p.title}`);
    b.onclick = () => { current = p.number; shown = ''; [...box.children].forEach(c => c.setAttribute('aria-current', c === b)); show(); };
    box.append(b);
  }
}

function diff(file, comments) {
  const box = $('section', 'file'); box.append($('h3', '', file.path));
  const pre = $('pre'); let head = 0;
  for (const line of file.patch.split('\n').slice(0, -1)) {
    const hunk = line.match(/^@@ -\d+(?:,\d+)? \+(\d+)/);
    if (hunk) { head = +hunk[1]; pre.append($('div', 'l hunk', '…')); continue; }
    if (!head || line.startsWith('\\')) continue;
    const gone = line[0] === '-';
    pre.append($('div', 'l ' + (gone ? 'del' : line[0] === '+' ? 'add' : ''), `${gone ? '    ' : String(head).padStart(4)} ${line}`));
    if (!gone) { comments.filter(c => c.path === file.path && c.line === head).forEach(c => pre.append($('div', 'note', 'review-bot\n' + plain(c.body)))); head++; }
  }
  box.append(pre); return box;
}

async function show() {
  clearTimeout(timer);
  const number = current, d = await get(`/demo/pulls/${number}`);
  const latest = d.reviews.find(r => r.mode === 'LIVE');
  const inside = latest ? await get(`/demo/reviews/${latest.id}`) : null;
  if (number !== current) return;
  const state = JSON.stringify([d, inside]);
  if (state !== shown) {
    shown = state;
    const main = document.getElementById('main'); main.replaceChildren();
    main.append($('h2', '', `#${number} ${d.pull.title}`), $('div', 'soft', `${d.pull.author} · head ${d.pull.headSha.slice(0, 7)}`));
    const ask = $('button', 'ask', 'Comment: @review-bot please review');
    ask.disabled = latest != null && latest.status !== 'DONE';
    ask.onclick = async () => { ask.disabled = true; await post(`/demo/pulls/${number}/comments`, { login: 'priya', text: '@review-bot please review' }); show(); };
    main.append(ask);
    d.posted.forEach(p => main.append($('div', 'card', 'review-bot\n' + plain(p.review.body))));
    const comments = d.posted.flatMap(p => p.comments);
    d.files.forEach(f => main.append(diff(f, comments)));
    if (latest) {
      main.append($('h3', '', 'Behind the scenes'), $('div', 'soft', `${latest.id} · ${latest.version} · ${latest.status}${latest.outcome ? ' · ' + latest.outcome : ''} · ${latest.calls} model calls · $${Number(latest.usd).toFixed(4)} · ${latest.seconds} s`));
      inside.findings.forEach(f => main.append($('div', 'card ' + (f.verdict ?? ''), `Finding ${f.seq}: ${f.verdict ?? 'being checked'}\n${f.finding.explanation}\n\n${f.reason ?? ''}`)));
      inside.experiments.forEach(x => main.append($('div', 'card', `Experiment on finding ${x.finding_seq}: before ${x.base_result}, after ${x.head_result}\n${x.code}`)));
      const steps = $('pre', 'card'); steps.textContent = inside.tools.map(t => `${t.author} ${t.step}: ${t.tool} ${t.tool === 'run_experiment' || t.tool.startsWith('report') || t.tool.startsWith('give') ? '' : t.arguments}`).join('\n');
      main.append(steps);
    }
  }
  timer = setTimeout(show, 1500);
}
list();
