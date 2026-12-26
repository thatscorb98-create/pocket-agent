'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { tmpDirs } = require('./helpers');
const M = require('../src/lib/memory');
const Sync = require('../src/lib/sync');
const Skills = require('../src/lib/skills');
const Agent = require('../src/lib/agent');
const Prompt = require('../src/lib/prompt');

const { SyncRules, SyncJson, SyncCrypto, SyncStore, SyncEngine, DesktopMirror } = Sync;
const KEY = SyncRules.FALLBACK_KEY;

function makeClient(remote, { userData, deviceId, nowStart = 1000 }) {
  const state = { now: nowStart };
  const clock = () => state.now;
  const memoryFile = new M.MemoryFile(userData);
  const memory = new M.MemoryService(memoryFile, { clock });
  const store = new SyncStore(path.join(userData, 'sync'));
  const mirror = new DesktopMirror(memoryFile);
  const engine = new SyncEngine(store, remote, KEY, { deviceId, clock, mirror });
  return { state, memoryFile, memory, store, mirror, engine };
}

class FakeRemote {
  constructor() { this.files = new Map(); }
  async ensureRepo() { return Sync.ok('corbin'); }
  async getFile(relPath) {
    const f = this.files.get(relPath);
    return Sync.ok(f ? { plain: f.plain, sha: f.sha } : null);
  }
  async putFile(relPath, encrypted, sha, message) {
    const old = this.files.get(relPath);
    const n = old ? (Number(String(old.sha).split('-').pop()) || 1) + 1 : 1;
    this.files.set(relPath, { plain: encrypted, sha: sha ? 's' + n : 's1' });
    return Sync.ok(true);
  }
}

function hashFile(file) {
  return crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
}

test('finished Normal reply menu is Save as skill, Copy, Delete; Abliterated and error have no save', () => {
  assert.deepEqual(Skills.actionsFor({ role: 'agent', text: '1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.', isNormal: true }), ['save_skill', 'share', 'copy', 'delete']);
  assert.deepEqual(Skills.actionsFor({ role: 'agent', text: '1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.', isNormal: false }), ['copy', 'delete']);
  assert.deepEqual(Skills.actionsFor({ role: 'agent', text: 'Model call failed', isError: true, isNormal: true }), ['copy', 'delete']);
  assert.deepEqual(Skills.actionsFor({ role: 'agent', text: '   ', isNormal: true }), ['copy', 'delete']);
  assert.equal(Skills.label('save_skill'), 'Save as skill');
  assert.equal(Skills.label('copy'), 'Copy');
  assert.equal(Skills.label('delete'), 'Delete');
});

test('prefilled sheet: name from the job, steps from the turn tool steps or the reply', () => {
  const withSteps = Skills.draftFromTurn({
    job: "Clear Rook's cache",
    steps: ['open_app {"name":"Settings"}', 'tap_text {"text":"Storage"}'],
    reply: 'Cache cleared.',
  });
  assert.equal(withSteps.name, "Clear Rook's cache");
  assert.equal(withSteps.steps, '1. open_app {"name":"Settings"}\n2. tap_text {"text":"Storage"}');

  const reply = '1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.';
  const noSteps = Skills.draftFromTurn({ job: "How do I clear Rook's cache?", steps: [], reply });
  assert.equal(noSteps.name, "How do I clear Rook's cache?");
  assert.equal(noSteps.steps, reply);

  const empty = Skills.draftFromTurn({ job: '', steps: [], reply: 'Done.' });
  assert.equal(empty.name, 'Done.');
  assert.equal(Skills.validate('', '', []), 'A skill needs a name.');
  assert.equal(Skills.validate('A', '', []), 'A skill needs steps.');
  assert.equal(Skills.validate('A', '1. x', [{ id: 1, name: 'a' }]), 'This bot already has a skill named A.');
});

test('offer rule: once on a worked method, never chat/question/failed/Abliterated', () => {
  const method = { isNormal: true, text: '1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.', offerSkill: true, turnSteps: [] };
  assert.equal(Skills.shouldOfferSkill(method), true);
  assert.equal(Skills.shouldOfferSkill({ ...method, alreadyOffered: true }), false);
  assert.equal(Skills.shouldOfferSkill({ ...method, isNormal: false }), false);
  assert.equal(Skills.shouldOfferSkill({ ...method, offerSkill: false }), false);
  assert.equal(Skills.shouldOfferSkill({ ...method, isError: true }), false);
  assert.equal(Skills.shouldOfferSkill({ isNormal: true, text: 'The capital of France is Paris.', offerSkill: true, turnSteps: [] }), false);
  assert.equal(Skills.shouldOfferSkill({ isNormal: true, text: '1. Open example.com', offerSkill: true, turnSteps: [{ label: 'open_url', ok: true }] }), false);
  assert.equal(Skills.shouldOfferSkill({
    isNormal: true, text: '1. Open Settings.\n2. Tap Apps.\n3. Tap Rook.', offerSkill: true,
    turnSteps: [{ label: 'open_app', ok: true }, { label: 'tap_text', ok: false }],
  }), false);
  // Two completed tool steps count as a worked method even if the reply prose is short.
  assert.equal(Skills.shouldOfferSkill({
    isNormal: true, text: 'Cache cleared.', offerSkill: true,
    turnSteps: [{ label: 'open_app', ok: true }, { label: 'tap_text', ok: true }],
  }), true);
  assert.equal(Skills.shouldOfferSkill({ isNormal: false, text: '1. a\n2. b\n3. c', offerSkill: true, turnSteps: [] }), false);
});

