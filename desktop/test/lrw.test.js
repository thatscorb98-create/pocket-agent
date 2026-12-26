'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { tmpDirs } = require('./helpers');
const Keys = require('../src/lib/keys');
const Lrw = require('../src/lib/lrw');
const LrwTools = require('../src/lib/lrw-tools');
const Tools = require('../src/lib/tools');
const Steps = require('../src/lib/steps');
const Files = require('../src/lib/files');
const Memory = require('../src/lib/memory');
const Sync = require('../src/lib/sync');

const KEYS = {
  gemini: 'g-key', nvidia: '', kitani: 'k-key',
  stripeRestricted: 'rk_live_SECRETSTRIPE123', stripeWebhook: 'whsec_SECRETWEBHOOK123',
  agentmail: 'am_SECRETAGENTMAIL123', tavily: 'tvly-SECRETTAVILY123',
};

function makeRes(status, data) {
  const text = typeof data === 'string' ? data : JSON.stringify(data);
  return {
    ok: status >= 200 && status < 300, status,
    text: async () => text,
    json: async () => JSON.parse(text),
    headers: { get: () => '' },
  };
}

function fakeFetch(handler) {
  const calls = [];
  const fn = async (url, opts) => {
    calls.push({ url: String(url), opts: opts || {} });
    return handler(String(url), opts || {});
  };
  fn.calls = calls;
  return fn;
}

function env({ incognito = false, approve = async () => true, fetchImpl = null, keys = KEYS } = {}) {
  const t = tmpDirs();
  const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp, incognito: () => incognito });
  const memory = { isIncognito: () => incognito, remember: () => ({ ok: false, message: 'off' }), recallText: () => '' };
  const lrw = new Lrw.LrwWorkspace({ dir: path.join(t.userData, 'lrw'), files, incognito: () => incognito });
  const opened = [];
  const runner = new Tools.ToolRunner({
    memory, files, readers: {}, keys, lrw, fetchImpl,
    approve,
    openDemo: async (f) => { opened.push(f); return 'opened'; },
  });
  return { t, files, memory, lrw, runner, opened };
}

test('keys loader picks the four new keys and masks every secret in error text', () => {
  const k = Keys.loadKeys({
    STRIPE_RESTRICTED_KEY: KEYS.stripeRestricted,
    STRIPE_WEBHOOK_SECRET: KEYS.stripeWebhook,
    AGENTMAIL_API_KEY: KEYS.agentmail,
    TAVILY_API_KEY: KEYS.tavily,
  }, {});
  assert.equal(k.stripeRestricted, KEYS.stripeRestricted);
  assert.equal(k.stripeWebhook, KEYS.stripeWebhook);
  assert.equal(k.agentmail, KEYS.agentmail);
  assert.equal(k.tavily, KEYS.tavily);
  const masked = Keys.maskSecrets(`bad ${KEYS.stripeRestricted} Bearer ${KEYS.tavily} sk_live_ABC123`, k);
  assert.equal(masked.includes('SECRET'), false);
  assert.equal(masked.includes('sk_live_ABC123'), false);
  assert.match(masked, /\[hidden\]/);
  const s = Keys.statusLines(k);
  assert.equal(JSON.stringify(s).includes('SECRET'), false);
  assert.equal(s.present.stripeRestricted, true);
  assert.equal(s.present.agentmail, true);
  assert.equal(s.present.tavily, true);
  const empty = Keys.loadKeys({}, {});
  assert.equal(empty.tavily, '');
  assert.equal(Keys.statusLines(empty).present.stripeRestricted, false);
});

