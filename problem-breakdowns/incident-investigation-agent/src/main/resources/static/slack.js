// The fake Slack's window: polls the read endpoints, renders Slack's mrkdwn subset (*bold*, <url|label>), opens
// evidence as the harness saved it, and sends responders' ratings and confirmations. No framework.
const state = { channel: null, thread: null, investigation: null, finalSeq: null, rendered: '' };
const $ = (id) => document.getElementById(id);

async function getJson(url) {
  const response = await fetch(url);
  if (!response.ok) throw new Error(`${response.status} ${url}`);
  return response.json();
}

function escapeHtml(s) {
  return s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
}

// Slack's links (<https://x|label>) and *bold*, on escaped text; only http(s) links become anchors.
function mrkdwn(text) {
  return escapeHtml(text)
    .replace(/&lt;(https?:\/\/[^|&\s]+)\|([^&]*?)&gt;/g, '<a href="$1" target="_blank" rel="noopener">$2</a>')
    .replace(/\*([^*\n]+)\*/g, '<strong>$1</strong>')
    // Slack's own entities (&amp;lt; after our escape) show as the characters they stand for, as Slack shows them.
    .replace(/&amp;(lt|gt|amp);/g, '&$1;');
}

function item(list, label, current, onClick) {
  const li = document.createElement('li');
  const button = document.createElement('button');
  button.type = 'button';
  button.innerHTML = label;
  button.setAttribute('aria-current', current ? 'true' : 'false');
  button.addEventListener('click', onClick);
  li.append(button);
  list.append(li);
}

async function refreshChannels() {
  const channels = await getJson('/slack/channels');
  const list = $('channels');
  if (channels.length === 0) return;
  if (!state.channel) state.channel = channels[0].channel;
  list.replaceChildren();
  channels.forEach((c) => item(list, `${escapeHtml(c.channel)} <span class="meta">${c.threads} threads</span>`,
    c.channel === state.channel, () => { state.channel = c.channel; state.thread = null; tick(); }));
}

async function refreshThreads() {
  if (!state.channel) return;
  const threads = await getJson(`/slack/threads?channel=${encodeURIComponent(state.channel)}`);
  const list = $('threads');
  list.replaceChildren();
  threads.forEach((t) => {
    const title = t.text.split('\n')[0].replace(/\*/g, '');
    const badge = t.label ? `<span class="badge ${t.label}">${t.label}</span>`
      : `<span class="badge">${escapeHtml(t.status || '')}</span>`;
    item(list, `<span class="thread-title">${escapeHtml(title)}</span>
      <span class="meta">${escapeHtml(t.investigationId || '')} · ${t.replies} replies</span> ${badge}`,
      t.ts === state.thread, () => openThread(t));
  });
}

function openThread(t) {
  state.thread = t.ts;
  state.investigation = t.investigationId;
  state.rendered = '';
  $('thread-title').textContent = `Thread · ${t.investigationId || t.ts}`;
  $('evidence').style.display = 'none';
  tick();
}

async function refreshThread() {
  if (!state.thread) return;
  const posts = await getJson(`/slack/thread?channel=${encodeURIComponent(state.channel)}`
    + `&ts=${encodeURIComponent(state.thread)}`);
  const fingerprint = JSON.stringify(posts);
  if (fingerprint === state.rendered) return; // unchanged: keep the page still while someone reads or types
  state.rendered = fingerprint;
  const box = $('messages');
  box.replaceChildren();
  posts.forEach((p) => {
    const div = document.createElement('div');
    div.className = `msg ${p.kind || ''}`;
    const when = new Date(p.at).toISOString().substring(11, 19);
    div.innerHTML = `<div><span class="who">incident-agent</span><span class="meta">${when} UTC`
      + `${p.kind ? ` · ${p.kind.toLowerCase()} #${p.updateSeq}` : ''}</span></div>`
      + `<div class="text">${mrkdwn(p.text)}</div>`;
    if (p.evidence.length > 0) {
      const chips = document.createElement('div');
      chips.className = 'chips';
      p.evidence.forEach((e) => {
        const chip = document.createElement('button');
        chip.type = 'button';
        chip.className = 'chip';
        chip.textContent = `ev-${e.seq} ${e.headline}`;
        chip.title = `Open ev-${e.seq} as saved (${e.source})`;
        chip.addEventListener('click', () => showEvidence(e.seq));
        chips.append(chip);
      });
      div.append(chips);
    }
    box.append(div);
  });
  const final = posts.find((p) => p.kind === 'FINAL');
  state.finalSeq = final ? final.updateSeq : null;
  $('responders').style.display = final && state.investigation ? 'grid' : 'none';
}

async function showEvidence(seq) {
  const e = await getJson(`/investigations/${encodeURIComponent(state.investigation)}/evidence/${seq}`);
  $('evidence-title').textContent = `ev-${e.seq} · ${e.headline}`;
  $('evidence-meta').textContent = `${e.tool} on ${e.source} by ${e.author}`
    + `${e.truncated ? ' · truncated' : ''}${e.unavailable ? ' · source unavailable' : ''}`
    + `${e.link ? ` · source: ${e.link}` : ''}`;
  $('evidence-body').textContent = e.body;
  $('evidence').style.display = 'block';
}

async function send(url, body, result) {
  const response = await fetch(url, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
  });
  const text = await response.text();
  let detail = text;
  try { detail = JSON.parse(text).detail || JSON.parse(text).message || text; } catch { /* plain text */ }
  result.className = response.ok ? 'result' : 'result error';
  result.textContent = response.ok ? 'Saved. Thank you.' : `Not saved (${response.status}): ${detail}`;
}

$('rate').addEventListener('submit', (event) => {
  event.preventDefault();
  const form = new FormData(event.target);
  send(`/investigations/${encodeURIComponent(state.investigation)}/feedback`, {
    rating: event.submitter.value, comment: form.get('comment'), responder: form.get('responder'),
    update_seq: state.finalSeq,
  }, $('rate-result'));
});

$('confirm').addEventListener('submit', (event) => {
  event.preventDefault();
  const body = Object.fromEntries(new FormData(event.target));
  send(`/investigations/${encodeURIComponent(state.investigation)}/confirmation`, body, $('confirm-result'));
});

$('evidence-close').addEventListener('click', () => { $('evidence').style.display = 'none'; });

async function tick() {
  try {
    await refreshChannels();
    await refreshThreads();
    await refreshThread();
  } catch (e) {
    console.warn(e);
  }
}

tick();
setInterval(tick, 2000);