test('parser strips OFFER_SKILL and sets offerSkill only when signalled', () => {
  const flagged = Agent.parseReply('1. a\n2. b\n3. c\nOFFER_SKILL: yes');
  assert.deepEqual(flagged, { type: 'final', text: '1. a\n2. b\n3. c', offerSkill: true });
  const plain = Agent.parseReply('Just a chat reply.');
  assert.deepEqual(plain, { type: 'final', text: 'Just a chat reply.' });
  assert.equal(Object.prototype.hasOwnProperty.call(plain, 'offerSkill'), false);
  const flaggedObj = Agent.parseReply('{"final":"1. a\\n2. b\\n3. c","skill":true}');
  assert.equal(flaggedObj.offerSkill, true);
  assert.equal(flaggedObj.text, '1. a\n2. b\n3. c');
});

test('Abliterated blocks saving skills and leaves the store hashes unchanged', () => {
  const t = tmpDirs();
  try {
    const file = new M.MemoryFile(t.userData);
    const normal = new M.MemoryService(file);
    normal.remember('normal fact');
    const dbPath = path.join(t.userData, 'memory.json');
    const before = hashFile(dbPath);
    const rawBefore = JSON.parse(fs.readFileSync(dbPath, 'utf8'));
    const abl = new M.MemoryService(file, { incognito: () => true });
    const r = abl.saveSkill('Clear cache', '1. Open Settings\n2. Tap Apps');
    assert.equal(r.ok, false);
    assert.match(r.message, /Abliterated/);
    assert.deepEqual(abl.listSkills(), []);
    assert.equal(hashFile(dbPath), before);
    const rawAfter = JSON.parse(fs.readFileSync(dbPath, 'utf8'));
    assert.deepEqual(rawAfter.skills, rawBefore.skills);
    assert.deepEqual(rawAfter.skills, []);
    assert.match(Prompt.abliteratedSystem(), /never offer to save a skill and never add an OFFER_SKILL line/);
    assert.match(Prompt.normalSystem(), /OFFER_SKILL: yes/);
  } finally { t.cleanup(); }
});

test('Normal saveSkill stores name and steps with empty whenToUse', () => {
  const t = tmpDirs();
  try {
    const file = new M.MemoryFile(t.userData);
    const memory = new M.MemoryService(file, { clock: () => 1234 });
    const r = memory.saveSkill('Clear cache', '1. Open Settings\n2. Tap Apps');
    assert.equal(r.ok, true, r.message);
    const list = memory.listSkills();
    assert.equal(list.length, 1);
    assert.equal(list[0].name, 'Clear cache');
    assert.equal(list[0].steps, '1. Open Settings\n2. Tap Apps');
    assert.equal(list[0].whenToUse, '');
    const raw = JSON.parse(fs.readFileSync(path.join(t.userData, 'memory.json'), 'utf8'));
    assert.equal(raw.skills.length, 1);
    assert.equal(raw.skills[0].name, 'Clear cache');
  } finally { t.cleanup(); }
});

test('saved skill syncs both ways through the shared skills store', async () => {
  const a = tmpDirs();
  const b = tmpDirs();
  try {
    const remote = new FakeRemote();
    const A = makeClient(remote, { userData: a.userData, deviceId: 'phoneA', nowStart: 1000 });
    const B = makeClient(remote, { userData: b.userData, deviceId: 'laptopB', nowStart: 5000 });

    // A saves a skill; B pulls it.
    A.state.now = 1000;
    assert.equal(A.memory.saveSkill('Clear cache', '1. Open Settings\n2. Tap Apps').ok, true);
    let out = await A.engine.syncOnce();
    assert.equal(out.ok, true, out.error);
    B.state.now = 5000;
    out = await B.engine.syncOnce();
    assert.equal(out.ok, true, out.error);
    const onB = B.memory.listSkills();
    assert.equal(onB.length, 1);
    assert.equal(onB[0].name, 'Clear cache');
    assert.equal(onB[0].steps, '1. Open Settings\n2. Tap Apps');

    // B saves another skill; A pulls it.
    B.state.now = 6000;
    assert.equal(B.memory.saveSkill('Find a docket', '1. Open the docket page\n2. Search by name').ok, true);
    out = await B.engine.syncOnce();
    assert.equal(out.ok, true, out.error);
    A.state.now = 7000;
    out = await A.engine.syncOnce();
    assert.equal(out.ok, true, out.error);
    const onA = A.memory.listSkills().map((s) => s.name).sort();
    assert.deepEqual(onA, ['Clear cache', 'Find a docket']);
    assert.deepEqual(B.memory.listSkills().map((s) => s.name).sort(), ['Clear cache', 'Find a docket']);
  } finally { a.cleanup(); b.cleanup(); }
});
