'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const WhatsNew = require('../src/lib/whats-new');

test('What\'s new shows once for a new version, only in Normal mode, with offline notes', () => {
  const c = WhatsNew.card('0.10.0', '0.10.1', 'NORMAL');
  assert.equal(c.show, true);
  assert.equal(c.title, "What's new in Rook 0.10.1");
  assert.ok(Array.isArray(c.notes) && c.notes.length >= 4);
  assert.equal(c.notes.join(' ').includes('Gemini'), true);
  assert.equal(WhatsNew.shouldShow('0.10.1', '0.10.1', 'NORMAL'), false);
  assert.equal(WhatsNew.shouldShow('0.10.0', '0.10.1', 'ABLITERATED'), false);
  // Fresh install or upgrade from a build that saved no seen version: show once, then not again.
  assert.equal(WhatsNew.shouldShow('', '0.10.1', 'NORMAL'), true);
  assert.equal(WhatsNew.shouldShow('', '0.10.1', 'ABLITERATED'), false);
  assert.deepEqual(WhatsNew.card('0.10.1', '0.10.1', 'NORMAL'), { show: false, version: '0.10.1', title: "What's new in Rook 0.10.1", notes: [] });
  // Even an unknown version gets a sensible offline card.
  assert.deepEqual(WhatsNew.notesFor('9.9.9'), ['Small fixes and improvements.']);
});

test('seen version is saved so the card does not show again for the same version', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-whatsnew-'));
  try {
    const file = path.join(dir, 'whats-new.json');
    assert.equal(WhatsNew.readSeen(file), '');
    WhatsNew.writeSeen(file, '0.10.1');
    assert.equal(WhatsNew.readSeen(file), '0.10.1');
    assert.equal(WhatsNew.card(WhatsNew.readSeen(file), '0.10.1', 'NORMAL').show, false);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
