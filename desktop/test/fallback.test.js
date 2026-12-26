'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const Fallback = require('../src/lib/fallback');
const Agent = require('../src/lib/agent');
const Models = require('../src/lib/models');
const Keys = require('../src/lib/keys');
const Endpoints = require('../src/lib/endpoints');
const Prompt = require('../src/lib/prompt');

function eps() {
  return [
    Endpoints.kitani('k'),
    Endpoints.nvidia('n'),
    Endpoints.gemini('g'),
  ];
}

test('fallback order: chosen first, then Gemini, then NVIDIA, then Kitani', () => {
  const all = eps();
  const ordered = Fallback.fallbackOrder(all, 'nvidia');
  assert.deepEqual(ordered.map((e) => e.provider), ['nvidia', 'gemini', 'kitani']);
  const plain = Fallback.fallbackOrder(all, null);
  assert.deepEqual(plain.map((e) => e.provider), ['gemini', 'nvidia', 'kitani']);
  // Normal mode includes Kitani last; Abliterated stays on its own single endpoint.
  const keys = { gemini: 'g', nvidia: 'n', kitani: 'k' };
  assert.deepEqual(Keys.normalEndpoints(keys).map((e) => e.provider), ['gemini', 'nvidia', 'kitani']);
  assert.deepEqual(Keys.endpointsForMode('ABLITERATED', keys).map((e) => e.provider), ['kitani']);
});

test('classify: 503, 429, timeout, empty reply and connection errors are retryable; bad keys are not', () => {
  for (const msg of ['Gemini error 503: busy', 'NVIDIA error 429: rate limit', 'Gemini gave an empty answer.', 'Network error talking to Gemini: timeout', 'Network error talking to NVIDIA: fetch failed']) {
    assert.equal(Fallback.shouldRetrySame(new Models.ModelException(msg)), true, msg);
  }
  assert.equal(Fallback.shouldRetrySame(new Models.ModelException('Gemini error 401: bad key')), false);
  assert.equal(Fallback.shouldRetrySame(new Models.ModelException('Gemini API key is empty.')), false);
  const abort = new Error('aborted'); abort.name = 'AbortError';
  assert.equal(Fallback.shouldRetrySame(abort), false);
});

test('switch line and final line are one plain line with the real reason', () => {
  const line = Fallback.switchLine(Endpoints.gemini('g'), Endpoints.nvidia('n'), new Models.ModelException('Gemini error 503: <html>raw</html>'));
  assert.equal(line, 'Gemini did not answer (busy right now). Switching to NVIDIA and trying again.');
  assert.equal(line.includes('503'), false);
  const final = Fallback.finalLine(new Models.ModelException('Kitani error 429: quota'), [Endpoints.gemini('g'), Endpoints.kitani('k')]);
  assert.equal(final, 'I could not get an answer from any model. Last reason: Kitani gave busy or rate limited.');
  const err = Fallback.finalError(new Models.ModelException('NVIDIA error 503: x'), [Endpoints.nvidia('n')]);
  assert.equal(err.plain, true);
  assert.equal(err.message, 'I could not get an answer from any model. Last reason: NVIDIA gave busy right now.');
});

test('agent retries the same model once, emits one switch line, then the second model answers and the task finishes', async () => {
  const calls = [];
  const switches = [];
  const steps = [];
  const replies = {
    nvidia: ['{"tool":"remember","args":{"text":"Corbin likes tea"},"thinking":"I should keep this fact"}', 'All done: Corbin likes tea.'],
  };
  const chatImpl = async (ep) => {
    calls.push(ep.provider);
    if (ep.provider === 'gemini') throw new Models.ModelException('Gemini error 503: busy');
    return replies[ep.provider].shift();
  };
  let ran = 0;
  const out = await Agent.run({
    endpoints: [Endpoints.gemini('g'), Endpoints.nvidia('n')],
    system: 's',
    history: [{ role: 'user', content: 'Remember I like tea' }],
    tools: { run: async () => { ran++; return { ok: true, text: 'Remembered: Corbin likes tea' }; } },
    chatImpl,
    retryDelayMs: 0,
    onModelSwitch: (line) => switches.push(line),
    onStepStart: (label, info) => steps.push({ kind: 'start', label, thinking: info && info.thinking }),
    onStepEnd: (label, ok, text, file, info) => steps.push({ kind: 'end', label, ok, resultLine: info && info.resultLine }),
  });
  assert.equal(out, 'All done: Corbin likes tea.');
  assert.deepEqual(calls, ['gemini', 'gemini', 'nvidia', 'nvidia']);
  assert.deepEqual(switches, ['Gemini did not answer (busy right now). Switching to NVIDIA and trying again.']);
  assert.equal(ran, 1);
  assert.equal(steps[0].label, 'Saving a note');
  assert.equal(steps[0].thinking, 'I should keep this fact');
  assert.equal(steps[1].resultLine, 'Saved');
});

