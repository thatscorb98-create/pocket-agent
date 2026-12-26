'use strict';
// Local Reach Workshop (piece 27): separate workspace memory, plain-money view, schedule
// and workflow as nodes + links (ready for the piece 28 canvas).
// Shared JSON contract with the phone. The record travels in the existing tasks sync kind
// as the reserved id "lrw-workspace" and is ignored by the user-task mirror.

const fs = require('node:fs');
const path = require('node:path');

const LRW_RECORD_ID = 'lrw-workspace';
const DEFAULT_TIME = '09:00';

const DEFAULT_BRIEF = {
  sells: 'Cleveland web and marketing shop that builds premium demo sites for local businesses and sells them.',
  prices: [
    { service: 'Website', price: '$349 one time', note: 'A one-page site that shows your hours, your services and a call button, and reads well on a phone.' },
    { service: 'Review replies', price: '$99 one time', note: 'Replies to real customer reviews in a plain, friendly voice.' },
    { service: 'Social media', price: '$199 per month', note: 'Simple local posts and updates.' },
    { service: 'Design', price: '$149 one time', note: 'One clean design piece for the business.' },
  ],
  area: 'Cleveland and northeast Ohio',
  pitchRule: 'Say something true from the listing or page. Name one price in USD once. One ask: a short call. No hype or deadlines. Max 150 words. Opt-out line: If you would rather not hear from me, reply stop and I will not write again.',
};

const WORKFLOW_NODES = [
  ['study', 'Study what LRW sells'],
  ['pick', 'Pick service and niche'],
  ['search', 'Search real Cleveland leads'],
  ['save_leads', 'Save real leads'],
  ['demo', 'Build premium demo page'],
  ['show_demo', 'Open demo page'],
  ['draft', 'Write outreach draft'],
  ['approval', 'Corbin approval for any send or payment'],
  ['payment', 'Collect payment via Stripe'],
];

function defaultWorkflow() {
  return {
    id: 'money-loop',
    name: 'First money loop',
    nodes: WORKFLOW_NODES.map(([id, label]) => ({ id, label, status: id === 'approval' ? 'pending' : 'pending', detail: '' })),
    links: WORKFLOW_NODES.slice(1).map((n, i) => ({ from: WORKFLOW_NODES[i][0], to: n[0] })),
  };
}

function defaultWorkspace(now = Date.now()) {
  return {
    name: 'Local Reach Workshop',
    version: 1,
    updatedAt: now,
    brief: JSON.parse(JSON.stringify(DEFAULT_BRIEF)),
    memory: { worked: [], failed: [], notes: [] },
    money: { currency: 'USD', earnedCents: 0, pendingCents: 0 },
    leads: [],
    demos: [],
    drafts: [],
    schedule: { enabled: true, time: DEFAULT_TIME, lastRunDay: '', lastRunAt: 0 },
    workflow: defaultWorkflow(),
    runs: [],
  };
}

function cleanText(v, max = 400) {
  return String(v == null ? '' : v).replace(/\s+/g, ' ').trim().slice(0, max);
}

