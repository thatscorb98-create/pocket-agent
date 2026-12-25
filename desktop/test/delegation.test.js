'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { tmpDirs } = require('./helpers');
const M = require('../src/lib/memory');
const Sync = require('../src/lib/sync');
const Tools = require('../src/lib/tools');
const Files = require('../src/lib/files');
const Readers = require('../src/lib/readers');
const Prompt = require('../src/lib/prompt');
const { SyncService } = require('../src/lib/sync-service');
const { DelegationRules, DelegationSession, RECORD_PREFIX } = require('../src/lib/delegation');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const BOTS = [
  { id: 1, name: 'Rook', job: 'Primary bot.', archived: false },
  { id: 2, name: 'Researcher', job: 'Reads pages.', archived: false },
  { id: 3, name: 'Writer', job: 'Writes text.', archived: false },
  { id: 4, name: 'Checker', job: 'Checks facts.', archived: false },
  { id: 5, name: 'Old', job: 'Archived.', archived: true },
];
const ROOT = { callerBotId: 1, callerName: 'Rook', depth: 0, lineage: [1] };

function makeSession(overrides = {}) {
  const published = [];
  const changes = [];
  const ran = [];
  const session = new DelegationSession({
    bots: () => BOTS,
    timeoutMs: 1000,
    joinTimeoutMs: 3000,
    publish: (rec) => { published.push(JSON.parse(JSON.stringify(rec))); },
    onChange: (rec) => { changes.push(DelegationRules.parseRecord(rec)); },
    runPiece: async (piece) => {
      ran.push(piece.pieceId);
      await sleep(20);
      return `result for ${piece.task}`;
    },
    ...overrides,
  });
  return { session, published, changes, ran };
}

function pieceIdFromStart(text) {
  const m = /piece ([^\s)]+)/.exec(text);
  return m ? m[1] : '';
}

test('delegation rules: resolve bots, self, archived, loop, depth, Abliterated', () => {
  const base = { bots: BOTS, callerBotId: 1, targetWanted: 'Researcher', task: 'Read the page', depth: 0, lineage: [1] };
  const ok = DelegationRules.validate(base);
  assert.equal(ok.ok, true);
  assert.equal(ok.target.id, 2);
  assert.equal(DelegationRules.validate({ ...base, targetWanted: '2' }).ok, true);
  assert.match(DelegationRules.validate({ ...base, targetWanted: 'old' }).error, /no active bot/);
  assert.match(DelegationRules.validate({ ...base, targetWanted: 'Rook' }).error, /itself/);
  assert.match(DelegationRules.validate({ ...base, callerBotId: 2, lineage: [1, 2], targetWanted: 'Rook' }).error, /loop refused/);
  assert.match(DelegationRules.validate({ ...base, depth: 2 }).error, /depth limit/);
  assert.match(DelegationRules.validate({ ...base, activeCount: 3 }).error, /cap reached/);
  assert.match(DelegationRules.validate({ ...base, isIncognito: true }).error, /Abliterated/);
  assert.match(DelegationRules.validate({ ...base, isNormal: false }).error, /Abliterated/);
  assert.match(DelegationRules.validate({ ...base, task: '   ' }).error, /plain task/);
});

test('delegation session: hand-off runs in target and returns usable text, record line, no caller chat', async () => {
  const h = makeSession();
  const out = await h.session.delegate({ ...ROOT, target: 'Researcher', task: 'Find the title', text: 'Caller secret chat text', files: ['notes.txt'] });
  assert.match(out, /^Joined 1 hand-off result:/);
  assert.match(out, /result for Find the title/);
  assert.equal(h.ran.length, 1);
  assert.equal(h.session.activeCount(), 0);
  const start = h.published[0];
  const done = h.published[h.published.length - 1];
  assert.equal(start.id, RECORD_PREFIX + start.data.pieceId);
  assert.equal(start.data.status, 'running');
  assert.equal(done.data.status, 'done');
  assert.equal(done.data.targetBotId, 2);
  assert.equal(done.data.callerBotId, 1);
  assert.deepEqual(done.data.files, ['notes.txt']);
  assert.equal(done.data.text, 'Caller secret chat text');
  // The caller's whole chat never enters the record; only task, supplied text and file names cross.
  assert.ok(!JSON.stringify(done).includes('messages'));
  assert.equal(DelegationRules.handoffLine(done), '→ Researcher took: Find the title · done');
  assert.equal(DelegationRules.handoffLine(start), '→ Researcher took: Find the title');
});

