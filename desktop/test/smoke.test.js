'use strict';
// Smoke test: one real model reply through the same code path the app uses
// (keys -> endpoints -> agent loop -> Models.chat -> real Gemini/Kitani HTTP).
// Runs in CI where the repo secrets are set. Locally it skips when keys are missing.

const test = require('node:test');
const assert = require('node:assert/strict');
const Keys = require('../src/lib/keys');
const Models = require('../src/lib/models');
const Agent = require('../src/lib/agent');
const Prompt = require('../src/lib/prompt');
const { tmpDirs } = require('./helpers');
const M = require('../src/lib/memory');
const Files = require('../src/lib/files');
const Tools = require('../src/lib/tools');
const Readers = require('../src/lib/readers');

const keys = Keys.loadKeys();

async function realReply(mode) {
  const eps = Keys.endpointsForMode(mode, keys);
  if (eps.length === 0) return null;
  const t = tmpDirs();
  try {
    const incognito = mode === 'ABLITERATED';
    const memory = new M.MemoryService(new M.MemoryFile(t.userData), { incognito: () => incognito });
    const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp, incognito: () => incognito });
    const runner = new Tools.ToolRunner({ memory, files, readers: Readers });
    const system = incognito ? Prompt.abliteratedSystem() : Prompt.normalSystem(memory.promptBlock('reply with the single word ROOK'));
    let streamed = '';
    const text = await Agent.run({
      endpoints: eps,
      system,
      history: [{ role: 'user', content: 'Reply with the single word ROOK and nothing else.' }],
      tools: runner,
      maxSteps: 2,
      chatImpl: Models.chat,
      onDelta: (d) => { streamed += d; },
    });
    return { text, streamed, provider: eps[0].provider, model: eps[0].model };
  } finally { t.cleanup(); }
}

test('smoke: real Normal model reply through the app code path', async (ctx) => {
  if (!keys.gemini && !keys.nvidia) { ctx.skip('No Normal keys set (GOOGLE_GEMINI_API_KEY / NVIDIA_API_KEY).'); return; }
  const r = await realReply('NORMAL');
  assert.ok(r, 'Normal endpoints exist');
  assert.ok(r.text.length > 0, 'reply is not empty');
  assert.match(r.text.toUpperCase(), /ROOK/, 'reply mentions ROOK: ' + r.text);
  assert.ok(r.streamed.length > 0, 'streaming produced text');
  console.log('NORMAL smoke reply from', r.provider, r.model, ':', JSON.stringify(r.text));
});

test('smoke: real Abliterated model reply through the app code path', async (ctx) => {
  if (!keys.kitani) { ctx.skip('No KITANI_API_KEY set.'); return; }
  const r = await realReply('ABLITERATED');
  assert.ok(r, 'Abliterated endpoint exists');
  assert.equal(r.provider, 'kitani');
  assert.ok(r.text.length > 0, 'reply is not empty');
  console.log('ABLITERATED smoke reply from', r.provider, r.model, ':', JSON.stringify(r.text));
});