function normalize(raw, now = Date.now()) {
  const base = defaultWorkspace(now);
  const o = raw && typeof raw === 'object' ? raw : {};
  const ws = { ...base, ...o };
  ws.name = 'Local Reach Workshop';
  ws.version = 1;
  ws.updatedAt = Number(o.updatedAt) || now;
  const b = o.brief && typeof o.brief === 'object' ? o.brief : {};
  ws.brief = {
    sells: cleanText(b.sells || DEFAULT_BRIEF.sells, 600),
    prices: Array.isArray(b.prices) && b.prices.length ? b.prices.map((p) => ({
      service: cleanText(p.service, 60), price: cleanText(p.price, 60), note: cleanText(p.note, 240),
    })) : JSON.parse(JSON.stringify(DEFAULT_BRIEF.prices)),
    area: cleanText(b.area || DEFAULT_BRIEF.area, 120),
    pitchRule: cleanText(b.pitchRule || DEFAULT_BRIEF.pitchRule, 800),
  };
  const m = o.memory && typeof o.memory === 'object' ? o.memory : {};
  ws.memory = {
    worked: Array.isArray(m.worked) ? m.worked.map((x) => cleanText(x, 400)).filter(Boolean) : [],
    failed: Array.isArray(m.failed) ? m.failed.map((x) => cleanText(x, 400)).filter(Boolean) : [],
    notes: Array.isArray(m.notes) ? m.notes.map((x) => cleanText(x, 400)).filter(Boolean) : [],
  };
  const money = o.money && typeof o.money === 'object' ? o.money : {};
  ws.money = {
    currency: 'USD',
    earnedCents: Math.max(0, Math.round(Number(money.earnedCents) || 0)),
    pendingCents: Math.max(0, Math.round(Number(money.pendingCents) || 0)),
  };
  ws.leads = Array.isArray(o.leads) ? o.leads.filter((x) => x && typeof x === 'object').map((x, i) => ({
    id: cleanText(x.id || `lead-${i + 1}`, 80),
    name: cleanText(x.name, 140),
    address: cleanText(x.address, 220),
    url: cleanText(x.url, 500),
    phone: cleanText(x.phone, 60),
    gap: cleanText(x.gap, 300),
    niche: cleanText(x.niche, 100),
    service: cleanText(x.service, 100),
    source: cleanText(x.source, 100),
    foundAt: Number(x.foundAt) || 0,
  })).filter((x) => x.name) : [];
  ws.demos = Array.isArray(o.demos) ? o.demos.filter((x) => x && typeof x === 'object').map((x, i) => ({
    id: cleanText(x.id || `demo-${i + 1}`, 80),
    lead: cleanText(x.lead, 140),
    file: cleanText(x.file, 160),
    title: cleanText(x.title, 160),
    madeAt: Number(x.madeAt) || 0,
  })).filter((x) => x.file) : [];
  ws.drafts = Array.isArray(o.drafts) ? o.drafts.filter((x) => x && typeof x === 'object').map((x, i) => ({
    id: cleanText(x.id || `draft-${i + 1}`, 80),
    lead: cleanText(x.lead, 140),
    to: cleanText(x.to, 200),
    subject: cleanText(x.subject, 160),
    text: String(x.text == null ? '' : x.text).slice(0, 6000),
    status: cleanText(x.status || 'pending', 30),
    createdAt: Number(x.createdAt) || 0,
    providerDraft: cleanText(x.providerDraft, 160),
  })) : [];
  const s = o.schedule && typeof o.schedule === 'object' ? o.schedule : {};
  ws.schedule = {
    enabled: s.enabled !== false,
    time: /^\d{2}:\d{2}$/.test(String(s.time || '')) ? String(s.time) : DEFAULT_TIME,
    lastRunDay: cleanText(s.lastRunDay, 20),
    lastRunAt: Number(s.lastRunAt) || 0,
  };
  const wf = o.workflow && typeof o.workflow === 'object' ? o.workflow : {};
  const def = defaultWorkflow();
  const nodes = Array.isArray(wf.nodes) ? wf.nodes : def.nodes;
  ws.workflow = {
    id: cleanText(wf.id || def.id, 60),
    name: cleanText(wf.name || def.name, 100),
    nodes: def.nodes.map((d) => {
      const got = nodes.find((n) => n && n.id === d.id);
      return { id: d.id, label: cleanText((got && got.label) || d.label, 120), status: ['pending', 'running', 'done', 'blocked'].includes(got && got.status) ? got.status : 'pending', detail: cleanText((got && got.detail) || '', 300) };
    }),
    links: (Array.isArray(wf.links) && wf.links.length ? wf.links : def.links).map((l) => ({ from: cleanText(l.from, 60), to: cleanText(l.to, 60) })).filter((l) => l.from && l.to),
  };
  ws.runs = Array.isArray(o.runs) ? o.runs.filter((x) => x && typeof x === 'object').slice(-30).map((x) => ({
    at: Number(x.at) || 0,
    trigger: cleanText(x.trigger || 'manual', 40),
    summary: String(x.summary == null ? '' : x.summary).slice(0, 4000),
    leads: Math.max(0, Number(x.leads) || 0),
    demos: Math.max(0, Number(x.demos) || 0),
    drafts: Math.max(0, Number(x.drafts) || 0),
  })) : [];
  return ws;
}