test('delegation split: three pieces join, fourth is refused by cap, join frees a slot', async () => {
  const h = makeSession({ runPiece: async (piece) => { await sleep(60); return `done:${piece.task}`; } });
  const a = await h.session.delegate({ ...ROOT, target: 'Researcher', task: 'piece one', wait: false });
  const b = await h.session.delegate({ ...ROOT, target: 'Researcher', task: 'piece two', wait: false });
  const c = await h.session.delegate({ ...ROOT, target: 'Writer', task: 'piece three', wait: false });
  assert.equal(h.session.activeCount(), 3);
  assert.match(a, /Started hand-off/);
  const refused = await h.session.delegate({ ...ROOT, target: 'Checker', task: 'piece four', wait: false });
  assert.match(refused, /^Error: hand-off cap reached \(3 pieces at once\)/);
  assert.equal(h.session.activeCount(), 3);
  const ids = [pieceIdFromStart(a), pieceIdFromStart(b), pieceIdFromStart(c)];
  const joined = await h.session.join({ ids, waitMs: 2000 });
  assert.match(joined, /Joined 3 hand-off results:/);
  assert.match(joined, /\[1\] Researcher — done — piece: piece one\ndone:piece one/);
  assert.match(joined, /\[2\] Researcher — done — piece: piece two\ndone:piece two/);
  assert.match(joined, /\[3\] Writer — done — piece: piece three\ndone:piece three/);
  assert.equal(h.session.activeCount(), 0);
  const again = await h.session.delegate({ ...ROOT, target: 'Checker', task: 'piece four', wait: false });
  assert.match(again, /Started hand-off/);
  await h.session.join({});
});

test('delegation depth and lineage: depth 2 refuses, loop between two bots is refused', async () => {
  const h = makeSession({ runPiece: async (piece) => { await sleep(10); return 'ok'; } });
  const depthRefused = await h.session.delegate({ callerBotId: 2, callerName: 'Researcher', depth: 2, lineage: [1, 2, 3], target: 'Writer', task: 'too deep' });
  assert.match(depthRefused, /^Error: depth limit reached \(max 2\)/);
  const loop = await h.session.delegate({ callerBotId: 2, callerName: 'Researcher', depth: 1, lineage: [1, 2], target: 'Rook', task: 'go back' });
  assert.match(loop, /^Error: loop refused/);
  const self = await h.session.delegate({ callerBotId: 2, callerName: 'Researcher', depth: 1, lineage: [1, 2], target: 'Researcher', task: 'me' });
  assert.match(self, /^Error: Researcher cannot hand a piece to itself/);
  const deep = await h.session.delegate({ callerBotId: 2, callerName: 'Researcher', depth: 1, lineage: [1, 2], target: 'Writer', task: 'second level' });
  assert.match(deep, /Writer — done — piece: second level\nok/);
  const records = h.published.filter((r) => r.data.status === 'done');
  assert.equal(records[0].data.depth, 2);
  assert.deepEqual(records[0].data.lineage, [1, 2, 3]);
});

test('delegation timeout is reported and the job does not hang', async () => {
  let aborted = false;
  const h = makeSession({
    timeoutMs: 40,
    runPiece: (piece, depth, lineage, signal) => new Promise((resolve, reject) => {
      const t = setTimeout(() => resolve('too late'), 3000);
      signal.addEventListener('abort', () => { aborted = true; clearTimeout(t); const e = new Error('aborted'); e.name = 'AbortError'; reject(e); });
    }),
  });
  const started = Date.now();
  const out = await h.session.delegate({ ...ROOT, target: 'Researcher', task: 'slow piece' });
  const elapsed = Date.now() - started;
  assert.ok(elapsed < 1000, `should finish near the timeout, took ${elapsed}ms`);
  assert.equal(aborted, true);
  assert.match(out, /Researcher — timeout — piece: slow piece/);
  assert.match(out, /Timed out after/);
  assert.equal(h.session.activeCount(), 0);
  const last = h.published[h.published.length - 1];
  assert.equal(last.data.status, 'timeout');
});

