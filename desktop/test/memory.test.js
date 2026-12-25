'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { tmpDirs } = require('./helpers');
const M = require('../src/lib/memory');

function svc(dir, opts = {}) {
  return new M.MemoryService(new M.MemoryFile(dir), opts);
}

test('store has the phone record shape and survives reload', () => {
  const t = tmpDirs();
  try {
    const m = svc(t.userData, { clock: () => 1000 });
    assert.match(m.remember('Corbin likes tea').message, /^Remembered: Corbin likes tea$/);
    assert.equal(m.remember('corbin likes tea').message, 'Already remembered: corbin likes tea');
    assert.equal(m.remember('   ').ok, false);
    const id = m.startTask('Write the weekly report');
    assert.ok(id > 0);
    m.saveMessage('user', 'hello rook');
    m.saveMessage('assistant', 'hi corbin');
    const raw = JSON.parse(fs.readFileSync(path.join(t.userData, 'memory.json'), 'utf8'));
    assert.equal(raw.schema, 4);
    assert.equal(raw.bots[0].id, 1);
    assert.equal(raw.bots[0].name, 'Rook');
    assert.deepEqual(Object.keys(raw.facts[0]).sort(), ['botId', 'id', 'learnedAt', 'source', 'text']);
    assert.equal(raw.facts[0].botId, 1);
    assert.equal(raw.facts[0].learnedAt, 1000);
    assert.equal(raw.facts[0].source, 'chat');
    assert.deepEqual(Object.keys(raw.tasks[0]).sort(), ['botId', 'done', 'id', 'status', 'text', 'updatedAt']);
    assert.equal(raw.tasks[0].status, 'open');
    assert.deepEqual(Object.keys(raw.messages[0]).sort(), ['botId', 'content', 'createdAt', 'id', 'role']);
    assert.equal(raw.messages[0].role, 'user');

    const again = svc(t.userData);
    assert.deepEqual(again.facts().map((f) => f.text), ['Corbin likes tea']);
    assert.deepEqual(again.recentMessages(10).map((x) => x.role), ['user', 'assistant']);
    assert.equal(again.openTasks()[0].text, 'Write the weekly report');
  } finally { t.cleanup(); }
});

test('recall ranks keyword overlap and skips stop words', () => {
  const t = tmpDirs();
  try {
    let now = 0;
    const m = svc(t.userData, { clock: () => ++now });
    m.remember('Corbin likes tea in the morning');
    m.remember('Corbin works on a Windows laptop');
    m.remember('The cat sleeps on the keyboard');
    assert.deepEqual(m.recall('tea in the morning'), ['Corbin likes tea in the morning']);
    assert.equal(m.recallText('zzzz'), 'No matching facts in memory.');
    assert.match(m.recallText('laptop'), /^- Corbin works on a Windows laptop$/m);
    assert.equal(m.recall('').length, 3);
    assert.ok(m.recall('corbin').length >= 1);
  } finally { t.cleanup(); }
});

test('promptBlock uses the phone format and caps facts and tasks', () => {
  const t = tmpDirs();
  try {
    let now = 0;
    const m = svc(t.userData, { clock: () => ++now });
    for (let i = 1; i <= 30; i++) m.remember(`Fact number ${i} about Corbin and his work`);
    m.startTask('Write the weekly report to a file');
    const block = m.promptBlock('report');
    assert.match(block, /^What you remember about Corbin \(most relevant first\):$/m);
    assert.match(block, /^- Fact number \d+ about Corbin and his work \(learned 1970-01-01, from chat\)$/m);
    assert.match(block, /^Open tasks from earlier \(not finished yet\):$/m);
    assert.match(block, /^- \[open\] Write the weekly report to a file$/m);
    assert.equal(block.split('\n').filter((l) => l.includes('(learned ')).length, 15);
    assert.ok(block.length <= M.MemoryService.MAX_PROMPT_CHARS);
    m.finishTask(m.openTasks()[0].id, 'done', 'Wrote it.');
    assert.equal(m.openTasks().length, 0);
  } finally { t.cleanup(); }
});

test('logSession writes a short note and deleteFact removes a fact', () => {
  const t = tmpDirs();
  try {
    const m = svc(t.userData);
    const r = m.remember('A durable fact');
    m.saveMessage('user', 'please write the report');
    m.logSession();
    const raw = JSON.parse(fs.readFileSync(path.join(t.userData, 'memory.json'), 'utf8'));
    assert.match(raw.notes[0].text, /^Session: 1 messages, 0 open task\(s\), last ask: please write the report$/);
    m.deleteFact(m.facts()[0].id);
    assert.equal(m.facts().length, 0);
    assert.ok(r.ok);
  } finally { t.cleanup(); }
});