function pad2(n) { return String(n).padStart(2, '0'); }
function localDay(now = Date.now()) {
  const d = new Date(now);
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
}
function localTime(now = Date.now()) {
  const d = new Date(now);
  return `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
}

/** Schedule rule: enabled, due at/after the chosen local time, and not already run today. */
function isDue(ws, now = Date.now()) {
  if (!ws || !ws.schedule) return false;
  if (!ws.schedule.enabled) return false;
  if (ws.schedule.lastRunDay === localDay(now)) return false;
  return localTime(now) >= ws.schedule.time;
}

function autoStartLine(ws) {
  return `Local Reach Workshop started on its own: daily run at ${(ws && ws.schedule && ws.schedule.time) || DEFAULT_TIME}.`;
}

function markNode(ws, id, status, detail = '') {
  if (!ws || !ws.workflow || !Array.isArray(ws.workflow.nodes)) return;
  const n = ws.workflow.nodes.find((x) => x.id === id);
  if (!n) return;
  n.status = status;
  if (detail) n.detail = cleanText(detail, 300);
}

function moneyView(ws) {
  const w = ws || defaultWorkspace();
  const fmt = (c) => '$' + (Math.max(0, Number(c) || 0) / 100).toFixed(2);
  return {
    earned: fmt(w.money && w.money.earnedCents),
    pending: fmt(w.money && w.money.pendingCents),
    earnedCents: Math.max(0, Number(w.money && w.money.earnedCents) || 0),
    pendingCents: Math.max(0, Number(w.money && w.money.pendingCents) || 0),
    leads: (w.leads || []).length,
    demos: (w.demos || []).length,
    drafts: (w.drafts || []).length,
  };
}

function summaryText(ws) {
  const w = normalize(ws);
  const m = moneyView(w);
  const lines = [
    `${w.name} — ${w.brief.area}`,
    `Sells: ${w.brief.sells}`,
    'Prices: ' + w.brief.prices.map((p) => `${p.service} ${p.price}`).join('; '),
    `Money: earned ${m.earned}, pending ${m.pending}; leads ${m.leads}, demos ${m.demos}, drafts ${m.drafts}`,
  ];
  if (w.leads.length) lines.push('Leads: ' + w.leads.map((l) => `${l.name} — ${l.url || l.address || 'no link'}`).join(' | '));
  if (w.demos.length) lines.push('Demos: ' + w.demos.map((d) => `${d.lead}: ${d.file}`).join(' | '));
  if (w.drafts.length) lines.push('Drafts: ' + w.drafts.map((d) => `${d.to || '(no email)'} — ${d.subject} [${d.status}]`).join(' | '));
  if (w.memory.worked.length) lines.push('Worked: ' + w.memory.worked.join(' | '));
  if (w.memory.failed.length) lines.push('Failed: ' + w.memory.failed.join(' | '));
  return lines.join('\n');
}

function slugify(name) {
  const s = String(name || 'lead').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 40);
  return s || 'lead';
}

function esc(s) {
  return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

/** Premium one-page demo site (phone first, real business facts only). */
function buildDemoHtml({ lead, service = 'Website', title = '', phone = '', address = '', hook = '' }) {
  const name = cleanText(lead || 'Local Business', 120) || 'Local Business';
  const serv = cleanText(service || 'Website', 100) || 'Website';
  const pageTitle = cleanText(title || `${name} — ${serv} in Cleveland`, 160);
  const tel = cleanText(phone, 40);
  const addr = cleanText(address, 200);
  const line = cleanText(hook || `${name} helps neighbors in Cleveland with ${serv.toLowerCase()}. Call today and talk to a real person.`, 300);
  const telHref = tel.replace(/[^0-9+]/g, '');
  return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(pageTitle)}</title>
<style>
  :root { --ink:#0d1b2a; --muted:#516072; --brand:#0f6b53; --brand2:#0a4f3d; --gold:#e8b04b; --cream:#f7f4ee; --card:#ffffff; }
  * { box-sizing:border-box; }
  html { scroll-behavior:smooth; }
  body { margin:0; font-family:Georgia, 'Times New Roman', serif; color:var(--ink); background:var(--cream); line-height:1.6; }
  .wrap { width:min(1080px, 92vw); margin:0 auto; }
  header { background:var(--ink); color:#fff; padding:18px 0; position:sticky; top:0; z-index:5; box-shadow:0 4px 18px rgba(0,0,0,.18); }
  .bar { display:flex; align-items:center; justify-content:space-between; gap:12px; }
  .logo { font-weight:700; letter-spacing:.04em; font-size:20px; }
  .logo small { display:block; font-family:system-ui, sans-serif; font-size:11px; letter-spacing:.16em; text-transform:uppercase; color:#bfd8cf; font-weight:600; }
  nav a { color:#e8eef5; text-decoration:none; font-family:system-ui, sans-serif; font-size:14px; margin-left:18px; }
  .hero { padding:64px 0 56px; background:radial-gradient(circle at 85% 20%, rgba(232,176,75,.38), transparent 45%), linear-gradient(135deg, #0f6b53, #09382c); color:#fff; }
  .hero-grid { display:grid; grid-template-columns:1.2fr .8fr; gap:36px; align-items:center; }
  .eyebrow { font-family:system-ui, sans-serif; text-transform:uppercase; letter-spacing:.18em; font-size:12px; font-weight:700; color:#ffe0a3; margin:0 0 12px; }
  h1 { font-size:clamp(34px, 6vw, 62px); line-height:1.05; margin:0 0 18px; letter-spacing:-.01em; }
  .hero p { font-size:clamp(17px, 2.2vw, 21px); max-width:620px; color:#eaf4f0; margin:0 0 28px; }
  .btn { display:inline-block; background:var(--gold); color:#1a1405; padding:16px 26px; border-radius:999px; font-family:system-ui, sans-serif; font-weight:800; font-size:17px; text-decoration:none; box-shadow:0 8px 24px rgba(0,0,0,.25); }
  .btn.ghost { background:transparent; color:#fff; border:2px solid rgba(255,255,255,.65); box-shadow:none; margin-left:10px; }
  .badge { background:rgba(255,255,255,.12); border:1px solid rgba(255,255,255,.25); border-radius:20px; padding:22px; font-family:system-ui, sans-serif; }
  .badge b { display:block; font-size:34px; color:#ffe0a3; }
  .badge span { font-size:14px; color:#e6f0ec; }
  section { padding:60px 0; }
  h2 { font-size:clamp(26px, 3.6vw, 38px); margin:0 0 12px; }
  .lead { color:var(--muted); font-size:17px; max-width:680px; margin:0 0 28px; }
  .cards { display:grid; grid-template-columns:repeat(3, 1fr); gap:18px; }
  .card { background:var(--card); border:1px solid #e6e1d7; border-radius:18px; padding:24px; box-shadow:0 10px 28px rgba(13,27,42,.07); }
  .card h3 { margin:0 0 8px; font-size:21px; }
  .card p { margin:0; color:var(--muted); font-size:15px; }
  .reasons { background:#fff; }
  .reason-list { display:grid; grid-template-columns:repeat(2, 1fr); gap:14px 28px; padding:0; margin:0; list-style:none; font-family:system-ui, sans-serif; }
  .reason-list li { padding-left:30px; position:relative; color:#22313f; }
  .reason-list li:before { content:'✓'; position:absolute; left:0; top:0; color:var(--brand); font-weight:800; }
  .contact { background:var(--ink); color:#fff; }
  .contact .lead { color:#c9d5e2; }
  .contact-grid { display:grid; grid-template-columns:1fr 1fr; gap:24px; }
  .contact-box { background:rgba(255,255,255,.07); border:1px solid rgba(255,255,255,.16); border-radius:18px; padding:26px; font-family:system-ui, sans-serif; }
  .contact-box a { color:#ffe0a3; font-weight:700; }
  footer { padding:28px 0; text-align:center; color:#6b7785; font-family:system-ui, sans-serif; font-size:13px; }
  .demo-note { background:#fff7e6; border-top:1px solid #f0d9a8; color:#6a4b11; font-family:system-ui, sans-serif; font-size:12.5px; text-align:center; padding:10px 14px; }
  @media (max-width: 760px) {
    .hero-grid, .cards, .contact-grid, .reason-list { grid-template-columns:1fr; }
    nav { display:none; }
    .hero { padding:46px 0 42px; }
    .btn { display:block; text-align:center; margin:0 0 12px; }
    .btn.ghost { margin-left:0; }
    header .btn { display:inline-block; padding:10px 16px; font-size:14px; margin:0; }
  }
</style>
</head>
<body>
<div class="demo-note">Demo page built by Local Reach Workshop for ${esc(name)} — not published yet.</div>
<header>
  <div class="wrap bar">
    <div class="logo">${esc(name)}<small>${esc(serv)} · Cleveland, Ohio</small></div>
    <nav><a href="#services">Services</a><a href="#why">Why us</a><a href="#contact">Contact</a></nav>
    ${tel ? `<a class="btn" href="tel:${esc(telHref)}">Call ${esc(tel)}</a>` : `<a class="btn" href="#contact">Call today</a>`}
  </div>
</header>
<section class="hero">
  <div class="wrap hero-grid">
    <div>
      <p class="eyebrow">Local and trusted in Cleveland</p>
      <h1>${esc(name)}</h1>
      <p>${esc(line)}</p>
      ${tel ? `<a class="btn" href="tel:${esc(telHref)}">Call ${esc(tel)}</a>` : `<a class="btn" href="#contact">Call today</a>`}
      <a class="btn ghost" href="#services">See ${esc(serv)}</a>
    </div>
    <div class="badge">
      <b>Cleveland</b>
      <span>Neighbors helping neighbors. Real people, real service, no runaround.</span>
    </div>
  </div>
</section>
<section id="services">
  <div class="wrap">
    <p class="eyebrow" style="color:#0f6b53">What we do</p>
    <h2>${esc(serv)} done right</h2>
    <p class="lead">A clear look at what ${esc(name)} offers, written for a phone screen and easy to read at a glance.</p>
    <div class="cards">
      <div class="card"><h3>${esc(serv)}</h3><p>Friendly help from people who know the neighborhood and pick up the phone.</p></div>
      <div class="card"><h3>Clear prices</h3><p>Ask for a straight answer and a plain quote before any work starts.</p></div>
      <div class="card"><h3>Easy to reach</h3><p>Tap to call${tel ? ` ${esc(tel)}` : ''} or stop by${addr ? ` ${esc(addr)}` : ' and say hello'}.</p></div>
    </div>
  </div>
</section>
<section id="why" class="reasons">
  <div class="wrap">
    <h2>Why neighbors call ${esc(name)}</h2>
    <ul class="reason-list">
      <li>Local business in Cleveland, Ohio</li>
      <li>One tap to call from any phone</li>
      <li>Plain answers and honest prices</li>
      <li>${esc(serv)} for homes and small businesses</li>
    </ul>
  </div>
</section>
<section id="contact" class="contact">
  <div class="wrap">
    <h2>Ready to talk? Call today.</h2>
    <p class="lead">Have a question about ${esc(serv)}? Reach out and ask for a short call. We will tell you plainly what you need and what it costs.</p>
    <div class="contact-grid">
      <div class="contact-box">
        <p style="margin:0 0 6px;color:#bfd8cf;font-size:12px;text-transform:uppercase;letter-spacing:.14em;font-weight:700">Call</p>
        ${tel ? `<p style="font-size:26px;margin:0 0 14px"><a href="tel:${esc(telHref)}">${esc(tel)}</a></p>` : '<p style="margin:0 0 14px">Ask for a short call and we will call back.</p>'}
        <p style="margin:0;color:#c9d5e2;font-size:14px">Monday to Saturday, daytime hours.</p>
      </div>
      <div class="contact-box">
        <p style="margin:0 0 6px;color:#bfd8cf;font-size:12px;text-transform:uppercase;letter-spacing:.14em;font-weight:700">Visit</p>
        <p style="font-size:18px;margin:0 0 14px">${esc(addr || 'Cleveland, Ohio')}</p>
        <p style="margin:0;color:#c9d5e2;font-size:14px">Serving Cleveland and northeast Ohio.</p>
      </div>
    </div>
  </div>
</section>
<footer>Demo preview made by Local Reach Workshop · ${esc(name)} · Cleveland and northeast Ohio</footer>
</body>
</html>`;
}