test('Abliterated: nothing handed out, nothing accepted, nothing published or run', async () => {
  let ran = 0;
  let published = 0;
  const session = new DelegationSession({
    bots: () => BOTS,
    isIncognito: () => true,
    publish: () => { published++; },
    runPiece: async () => { ran++; return 'should not run'; },
  });
  const out = await session.delegate({ ...ROOT, target: 'Researcher', task: 'nope' });
  assert.match(out, /^Error: delegation is off in Abliterated mode/);
  const joined = await session.join({});
  assert.match(joined, /^Error: delegation is off in Abliterated mode/);
  assert.equal(ran, 0);
  assert.equal(published, 0);
  const store = new M.MemoryFile(tmpDirs().userData);
  const memory = new M.MemoryService(store, { incognito: () => true });
  const runner = new Tools.ToolRunner({ memory, files: new Files.FileStore({ docsDir: tmpDirs().docs, tempDir: tmpDirs().temp }), readers: Readers, delegation: { delegate: async () => { ran++; return 'bad'; }, join: async () => 'bad' } });
  const r = await runner.run({ name: 'delegate_to_bot', args: { bot: 'Researcher', task: 'nope' } });
  assert.equal(r.ok, false);
  assert.match(r.text, /Abliterated/);
  assert.equal(ran, 0);
});

test('ToolRunner routes delegate_to_bot and join_delegations and validates arguments', async () => {
  const dirs = tmpDirs();
  try {
    const store = new M.MemoryFile(dirs.userData);
    const memory = new M.MemoryService(store);
    const calls = [];
    const fakeOps = {
      delegate: async (a) => { calls.push(a); return a.wait ? 'Joined 1 hand-off result:\nok' : `Started hand-off to ${a.target} (piece p1)`; },
      join: async (a) => { calls.push(a); return 'Joined 2 hand-off results:'; },
    };
    const runner = new Tools.ToolRunner({ memory, files: new Files.FileStore({ docsDir: dirs.docs, tempDir: dirs.temp }), readers: Readers, delegation: fakeOps });
    const badBot = await runner.run({ name: 'delegate_to_bot', args: { task: 'x' } });
    assert.equal(badBot.ok, false);
    assert.match(badBot.text, /which bot/);
    const badTask = await runner.run({ name: 'delegate_to_bot', args: { bot: 'Writer' } });
    assert.match(badTask.text, /plain words/);
    const r1 = await runner.run({ name: 'delegate_to_bot', args: { bot: 'Writer', task: 'write it', text: 'context', files: ['a.txt'], wait: false } });
    assert.equal(r1.ok, true);
    assert.match(r1.text, /Started hand-off/);
    assert.deepEqual(calls[0], { target: 'Writer', task: 'write it', text: 'context', files: ['a.txt'], wait: false, parentId: '' });
    const r2 = await runner.run({ name: 'delegate_to_bot', args: { bot: 'Researcher', task: 'single' } });
    assert.equal(r2.ok, true);
    assert.equal(calls[1].wait, true);
    const r3 = await runner.run({ name: 'join_delegations', args: { ids: ['p1', 'p2'], wait_ms: 1200 } });
    assert.equal(r3.ok, true);
    assert.deepEqual(calls[2], { ids: ['p1', 'p2'], waitMs: 1200 });
    assert.ok(Tools.TOOL_NAMES.includes('delegate_to_bot'));
    assert.ok(Tools.TOOL_NAMES.includes('join_delegations'));
  } finally { dirs.cleanup(); }
});