test('workspace defaults: real zeros, nodes and links ready for the canvas, separate file survives restart', async () => {
  const t = tmpDirs();
  const dir = path.join(t.userData, 'lrw');
  const w1 = new Lrw.LrwWorkspace({ dir });
  const def = w1.load();
  assert.equal(def.name, 'Local Reach Workshop');
  assert.equal(def.money.earnedCents, 0);
  assert.equal(def.money.pendingCents, 0);
  assert.deepEqual(Lrw.moneyView(def), { earned: '$0.00', pending: '$0.00', earnedCents: 0, pendingCents: 0, leads: 0, demos: 0, drafts: 0 });
  assert.equal(def.workflow.nodes.length, 9);
  assert.equal(def.workflow.links.length, 8);
  assert.equal(def.workflow.links[0].from, 'study');
  assert.equal(def.workflow.links[0].to, 'pick');
  assert.equal(def.schedule.time, '09:00');
  assert.equal(def.brief.area, 'Cleveland and northeast Ohio');
  await w1.update((w) => { w.leads.push({ id: 'l1', name: 'Real Shop', address: '1 Main St, Cleveland, OH', url: 'https://example.com', gap: 'no site' }); });
  const w2 = new Lrw.LrwWorkspace({ dir });
  const loaded = w2.load();
  assert.equal(loaded.leads.length, 1);
  assert.equal(Lrw.moneyView(loaded).leads, 1);
  assert.equal(Lrw.moneyView(loaded).earnedCents, 0);
  const raw = JSON.parse(fs.readFileSync(path.join(dir, 'workspace.json'), 'utf8'));
  assert.equal(raw.leads[0].name, 'Real Shop');
  // Abliterated never reads or writes the workspace.
  const off = new Lrw.LrwWorkspace({ dir, incognito: () => true });
  assert.equal(off.load(), null);
  assert.equal(await off.save(def), null);
  assert.equal((await off.setScheduleTime('10:30')).ok, false);
  t.cleanup();
});

test('schedule rule is due once a day at or after the chosen local time', () => {
  const ws = Lrw.defaultWorkspace();
  ws.schedule.time = '09:00';
  const at = (h, m) => new Date(2026, 11, 26, h, m, 0).getTime();
  assert.equal(Lrw.isDue(ws, at(8, 59)), false);
  assert.equal(Lrw.isDue(ws, at(9, 0)), true);
  assert.equal(Lrw.isDue(ws, at(15, 30)), true);
  ws.schedule.lastRunDay = Lrw.localDay(at(9, 30));
  assert.equal(Lrw.isDue(ws, at(10, 0)), false);
  ws.schedule.enabled = false;
  ws.schedule.lastRunDay = '';
  assert.equal(Lrw.isDue(ws, at(10, 0)), false);
  ws.schedule.enabled = true;
  ws.schedule.time = '14:15';
  assert.equal(Lrw.isDue(ws, at(14, 14)), false);
  assert.equal(Lrw.isDue(ws, at(14, 15)), true);
  assert.match(Lrw.autoStartLine(ws), /started on its own: daily run at 14:15/);
});

test('Tavily search returns real titles, links and snippets with a plain step label', async () => {
  const fetchImpl = fakeFetch(async (url) => {
    assert.equal(url, 'https://api.tavily.com/search');
    return makeRes(200, { results: [{ title: 'Cleveland Barbers', url: 'https://clebarbers.example', content: 'Open since 1998, no website.' }] });
  });
  const e = env({ fetchImpl });
  const r = await e.runner.run({ name: 'web_search', args: { query: 'Cleveland barber shop no website' } });
  assert.equal(r.ok, true);
  assert.match(r.text, /Found 1 results/);
  assert.match(r.text, /Cleveland Barbers/);
  assert.match(r.text, /https:\/\/clebarbers\.example/);
  assert.match(r.text, /no website/);
  assert.equal(Steps.stepLabel({ name: 'web_search', args: { query: 'Cleveland barber shop no website' } }), 'Searching the web for: Cleveland barber shop no website');
  assert.equal(fetchImpl.calls[0].opts.headers.Authorization, 'Bearer ' + KEYS.tavily);
  e.t.cleanup();
});