class LrwWorkspace {
  constructor({ dir, files = null, syncService = null, incognito = () => false, clock = () => Date.now() } = {}) {
    this.dir = dir;
    this.filePath = path.join(dir, 'workspace.json');
    this.files = files;
    this.syncService = syncService;
    this.incognito = incognito;
    this.clock = clock;
  }

  off() { return !!this.incognito(); }

  load() {
    if (this.off()) return null;
    let raw = null;
    try { raw = JSON.parse(fs.readFileSync(this.filePath, 'utf8')); } catch (e) { raw = null; }
    if (raw) return normalize(raw, this.clock());
    // First run on this machine: try the synced copy from the phone.
    let fromSync = null;
    try { fromSync = this.syncService ? this.syncService.lrwWorkspace() : null; } catch (e) { fromSync = null; }
    if (fromSync) {
      const ws = normalize(fromSync, this.clock());
      this.writeLocal(ws);
      return ws;
    }
    return defaultWorkspace(this.clock());
  }

  writeLocal(ws) {
    try {
      fs.mkdirSync(this.dir, { recursive: true });
      const tmp = this.filePath + '.tmp';
      fs.writeFileSync(tmp, JSON.stringify(ws, null, 2) + '\n', 'utf8');
      fs.renameSync(tmp, this.filePath);
      return true;
    } catch (e) { return false; }
  }

