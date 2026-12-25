'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { LocalModelStore, DEFAULT_BASE_URL, OFF_LINE } = require('../src/lib/local-model');
const Keys = require('../src/lib/keys');
const Endpoints = require('../src/lib/endpoints');
const Models = require('../src/lib/models');

test('local model starts off with the default URL and stays on Kitani when empty', () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-local-'));
  try {
    const store = new LocalModelStore(path.join(root, 'local-model.json'));
    const info = store.info();
    assert.equal(info.baseUrl, DEFAULT_BASE_URL);
    assert.equal(info.model, '');
    assert.equal(info.active, false);
    assert.equal(info.line, OFF_LINE);
    assert.equal(store.endpoint(), null);
    const keys = { gemini: '', nvidia: '', kitani: 'k' };
    assert.deepEqual(Keys.endpointsForMode('ABLITERATED', keys, store.endpoint()).map((e) => e.provider), ['kitani']);
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('a failed Test leaves Abliterated on Kitani; a passed Test switches to the local model', () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-local-'));
  try {
    const file = path.join(root, 'local-model.json');
    const store = new LocalModelStore(file);
    store.setResult({ baseUrl: DEFAULT_BASE_URL, model: 'huihui_ai/qwen3-abliterated:8b', ok: false, error: 'Local model error 404: model not found' });
    assert.equal(store.info().active, false);
    assert.match(store.info().line, /stays on Kitani/);
    assert.equal(store.endpoint(), null);
    assert.match(store.info().lastTest.error, /model not found/);

    store.setResult({ baseUrl: DEFAULT_BASE_URL, model: 'huihui_ai/qwen3-abliterated:8b', ok: true, reply: 'OK' });
    const info = store.info();
    assert.equal(info.active, true);
    assert.match(info.line, /uses huihui_ai\/qwen3-abliterated:8b instead of Kitani/);
    assert.equal(info.lastTest.reply, 'OK');
    const ep = store.endpoint();
    assert.equal(ep.provider, 'local');
    assert.equal(ep.displayName, 'Local model');
    assert.equal(ep.baseUrl, 'http://127.0.0.1:11434/v1');
    assert.equal(ep.key, 'local');

    const keys = { gemini: '', nvidia: '', kitani: 'k' };
    assert.deepEqual(Keys.endpointsForMode('ABLITERATED', keys, ep).map((e) => e.provider), ['local']);
    assert.match(Keys.statusLines(keys, ep).abliterated, /Local model \(huihui_ai\/qwen3-abliterated:8b\)/);
    assert.equal(JSON.stringify(Keys.statusLines(keys, ep)).includes('k'), true);

    // Reloading keeps the passed local model.
    const again = new LocalModelStore(file);
    assert.equal(again.info().active, true);
    assert.equal(again.endpoint().provider, 'local');
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('local endpoint rejects empty or non-http fields', () => {
  assert.equal(Endpoints.local('', 'm'), null);
  assert.equal(Endpoints.local('http://127.0.0.1:11434/v1', ''), null);
  assert.equal(Endpoints.local('ftp://127.0.0.1/v1', 'm'), null);
  assert.equal(Endpoints.local('http://127.0.0.1:11434/v1/', 'm').baseUrl, 'http://127.0.0.1:11434/v1');
});

test('local model errors include the reason text', async () => {
  const ep = Endpoints.local('http://127.0.0.1:1/v1', 'm');
  await assert.rejects(
    () => Models.chat(ep, 'sys', [{ role: 'user', content: 'hi' }], { nonStream: true }),
    (e) => /Local model/.test(e.message) && /(ECONNREFUSED|fetch failed)/.test(e.message)
  );
});