test('Stripe payment link and refund wait for the approval card and never call before yes', async () => {
  let answer = false;
  const fetchImpl = fakeFetch(async (url, opts) => {
    if (url.endsWith('/v1/payment_intents/pi_123')) return makeRes(200, { id: 'pi_123', amount: 34900, amount_received: 34900, currency: 'usd', status: 'succeeded' });
    if (url.endsWith('/v1/payment_links')) return makeRes(200, { id: 'plink_1', url: 'https://buy.stripe.com/test_123' });
    if (url.endsWith('/v1/refunds')) return makeRes(200, { id: 're_1', status: 'succeeded' });
    return makeRes(404, { error: { message: 'not found' } });
  });
  const seen = [];
  const e = env({ fetchImpl, approve: async (d) => { seen.push(d); return answer; } });
  const denied = await e.runner.run({ name: 'stripe_payment_link', args: { amount: 349, description: 'One-page website for Real Shop' } });
  assert.equal(denied.ok, false);
  assert.match(denied.text, /Denied/);
  assert.equal(fetchImpl.calls.length, 0);
  assert.equal(seen.length, 1);
  assert.match(seen[0].detail, /\$349\.00/);
  assert.match(seen[0].detail, /One-page website for Real Shop/);
  assert.match(seen[0].asked, /Create a payment link for \$349\.00/);
  answer = true;
  const ok = await e.runner.run({ name: 'stripe_payment_link', args: { amount: 349, description: 'One-page website for Real Shop' } });
  assert.equal(ok.ok, true);
  assert.match(ok.text, /https:\/\/buy\.stripe\.com\/test_123/);
  assert.equal(fetchImpl.calls.length, 1);
  const body = fetchImpl.calls[0].opts.body;
  assert.match(body, /unit_amount%5D=34900/);
  assert.match(body, /currency%5D=usd/);
  assert.equal(fetchImpl.calls[0].opts.headers.Authorization.startsWith('Basic '), true);
  // Refund: read payment first, then ask approval with exact amount.
  answer = false;
  const before = fetchImpl.calls.length;
  const rd = await e.runner.run({ name: 'stripe_refund', args: { payment_intent: 'pi_123', amount: 100, reason: 'Duplicate charge' } });
  assert.equal(rd.ok, false);
  assert.equal(fetchImpl.calls.length, before + 1);
  assert.equal(fetchImpl.calls[before].url.endsWith('/v1/payment_intents/pi_123'), true);
  const last = seen[seen.length - 1];
  assert.match(last.asked, /Refund \$100\.00 for payment pi_123/);
  assert.match(last.detail, /Duplicate charge/);
  answer = true;
  const ro = await e.runner.run({ name: 'stripe_refund', args: { payment_intent: 'pi_123', amount: 100, reason: 'Duplicate charge' } });
  assert.equal(ro.ok, true);
  assert.match(ro.text, /Refund succeeded for \$100\.00/);
  const refundCall = fetchImpl.calls[fetchImpl.calls.length - 1];
  assert.match(refundCall.opts.body, /amount=10000/);
  assert.match(refundCall.opts.body, /payment_intent=pi_123/);
  e.t.cleanup();
});