  async save(ws) {
    if (this.off()) return null;
    const next = normalize(ws, this.clock());
    next.updatedAt = this.clock();
    this.writeLocal(next);
    if (this.syncService) {
      try { await this.syncService.upsertLrwWorkspace(next); } catch (e) { /* local save already done */ }
    }
    return next;
  }

  async update(fn) {
    if (this.off()) return null;
    const ws = this.load();
    await fn(ws);
    return this.save(ws);
  }

  async pullFromSync() {
    if (this.off()) return false;
    let remote = null;
    try { remote = this.syncService ? this.syncService.lrwWorkspace() : null; } catch (e) { remote = null; }
    if (!remote) return false;
    const r = normalize(remote, this.clock());
    let local = null;
    try { local = normalize(JSON.parse(fs.readFileSync(this.filePath, 'utf8')), this.clock()); } catch (e) { local = null; }
    if (!local || r.updatedAt > local.updatedAt) {
      this.writeLocal(r);
      return true;
    }
    return false;
  }

  async setScheduleTime(time) {
    if (this.off()) return { ok: false, error: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.' };
    const t = String(time || '').trim();
    if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(t)) return { ok: false, error: 'Use a time like 09:00 (24-hour).' };
    const ws = await this.update((w) => { w.schedule.enabled = true; w.schedule.time = t; });
    return { ok: true, workspace: ws };
  }

  async recordRun({ trigger = 'manual', summary = '' } = {}) {
    if (this.off()) return null;
    const now = this.clock();
    return this.update((ws) => {
      ws.schedule.lastRunDay = localDay(now);
      ws.schedule.lastRunAt = now;
      ws.runs.push({
        at: now, trigger, summary: String(summary || '').slice(0, 4000),
        leads: ws.leads.length, demos: ws.demos.length, drafts: ws.drafts.length,
      });
      if (ws.runs.length > 30) ws.runs = ws.runs.slice(-30);
    });
  }
}

module.exports = {
  LRW_RECORD_ID, DEFAULT_TIME, DEFAULT_BRIEF, defaultWorkspace, defaultWorkflow, normalize,
  localDay, localTime, isDue, autoStartLine, markNode, moneyView, summaryText, slugify,
  buildDemoHtml, LrwWorkspace,
};