test('skip already failed and no loop: a failed provider is never called again in the same turn', async () => {
  const calls = [];
  let n = 0;
  const chatImpl = async (ep) => {
    calls.push(ep.provider);
    if (ep.provider === 'gemini') throw new Models.ModelException('Gemini error 503: busy');
    if (ep.provider === 'nvidia') throw new Models.ModelException('NVIDIA error 429: slow down');
    n++;
    if (n === 1) return '{"tool":"recall","args":{"query":"tea"}}';
    if (n === 2) return '{"tool":"remember","args":{"text":"two"}}';
    return 'Final answer.';
  };
  const out = await Agent.run({
    endpoints: [Endpoints.gemini('g'), Endpoints.nvidia('n'), Endpoints.kitani('k')],
    system: 's',
    history: [{ role: 'user', content: 'do two things' }],
    tools: { run: async () => ({ ok: true, text: 'Done' }) },
    chatImpl,
    retryDelayMs: 0,
  });
  assert.equal(out, 'Final answer.');
  // Gemini and NVIDIA each tried twice (once + one retry), then Kitani handled every later step.
  assert.deepEqual(calls, ['gemini', 'gemini', 'nvidia', 'nvidia', 'kitani', 'kitani', 'kitani']);
  assert.equal(calls.filter((c) => c === 'gemini').length, 2);
  assert.equal(calls.filter((c) => c === 'nvidia').length, 2);
});

test('when all models fail the agent ends with one plain line, never a raw error dump', async () => {
  const calls = [];
  const chatImpl = async (ep) => {
    calls.push(ep.provider);
    if (ep.provider === 'gemini') throw new Models.ModelException('Gemini error 503: {"error":{"message":"overloaded"}}');
    throw new Models.ModelException(`${ep.displayName} error 429: slow down`);
  };
  await assert.rejects(async () => Agent.run({
    endpoints: [Endpoints.gemini('g'), Endpoints.nvidia('n'), Endpoints.kitani('k')],
    system: 's', history: [{ role: 'user', content: 'hi' }],
    tools: { run: async () => ({ ok: true, text: 'x' }) },
    chatImpl, retryDelayMs: 0,
  }), (e) => {
    assert.equal(e.plain, true);
    assert.equal(e.message, 'I could not get an answer from any model. Last reason: Kitani gave busy or rate limited.');
    assert.equal(/error 503|error 429|\{/.test(e.message), false);
    return true;
  });
  assert.deepEqual(calls, ['gemini', 'gemini', 'nvidia', 'nvidia', 'kitani', 'kitani']);
});

test('Abliterated stays on its own endpoint and never falls back to Normal providers', async () => {
  const keys = { gemini: 'g', nvidia: 'n', kitani: 'k' };
  const ablEndpoints = Keys.endpointsForMode('ABLITERATED', keys);
  assert.deepEqual(ablEndpoints.map((e) => e.provider), ['kitani']);
  const calls = [];
  await assert.rejects(() => Agent.run({
    endpoints: ablEndpoints,
    system: Prompt.abliteratedSystem(),
    history: [{ role: 'user', content: 'hi' }],
    tools: { run: async () => ({ ok: true, text: 'x' }) },
    chatImpl: async (ep) => { calls.push(ep.provider); throw new Models.ModelException('Kitani error 503: busy'); },
    retryDelayMs: 0,
  }), (e) => e.plain === true && /Kitani gave busy right now/.test(e.message));
  assert.deepEqual(calls, ['kitani', 'kitani']);
  assert.equal(calls.includes('gemini'), false);
  assert.equal(calls.includes('nvidia'), false);
});