test('AgentMail reads only own inbox, drafts without sending, and send waits for approval with full text', async () => {
  let answer = false;
  const fetchImpl = fakeFetch(async (url, opts) => {
    if (url.endsWith('/v0/inboxes')) return makeRes(200, { inboxes: [{ inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' }] });
    if (url.includes('/messages?')) return makeRes(200, { messages: [{ message_id: 'm1', subject: 'Hello', from: 'a@b.com' }] });
    if (url.endsWith('/drafts')) return makeRes(200, { draft_id: 'draft_1' });
    if (url.endsWith('/messages/send')) return makeRes(200, { message_id: 'sent_1' });
    return makeRes(404, { error: { message: 'not found' } });
  });
  const seen = [];
  const e = env({ fetchImpl, approve: async (d) => { seen.push(d); return answer; } });
  const inbox = await e.runner.run({ name: 'mail_inbox', args: { limit: 5 } });
  assert.equal(inbox.ok, true);
  assert.match(inbox.text, /Found 1 messages in Rook's own inbox/);
  assert.equal(fetchImpl.calls.some((c) => c.url.endsWith('/v0/inboxes/rook%40agentmail.to/messages?limit=5')), true);
  const draft = await e.runner.run({ name: 'mail_draft', args: { to: 'owner@shop.com', subject: 'A simple website for Real Shop', text: 'Hello there' } });
  assert.equal(draft.ok, true);
  assert.match(draft.text, /Nothing was sent/);
  assert.equal(fetchImpl.calls.some((c) => c.url.endsWith('/messages/send')), false);
  answer = false;
  const before = fetchImpl.calls.length;
  const no = await e.runner.run({ name: 'mail_send', args: { to: 'owner@shop.com', subject: 'A simple website for Real Shop', text: 'Hello there, full text.' } });
  assert.equal(no.ok, false);
  assert.equal(fetchImpl.calls.length, before);
  assert.equal(seen.length, 1);
  assert.match(seen[0].detail, /To: owner@shop\.com/);
  assert.match(seen[0].detail, /Subject: A simple website for Real Shop/);
  assert.match(seen[0].detail, /Hello there, full text\./);
  answer = true;
  const yes = await e.runner.run({ name: 'mail_send', args: { to: 'owner@shop.com', subject: 'A simple website for Real Shop', text: 'Hello there, full text.' } });
  assert.equal(yes.ok, true);
  assert.match(yes.text, /Email sent to owner@shop\.com/);
  e.t.cleanup();
});

test('Abliterated refuses Stripe and mail plainly, makes no network call and saves nothing', async () => {
  const fetchImpl = fakeFetch(async () => { throw new Error('network must not be called'); });
  const e = env({ incognito: true, fetchImpl });
  for (const call of [
    { name: 'stripe_payment_link', args: { amount: 349, description: 'x' } },
    { name: 'stripe_refund', args: { payment_intent: 'pi_1' } },
    { name: 'mail_inbox', args: {} },
    { name: 'mail_draft', args: { subject: 's', text: 't' } },
    { name: 'mail_send', args: { to: 'a@b.com', subject: 's', text: 't' } },
    { name: 'lrw_save_lead', args: { name: 'Shop', url: 'https://x.test' } },
    { name: 'lrw_make_demo', args: { lead: 'Shop' } },
    { name: 'lrw_save_draft', args: { subject: 's', text: 't' } },
  ]) {
    const r = await e.runner.run(call);
    assert.equal(r.ok, false, call.name);
    assert.match(r.text, /Abliterated mode:/, call.name);
  }
  assert.equal(fetchImpl.calls.length, 0);
  assert.equal(fs.existsSync(path.join(e.t.userData, 'lrw', 'workspace.json')), false);
  assert.equal(fs.existsSync(path.join(e.t.docs, 'lrw-demo-shop.html')), false);
  e.t.cleanup();
});

test('mocked LRW money loop saves real leads, builds and opens a demo, drafts outreach and sends nothing', async () => {
  const fetchImpl = fakeFetch(async (url, opts) => {
    if (url === 'https://api.tavily.com/search') {
      return makeRes(200, { results: [
        { title: 'Euclid Barber Co', url: 'https://euclidbarber.example', content: 'Barber shop at 123 Lake Shore Blvd, Euclid, OH 44123. Call (216) 555-0101. No website listed.' },
        { title: 'Cleveland Lawn Care', url: 'https://clelawn.example', content: 'Lawn service in Cleveland, Ohio. No online booking.' },
      ] });
    }
    if (url.endsWith('/v0/inboxes')) return makeRes(200, { inboxes: [{ inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' }] });
    if (url.endsWith('/drafts')) return makeRes(200, { draft_id: 'draft_77' });
    return makeRes(404, { error: { message: 'not found' } });
  });
  const e = env({ fetchImpl });
  const search = await e.runner.run({ name: 'web_search', args: { query: 'Euclid Ohio barber shop no website', max_results: 5 } });
  assert.equal(search.ok, true);
  const leadOk = await e.runner.run({ name: 'lrw_save_lead', args: {
    name: 'Euclid Barber Co', address: '123 Lake Shore Blvd, Euclid, OH 44123', url: 'https://euclidbarber.example',
    phone: '(216) 555-0101', gap: 'No website listed', niche: 'Barber shop', service: 'Website', source: 'Tavily',
  } });
  assert.equal(leadOk.ok, true);
  const demo = await e.runner.run({ name: 'lrw_make_demo', args: { lead: 'Euclid Barber Co', service: 'Website', phone: '(216) 555-0101', address: '123 Lake Shore Blvd, Euclid, OH 44123', hook: 'Barber shop in Euclid.' } });
  assert.equal(demo.ok, true);
  const demoFile = path.join(e.t.docs, 'lrw-demo-euclid-barber-co.html');
  assert.equal(fs.existsSync(demoFile), true);
  const html = fs.readFileSync(demoFile, 'utf8');
  assert.match(html, /Euclid Barber Co/);
  assert.match(html, /viewport/);
  assert.match(html, /tel:/);
  const opened = await e.runner.run({ name: 'lrw_open_demo', args: { file: 'lrw-demo-euclid-barber-co.html' } });
  assert.equal(opened.ok, true);
  assert.equal(e.opened.length, 1);
  const msg = 'Hi, I saw Euclid Barber Co is a barber shop in Euclid with no website listed. I build one-page sites for local shops for $349 one time. Could I call for a short chat this week?\n\nIf you would rather not hear from me, reply stop and I will not write again.';
  const draft = await e.runner.run({ name: 'lrw_save_draft', args: { lead: 'Euclid Barber Co', to: 'owner@euclidbarber.example', subject: 'A simple website for Euclid Barber Co', text: msg } });
  assert.equal(draft.ok, true);
  assert.match(draft.text, /Nothing was sent/);
  const ws = e.lrw.load();
  assert.equal(ws.leads.length, 1);
  assert.equal(ws.demos.length, 1);
  assert.equal(ws.drafts.length, 1);
  assert.equal(ws.drafts[0].providerDraft, 'draft_77');
  assert.equal(ws.drafts[0].status, 'pending');
  assert.equal(ws.money.earnedCents, 0);
  assert.equal(ws.money.pendingCents, 0);
  assert.equal(ws.workflow.nodes.find((n) => n.id === 'demo').status, 'done');
  assert.equal(ws.workflow.nodes.find((n) => n.id === 'approval').status, 'blocked');
  assert.equal(fetchImpl.calls.some((c) => c.url.endsWith('/messages/send')), false);
  assert.equal(Steps.stepLabel({ name: 'lrw_make_demo', args: { lead: 'Euclid Barber Co' } }), 'Building demo page: Euclid Barber Co');
  // Run record marks today done so auto-start does not repeat in the same day.
  await e.lrw.recordRun({ trigger: 'manual', summary: 'Nothing was sent.' });
  assert.equal(e.lrw.load().schedule.lastRunDay, Lrw.localDay());
  assert.equal(e.lrw.load().runs.length, 1);
  e.t.cleanup();
});

test('LRW workspace sync record uses reserved lrw-workspace id and is ignored by the user-task mirror', async () => {
  const t = tmpDirs();
  const store = new Sync.SyncStore(path.join(t.userData, 'sync'));
  const rows = store.read('tasks');
  rows.push({ id: 'lrw-workspace', deleted: false, updatedAt: 123, data: { workspace: JSON.stringify(Lrw.defaultWorkspace(123)), updatedAt: 123 } });
  store.write('tasks', rows);
  const rec = store.read('tasks').find((r) => r.id === 'lrw-workspace');
  assert.equal(JSON.parse(rec.data.workspace).name, 'Local Reach Workshop');
  const memoryFile = new Memory.MemoryFile(t.userData);
  const mirror = new Sync.DesktopMirror(memoryFile);
  const ids = new Sync.SyncIds(store.readIds());
  const before = JSON.stringify(memoryFile.load());
  mirror.apply('tasks', rec, ids);
  assert.equal(JSON.stringify(memoryFile.load()), before);
  t.cleanup();
});
