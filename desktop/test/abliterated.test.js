'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { tmpDirs, tinyPng } = require('./helpers');
const M = require('../src/lib/memory');
const Files = require('../src/lib/files');
const Tools = require('../src/lib/tools');
const Readers = require('../src/lib/readers');
const Prompt = require('../src/lib/prompt');

test('Abliterated memory service reads and writes nothing', () => {
  const t = tmpDirs();
  try {
    const store = new M.MemoryFile(t.userData);
    const normal = new M.MemoryService(store);
    normal.remember('normal fact');
    normal.saveMessage('user', 'normal chat');
    normal.startTask('normal task');
    const abl = new M.MemoryService(store, { incognito: () => true });
    assert.equal(abl.remember('secret fact').message, 'Not saved: incognito mode writes nothing to memory.');
    assert.equal(abl.remember('secret fact').ok, false);
    assert.deepEqual(abl.facts(), []);
    assert.deepEqual(abl.recall('normal'), []);
    assert.equal(abl.recallText('normal'), 'Memory is off in incognito mode. Nothing is read or written.');
    assert.equal(abl.startTask('secret task'), null);
    assert.equal(abl.saveMessage('user', 'secret chat'), null);
    assert.deepEqual(abl.recentMessages(), []);
    assert.equal(abl.promptBlock('normal'), '');
    abl.addNote('secret note');
    const raw = JSON.parse(fs.readFileSync(path.join(t.userData, 'memory.json'), 'utf8'));
    // Only the earlier Normal writes are on disk.
    assert.deepEqual(raw.facts.map((f) => f.text), ['normal fact']);
    assert.deepEqual(raw.messages.map((m) => m.content), ['normal chat']);
    assert.deepEqual(raw.tasks.map((x) => x.text), ['normal task']);
    assert.equal(raw.notes.length, 0);
  } finally { t.cleanup(); }
});

test('Abliterated tools write files only to the temp folder and never to memory', async () => {
  const t = tmpDirs();
  try {
    const store = new M.MemoryFile(t.userData);
    const memory = new M.MemoryService(store, { incognito: () => true });
    const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp, incognito: () => true });
    const runner = new Tools.ToolRunner({ memory, files, readers: Readers, imageBytes: async () => tinyPng() });

    const rem = await runner.run({ name: 'remember', args: { text: 'secret' } });
    assert.equal(rem.ok, false);
    assert.match(rem.text, /Not saved/);

    const w = await runner.run({ name: 'write_file', args: { name: 'secret.txt', text: 'private' } });
    assert.equal(w.ok, true);
    assert.equal(w.file, path.join(t.temp, 'secret.txt'));
    assert.equal(fs.existsSync(path.join(t.docs, 'secret.txt')), false);

    const img = await runner.run({ name: 'make_image', args: { prompt: 'x', name: 'pic' } });
    assert.equal(img.ok, true);
    assert.ok(img.file.startsWith(t.temp + path.sep));
    assert.equal(fs.existsSync(path.join(t.userData, 'memory.json')), false);

    // Leaving Abliterated mode wipes the temp folder.
    assert.equal(files.hasTempFiles(), true);
    files.wipeTemp();
    assert.equal(fs.existsSync(t.temp), false);
    assert.equal(files.hasTempFiles(), false);
    assert.equal(fs.existsSync(path.join(t.docs, 'secret.txt')), false);
  } finally { t.cleanup(); }
});

test('Abliterated system prompt keeps the phone rules and has no memory block', () => {
  const s = Prompt.abliteratedSystem();
  assert.match(s, /^Abliterated mode rules \(these come first\):/);
  assert.match(s, /Nothing is saved to memory: never call remember/);
  assert.match(s, /Files you make are temporary and are deleted/);
  assert.match(s, /You are Rook, Corbin's personal agent/);
  assert.match(s, /Desktop rules \(Rook for Windows, these come first\)/);
  const n = Prompt.normalSystem('What you remember about Corbin:\n- fact');
  assert.ok(n.includes('What you remember about Corbin:\n- fact'));
  assert.ok(!n.startsWith('Abliterated mode rules'));
  assert.ok(n.startsWith("You are Rook, Corbin's personal agent"));
});
