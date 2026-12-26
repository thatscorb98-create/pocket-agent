'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const Keys = require('../src/lib/keys');
const Endpoints = require('../src/lib/endpoints');

test('keys come from environment variables and are trimmed', () => {
  const k = Keys.loadKeys({ GOOGLE_GEMINI_API_KEY: '  g-key ', NVIDIA_API_KEY: 'n-key', KITANI_API_KEY: 'k-key' }, {});
  assert.deepEqual(k, { gemini: 'g-key', nvidia: 'n-key', kitani: 'k-key', stripeRestricted: '', stripeWebhook: '', agentmail: '', tavily: '' });
});

test('env keys win over build-time generated keys, generated keys fill the gaps', () => {
  const gen = { GOOGLE_GEMINI_API_KEY: 'gen-g', KRITANI: 'x', NVIDIA_API_KEY: 'gen-n', KITANI_API_KEY: 'gen-k' };
  const k = Keys.loadKeys({ GOOGLE_GEMINI_API_KEY: 'env-g' }, gen);
  assert.equal(k.gemini, 'env-g');
  assert.equal(k.nvidia, 'gen-n');
  assert.equal(k.kitani, 'gen-k');
});

test('missing keys are empty strings, never throw', () => {
  const k = Keys.loadKeys({}, {});
  assert.deepEqual(k, { gemini: '', nvidia: '', kitani: '', stripeRestricted: '', stripeWebhook: '', agentmail: '', tavily: '' });
  assert.deepEqual(Keys.normalEndpoints(k), []);
  assert.equal(Keys.abliteratedEndpoint(k), null);
});

test('readGenerated reads keys.generated.js from a folder and returns {} when missing', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-keys-'));
  fs.writeFileSync(path.join(dir, Keys.GENERATED_FILE), 'module.exports = { GOOGLE_GEMINI_API_KEY: "baked", NVIDIA_API_KEY: "", KITANI_API_KEY: "k" };\n');
  const g = Keys.readGenerated(dir);
  assert.equal(g.GOOGLE_GEMINI_API_KEY, 'baked');
  assert.equal(Keys.readGenerated(path.join(dir, 'nope')).GOOGLE_GEMINI_API_KEY, undefined);
  fs.rmSync(dir, { recursive: true, force: true });
});

test('normal routing is Gemini, then NVIDIA, then Kitani as fallback; Abliterated is Kitani only', () => {
  const k = { gemini: 'g', nvidia: 'n', kitani: 'k' };
  const normal = Keys.normalEndpoints(k);
  assert.deepEqual(normal.map((e) => e.provider), ['gemini', 'nvidia', 'kitani']);
  assert.equal(normal[0].model, 'gemini-3.5-flash-lite');
  assert.equal(normal[0].baseUrl, 'https://generativelanguage.googleapis.com/v1beta');
  assert.equal(normal[1].model, 'qwen/qwen4-35b-a3b');
  assert.equal(normal[1].baseUrl, 'https://integrate.api.nvidia.com/v1');
  const abl = Keys.abliteratedEndpoint(k);
  assert.equal(abl.provider, 'kitani');
  assert.equal(abl.model, 'qwen/qwen4-35b-a3b-abliterated');
  assert.equal(abl.baseUrl, 'https://api.kitani.ai/v1');
  assert.equal(abl.supportsImages, false);
  assert.deepEqual(Keys.endpointsForMode('NORMAL', k).map((e) => e.provider), ['gemini', 'nvidia', 'kitani']);
  assert.deepEqual(Keys.endpointsForMode('ABLITERATED', k).map((e) => e.provider), ['kitani']);
  assert.deepEqual(Keys.endpointsForMode('ABLITERATED', { kitani: '' }), []);
});

test('status lines never contain a key', () => {
  const s = Keys.statusLines({ gemini: 'SECRET-G', nvidia: '', kitani: 'SECRET-K' });
  assert.match(s.normal, /Gemini \(gemini-3\.5-flash-lite\)/);
  assert.match(s.abliterated, /Kitani/);
  assert.equal(JSON.stringify(s).includes('SECRET'), false);
  assert.deepEqual(s.present, { gemini: true, nvidia: false, kitani: true, stripeRestricted: false, stripeWebhook: false, agentmail: false, tavily: false });
});

test('endpoint helpers match the phone app', () => {
  assert.equal(Endpoints.chatCompletionsUrl('https://api.kitani.ai/v1/'), 'https://api.kitani.ai/v1/chat/completions');
  assert.equal(Endpoints.geminiUrl('https://generativelanguage.googleapis.com/v1beta', 'gemini-3.5-flash-lite'), 'https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent');
  assert.equal(Endpoints.geminiStreamUrl('https://x/v1beta', 'm'), 'https://x/v1beta/models/m:streamGenerateContent?alt=sse');
  assert.equal(Endpoints.pollinationsImageUrl('a rook', 7), 'https://image.pollinations.ai/prompt/a%20rook?width=768&height=768&seed=7&nologo=true');
  const eps = [Endpoints.gemini('k'), Endpoints.nvidia('k')];
  assert.deepEqual(Endpoints.forAttachments(eps, true).map((e) => e.provider), ['gemini']);
  assert.deepEqual(Endpoints.forAttachments(eps, false).map((e) => e.provider), ['gemini', 'nvidia']);
  assert.equal(Endpoints.modelLooksVision('meta/llava-v1'), true);
  assert.equal(Endpoints.modelLooksVision('qwen/qwen4-35b-a3b'), false);
});