test('store round trip: dlg- record saved in tasks, read back, and skipped by DesktopMirror as user task', async () => {
  const dirs = tmpDirs();
  try {
    const syncDir = path.join(dirs.userData, 'sync');
    const memoryFile = new M.MemoryFile(dirs.userData);
    const state = { inc: false };
    const svc = new SyncService({
      memoryFile,
      syncDir,
      auth: { token: () => '', login: () => '' },
      incognito: () => state.inc,
    });
    const rec = DelegationRules.makeRecord({
      pieceId: 'p-round-1', callerBotId: 1, callerName: 'Rook', targetBotId: 2, targetName: 'Researcher',
      task: 'Read the page', text: 'context', files: ['note.txt'], status: 'done', result: 'The title is Example',
      error: '', depth: 1, parentId: '', lineage: [1, 2], createdAt: 1000, updatedAt: 1050, finishedAt: 1050,
    });
    assert.equal(await svc.upsertDelegation(rec), true);
    const list = svc.delegationRecords();
    assert.equal(list.length, 1);
    assert.equal(list[0].pieceId, 'p-round-1');
    assert.equal(list[0].targetName, 'Researcher');
    assert.equal(list[0].status, 'done');
    assert.equal(list[0].result, 'The title is Example');
    assert.deepEqual(list[0].lineage, [1, 2]);
    const rawTasks = svc.store.read('tasks');
    assert.equal(rawTasks.some((r) => r.id === 'dlg-p-round-1'), true);

    // Mirror skips dlg- on apply and never turns it into a user task.
    const mirror = new Sync.DesktopMirror(memoryFile);
    const ids = new Sync.SyncIds(svc.store.readIds());
    mirror.apply('tasks', rec, ids);
    assert.equal((memoryFile.load().tasks || []).length, 0);

    // Mirror export keeps the reserved dlg- record next to a real user task.
    const db = memoryFile.load();
    db.tasks = [{ id: 1, botId: 1, text: 'User task', status: 'open', done: '', updatedAt: 1200 }];
    memoryFile.save(db);
    mirror.export(svc.store, 'dtest', 2000);
    const exported = svc.store.read('tasks');
    assert.equal(exported.some((r) => r.id === 'dlg-p-round-1'), true);
    assert.equal(exported.some((r) => r.id !== 'dlg-p-round-1' && r.data && r.data.text === 'User task'), true);

    // Abliterated: no read, no write, store hashes unchanged before and after.
    const hashTasks = () => crypto.createHash('sha256').update(fs.readFileSync(path.join(syncDir, 'tasks.json'))).digest('hex');
    state.inc = true;
    const before = hashTasks();
    assert.deepEqual(svc.delegationRecords(), []);
    assert.equal(await svc.upsertDelegation(rec), false);
    const changed = DelegationRules.makeRecord({ ...DelegationRules.parseRecord(rec), pieceId: 'p-abl', status: 'done', result: 'x', createdAt: 3000, updatedAt: 3000 });
    assert.equal(await svc.upsertDelegation(changed), false);
    assert.equal(hashTasks(), before);
  } finally { dirs.cleanup(); }
});

test('prompt: delegation tools are documented in Normal and off in Abliterated; record parser rejects non-dlg', () => {
  const normal = Prompt.normalSystem('');
  assert.match(normal, /delegate_to_bot/);
  assert.match(normal, /join_delegations/);
  assert.match(normal, /at most 3 handed-out pieces/);
  assert.match(Prompt.abliteratedSystem(), /delegation is off/);
  const delegated = Prompt.delegatedSystem({ name: 'Researcher', job: 'Reads pages.' }, 'my facts', 'Rook', 1);
  assert.match(delegated, /You are "Researcher"/);
  assert.match(delegated, /handed this piece by Rook/);
  assert.match(delegated, /depth 1 of 2/);
  assert.equal(DelegationRules.parseRecord({ id: 'task-1', data: { type: 'delegation' } }), null);
  assert.equal(DelegationRules.parseRecord({ id: 'dlg-x', data: { type: 'other' } }), null);
  assert.equal(DelegationRules.parseRecord({ id: 'dlg-x', data: { type: 'delegation', task: 't' } }).pieceId, 'x');
});
