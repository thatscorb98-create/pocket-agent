'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { tmpDirs } = require('./helpers');
const OwnEmail = require('../src/lib/own-email');
const { SyncService } = require('../src/lib/sync-service');
const Sync = require('../src/lib/sync');
const Memory = require('../src/lib/memory');
const Lrw = require('../src/lib/lrw');
const LrwTools = require('../src/lib/lrw-tools');
const Tools = require('../src/lib/tools');
const Files = require('../src/lib/files');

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

test('own email helpers pick only the client_id inbox, keep plain text only and build the full approval detail', () => {
  const list = { inboxes: [
    { inbox_id: 'other@agentmail.to', email: 'other@agentmail.to', client_id: 'someone-else' },
    { inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' },
  ] };
  const own = OwnEmail.ownFromInboxList(list);
  assert.deepEqual(own, { inboxId: 'rook@agentmail.to', address: 'rook@agentmail.to' });
  assert.equal(OwnEmail.ownFromInboxList({ inboxes: [{ inbox_id: 'other@agentmail.to' }] }), null);
  assert.equal(OwnEmail.plainText({ html: '<img src="https://tracker.test/x.png">', preview: 'plain preview' }), 'plain preview');
  assert.equal(OwnEmail.plainText({ html: '<b>html only</b>', extracted_text: 'real plain text' }), 'real plain text');
  const detail = OwnEmail.approvalDetail('rook@agentmail.to', 'owner@shop.test', 'Hello there', 'Full body text.');
  assert.match(detail, /^From: rook@agentmail\.to/);
  assert.match(detail, /To: owner@shop\.test/);
  assert.match(detail, /Subject: Hello there/);
  assert.match(detail, /Full body text\./);
  assert.match(detail, /This email goes out as Corbin, from Rook's own address\./);
  assert.deepEqual(OwnEmail.createBodies()[0], { username: 'rook', display_name: 'Rook', client_id: 'rook-own-inbox-v1' });
});

test('ensureInbox reuses local address and an existing client_id inbox after reinstall, never another inbox', async () => {
  const t = tmpDirs();
  const emailFile = path.join(t.userData, 'email.json');
  const fetchImpl = fakeFetch(async (url, opts) => {
    if (url.endsWith('/v0/inboxes') && opts.method === 'GET') {
      return makeRes(200, { inboxes: [
        { inbox_id: 'rivetbot@agentmail.to', email: 'rivetbot@agentmail.to', client_id: null },
        { inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' },
      ] });
    }
    return makeRes(404, { error: { message: 'not found' } });
  });
  const first = new OwnEmail.OwnEmailService({ key: 'am_secret', filePath: emailFile, fetchImpl, clock: () => 1000 });
  const a = await first.ensureInbox();
  assert.equal(a.ok, true);
  assert.equal(a.address, 'rook@agentmail.to');
  assert.equal(fetchImpl.calls.filter((c) => c.opts.method === 'POST').length, 0);
  assert.equal(fetchImpl.calls.some((c) => c.url.includes('rivetbot')), false);
  // Reopen with local saved data: no API call at all.
  const before = fetchImpl.calls.length;
  const second = new OwnEmail.OwnEmailService({ key: 'am_secret', filePath: emailFile, fetchImpl, clock: () => 2000 });
  const b = await second.ensureInbox();
  assert.equal(b.address, 'rook@agentmail.to');
  assert.equal(fetchImpl.calls.length, before);
  // Simulated reinstall: local file gone; list reuse must never create a second inbox.
  fs.rmSync(emailFile, { force: true });
  const third = new OwnEmail.OwnEmailService({ key: 'am_secret', filePath: emailFile, fetchImpl, clock: () => 3000 });
  const c = await third.ensureInbox();
  assert.equal(c.address, 'rook@agentmail.to');
  assert.equal(fetchImpl.calls.filter((c2) => c2.opts.method === 'POST').length, 0);
  t.cleanup();
});

test('ensureInbox creates once with client_id and retries without username when rook is taken', async () => {
  const t = tmpDirs();
  const emailFile = path.join(t.userData, 'email.json');
  const created = [];
  const fetchImpl = fakeFetch(async (url, opts) => {
    if (url.endsWith('/v0/inboxes') && opts.method === 'GET') return makeRes(200, { inboxes: [] });
    if (url.endsWith('/v0/inboxes') && opts.method === 'POST') {
      const body = JSON.parse(opts.body);
      created.push(body);
      if (body.username) return makeRes(409, { error: { message: 'username taken' } });
      return makeRes(200, { inbox_id: 'rook-auto@agentmail.to', email: 'rook-auto@agentmail.to' });
    }
    return makeRes(404, {});
  });
  const synced = [];
  const svc = new OwnEmail.OwnEmailService({
    key: 'am_secret', filePath: emailFile, fetchImpl, clock: () => 5000,
    syncService: { upsertOwnEmailRecord: async (d) => { synced.push(d); return true; } },
  });
  const out = await svc.ensureInbox();
  assert.equal(out.ok, true);
  assert.equal(out.address, 'rook-auto@agentmail.to');
  assert.equal(created.length, 2);
  assert.equal(created[0].client_id, 'rook-own-inbox-v1');
  assert.equal(created[1].client_id, 'rook-own-inbox-v1');
  assert.equal(created[1].username, undefined);
  assert.equal(synced.length, 1);
  assert.equal(synced[0].address, 'rook-auto@agentmail.to');
  assert.equal(JSON.parse(fs.readFileSync(emailFile, 'utf8')).address, 'rook-auto@agentmail.to');
  t.cleanup();
});

test('Abliterated email is off with no inbox API call and no file written', async () => {
  const t = tmpDirs();
  const emailFile = path.join(t.userData, 'email.json');
  const fetchImpl = fakeFetch(async () => { throw new Error('network must not be called'); });
  const svc = new OwnEmail.OwnEmailService({ key: 'am_secret', filePath: emailFile, incognito: () => true, fetchImpl });
  assert.deepEqual(svc.getInfo(), { ok: true, off: true, address: '', line: 'Email: off' });
  const out = await svc.ensureInbox();
  assert.equal(out.ok, false);
  assert.equal(out.off, true);
  assert.equal((await svc.listMessages()).ok, false);
  assert.equal((await svc.sendEmail('a@b.com', 's', 't')).ok, false);
  assert.equal(fetchImpl.calls.length, 0);
  assert.equal(fs.existsSync(emailFile), false);
  t.cleanup();
});

test('send is rate limited after five an hour and keeps the draft; API failure says unavailable and keeps the draft', async () => {
  const t = tmpDirs();
  const emailFile = path.join(t.userData, 'email.json');
  const t0 = 100000000;
  const fetchImpl = fakeFetch(async (url, opts) => {
    if (url.endsWith('/v0/inboxes') && opts.method === 'GET') return makeRes(200, { inboxes: [{ inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' }] });
    if (url.endsWith('/messages/send')) return makeRes(200, { message_id: 'msg_ok' });
    return makeRes(404, {});
  });
  const svc = new OwnEmail.OwnEmailService({ key: 'am_secret', filePath: emailFile, fetchImpl, clock: () => t0 });
  for (let i = 0; i < 5; i++) {
    const r = await svc.sendEmail('owner@shop.test', `s${i}`, `body ${i}`);
    assert.equal(r.ok, true);
  }
  const limited = await svc.sendEmail('owner@shop.test', 's6', 'body 6');
  assert.equal(limited.ok, false);
  assert.equal(limited.limit, true);
  assert.match(limited.error, /Email send limit reached/);
  assert.equal(svc.load().drafts.some((d) => d.subject === 's6'), true);

  const failFetch = fakeFetch(async (url, opts) => {
    if (url.endsWith('/v0/inboxes') && opts.method === 'GET') return makeRes(200, { inboxes: [{ inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' }] });
    return makeRes(503, { error: { message: 'down' } });
  });
  const t1 = tmpDirs();
  const svc2 = new OwnEmail.OwnEmailService({ key: 'am_secret', filePath: path.join(t1.userData, 'email.json'), fetchImpl: failFetch, clock: () => 2000 });
  const failed = await svc2.sendEmail('owner@shop.test', 'Failed draft', 'Keep this body');
  assert.equal(failed.ok, false);
  assert.match(failed.error, /Email is not available right now/);
  assert.equal(svc2.load().drafts.some((d) => d.subject === 'Failed draft' && d.text === 'Keep this body'), true);
  assert.equal(JSON.stringify(failed).includes('am_secret'), false);
  t.cleanup(); t1.cleanup();
});

test('phone address sync record round-trips in tasks and is ignored by the user-task mirror', async () => {
  const t = tmpDirs();
  const memoryFile = new Memory.MemoryFile(t.userData);
  const syncDir = path.join(t.userData, 'sync');
  const svc = new SyncService({ memoryFile, syncDir, auth: { token: () => '', login: () => '' }, key: 'k', clock: () => 1000, incognito: () => false });
  assert.equal(svc.ownEmailRecord(), null);
  await svc.upsertOwnEmailRecord({ address: 'rook@agentmail.to', inboxId: 'rook@agentmail.to', updatedAt: 1234 });
  const rec = svc.ownEmailRecord();
  assert.deepEqual(rec, { address: 'rook@agentmail.to', inboxId: 'rook@agentmail.to', updatedAt: 1234 });
  const store = new Sync.SyncStore(syncDir);
  const row = store.read('tasks').find((r) => r.id === 'settings-own-email');
  assert.ok(row);
  const mirror = new Sync.DesktopMirror(memoryFile);
  const ids = new Sync.SyncIds(store.readIds());
  const before = JSON.stringify(memoryFile.load());
  mirror.apply('tasks', row, ids);
  assert.equal(JSON.stringify(memoryFile.load()), before);
  t.cleanup();
});

test('mail_send approval shows From and that it goes out as Corbin; only yes sends; unavailable keeps draft', async () => {
  const t = tmpDirs();
  const keys = { gemini: '', nvidia: '', kitani: '', stripeRestricted: '', stripeWebhook: '', agentmail: 'am_SECRET123', tavily: '' };
  const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp, incognito: () => false });
  const memory = { isIncognito: () => false, remember: () => ({ ok: false }), recallText: () => '' };
  let fail = false;
  const fetchImpl = fakeFetch(async (url, opts) => {
    if (url.endsWith('/v0/inboxes') && opts.method === 'GET') return makeRes(200, { inboxes: [{ inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' }] });
    if (url.endsWith('/messages/send')) return fail ? makeRes(503, {}) : makeRes(200, { message_id: 'sent_1' });
    return makeRes(404, {});
  });
  const ownEmail = new OwnEmail.OwnEmailService({ key: keys.agentmail, fetchImpl, clock: () => 1000 });
  const seen = [];
  let answer = false;
  const runner = new Tools.ToolRunner({
    memory, files, readers: {}, keys, ownEmail, fetchImpl,
    approve: async (d) => { seen.push(d); return answer; },
  });
  const no = await runner.run({ name: 'mail_send', args: { to: 'owner@shop.test', subject: 'Hello', text: 'Full body here.' } });
  assert.equal(no.ok, false);
  assert.equal(seen.length, 1);
  assert.match(seen[0].detail, /^From: rook@agentmail\.to/);
  assert.match(seen[0].detail, /To: owner@shop\.test/);
  assert.match(seen[0].detail, /Subject: Hello/);
  assert.match(seen[0].detail, /Full body here\./);
  assert.match(seen[0].detail, /This email goes out as Corbin, from Rook's own address\./);
  assert.equal(fetchImpl.calls.some((c) => c.url.endsWith('/messages/send')), false);
  answer = true;
  const yes = await runner.run({ name: 'mail_send', args: { to: 'owner@shop.test', subject: 'Hello', text: 'Full body here.' } });
  assert.equal(yes.ok, true);
  assert.match(yes.text, /Email sent to owner@shop\.test from rook@agentmail\.to/);
  fail = true;
  const failed = await runner.run({ name: 'mail_send', args: { to: 'owner@shop.test', subject: 'Keep me', text: 'Saved draft.' } });
  assert.equal(failed.ok, false);
  assert.match(failed.text, /Email is not available right now/);
  assert.equal(ownEmail.load().drafts.some((d) => d.subject === 'Keep me'), true);
  t.cleanup();
});

test('LRW saved draft carries From and email failure keeps the workspace draft with plain note', async () => {
  const t = tmpDirs();
  const keys = { gemini: '', nvidia: '', kitani: '', stripeRestricted: '', stripeWebhook: '', agentmail: 'am_SECRET123', tavily: '' };
  const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp, incognito: () => false });
  const memory = { isIncognito: () => false, remember: () => ({ ok: false }), recallText: () => '' };
  const lrw = new Lrw.LrwWorkspace({ dir: path.join(t.userData, 'lrw'), files, incognito: () => false });
  const fetchImpl = fakeFetch(async (url, opts) => {
    if (url.endsWith('/v0/inboxes') && opts.method === 'GET') return makeRes(200, { inboxes: [{ inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' }] });
    if (url.endsWith('/drafts')) return makeRes(503, {});
    return makeRes(404, {});
  });
  const ownEmail = new OwnEmail.OwnEmailService({ key: keys.agentmail, fetchImpl, clock: () => 1000 });
  const runner = new Tools.ToolRunner({ memory, files, readers: {}, keys, lrw, ownEmail, fetchImpl, approve: async () => true });
  const msg = 'Hi, I saw your shop has no website. I build one-page sites for local shops for $349 one time. Could we have a short call?\n\nIf you would rather not hear from me, reply stop and I will not write again.';
  const draft = await runner.run({ name: 'lrw_save_draft', args: { lead: 'Real Shop', to: 'owner@shop.test', subject: 'A simple website for Real Shop', text: msg } });
  assert.equal(draft.ok, true);
  assert.match(draft.text, /From: rook@agentmail\.to/);
  assert.match(draft.text, /Email is not available right now/);
  const ws = lrw.load();
  assert.equal(ws.drafts.length, 1);
  assert.equal(ws.drafts[0].from, 'rook@agentmail.to');
  assert.equal(ws.drafts[0].status, 'pending');
  assert.match(ws.drafts[0].text, /reply stop/);
  t.cleanup();
});

test('desktop Settings exposes My email Copy and preload has emailGet', () => {
  const main = fs.readFileSync(path.join(__dirname, '..', 'src', 'main', 'main.js'), 'utf8');
  const preload = fs.readFileSync(path.join(__dirname, '..', 'src', 'main', 'preload.js'), 'utf8');
  const renderer = fs.readFileSync(path.join(__dirname, '..', 'src', 'renderer', 'app.js'), 'utf8');
  const pkg = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'package.json'), 'utf8'));
  assert.match(main, /rook:emailGet/);
  assert.match(main, /OwnEmail\.OwnEmailService/);
  assert.match(preload, /emailGet: \(\) => ipcRenderer\.invoke\('rook:emailGet'\)/);
  assert.match(renderer, /My email/);
  assert.match(renderer, /copyEmailBtn/);
  assert.match(renderer, /Email: off/);
  assert.equal(pkg.version, '0.17.0');
});
