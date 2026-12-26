'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const Agent = require('../src/lib/agent');
const Models = require('../src/lib/models');
const Prompt = require('../src/lib/prompt');
const Endpoints = require('../src/lib/endpoints');
const { tmpDirs } = require('./helpers');
const M = require('../src/lib/memory');
const Files = require('../src/lib/files');
const Tools = require('../src/lib/tools');
const Readers = require('../src/lib/readers');

test('parseReply handles plain text, JSON tool calls, final objects and fenced JSON', () => {
  assert.deepEqual(Agent.parseReply('Hello there'), { type: 'final', text: 'Hello there' });
  assert.deepEqual(Agent.parseReply('{"tool":"open_url","args":{"url":"https://example.com"}}'), { type: 'tool', call: { name: 'open_url', args: { url: 'https://example.com' } } });
  // Flat form: args left on the same object.
  const flat = Agent.parseReply('{"tool":"make_image","prompt":"a rook"}');
  assert.equal(flat.type, 'tool');
  assert.equal(flat.call.name, 'make_image');
  assert.equal(flat.call.args.prompt, 'a rook');
  assert.deepEqual(Agent.parseReply('```json\n{"final":"Done now."}\n```'), { type: 'final', text: 'Done now.' });
  // JSON wrapped in a sentence still parses as a tool call.
  const wrapped = Agent.parseReply('Sure. {"tool":"recall","args":{"query":"tea"}} hope that helps');
  assert.equal(wrapped.type, 'tool');
  assert.equal(wrapped.call.name, 'recall');
  // Braces inside strings do not break the matcher.
  const s = Agent.parseReply('{"tool":"write_file","args":{"name":"a.txt","text":"hello } world"}}');
  assert.equal(s.call.args.text, 'hello } world');
});

test('the agent loop streams, runs a tool and feeds the result back', async () => {
  const t = tmpDirs();
  try {
    const memory = new M.MemoryService(new M.MemoryFile(t.userData));
    const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp });
    const runner = new Tools.ToolRunner({ memory, files, readers: Readers, imageBytes: async () => Buffer.from('x') });
    const replies = ['{"tool":"remember","args":{"text":"Corbin uses Windows 11"}}', 'Done. I remembered that.'];
    const seen = [];
    const deltas = [];
    const steps = [];
    const chatImpl = async (ep, system, messages, opts) => {
      seen.push({ ep: ep.provider, count: messages.length, system });
      const text = replies.shift();
      opts.onDelta(text);
      return text;
    };
    const ep = Endpoints.gemini('k');
    const out = await Agent.run({
      endpoints: [ep], system: Prompt.normalSystem(''), history: [{ role: 'user', content: 'Remember I use Windows 11' }],
      tools: runner, chatImpl, onDelta: (d) => deltas.push(d),
      onStepStart: (l) => steps.push(['start', l]),
      onStepEnd: (l, ok, snip) => steps.push(['end', l, ok, snip]),
    });
    assert.equal(out, 'Done. I remembered that.');
    assert.equal(seen.length, 2);
    assert.equal(seen[1].count, 3); // user, assistant tool JSON, TOOL RESULT user message
    assert.match(seen[0].system, /Desktop rules \(Rook for Windows/);
    assert.equal(deltas.length, 2);
    assert.equal(steps[0][0], 'start');
    assert.equal(steps[0][1], 'Saving a note');
    assert.equal(steps[1][2], true);
    assert.match(steps[1][3], /^Remembered: Corbin uses Windows 11$/);
    assert.equal(memory.facts()[0].text, 'Corbin uses Windows 11');

    // The tool result message uses the same wording as the phone app.
    let secondMessages = null;
    const capture = async (ep, system, messages) => { secondMessages = messages; return 'ok'; };
    await Agent.run({ endpoints: [ep], system: 's', history: [{ role: 'user', content: 'x' }], tools: runner, chatImpl: async (e, s, m, o) => { if (m.length === 1) return '{"tool":"recall","args":{"query":"Windows"}}'; return capture(e, s, m); }, maxSteps: 3 });
    assert.match(secondMessages[2].content, /^TOOL RESULT \(recall \{"query":"Windows"\}\):\n- Corbin uses Windows 11\n\nIf the task is done, reply with your plain-text final answer/);
  } finally { t.cleanup(); }
});

test('the agent loop tries the fallback endpoint and caps steps', async () => {
  const calls = [];
  let stepCount = 0;
  const chatImpl = async (ep) => {
    calls.push(ep.provider);
    if (ep.provider === 'gemini') throw new Models.ModelException('Gemini error 503: busy');
    return 'Fallback answer.';
  };
  const out = await Agent.run({
    endpoints: [Endpoints.gemini('k'), Endpoints.nvidia('k')], system: 's', history: [{ role: 'user', content: 'hi' }],
    tools: { run: async () => ({ text: 'x', ok: true }) }, chatImpl, retryDelayMs: 0,
  });
  assert.equal(out, 'Fallback answer.');
  // One retry on Gemini, then NVIDIA answers (piece 26 fallback).
  assert.deepEqual(calls, ['gemini', 'gemini', 'nvidia']);

  const cap = await Agent.run({
    endpoints: [Endpoints.gemini('k')], system: 's', history: [{ role: 'user', content: 'loop' }],
    tools: { run: async () => { stepCount++; return { text: 'again', ok: true }; } },
    chatImpl: async () => '{"tool":"recall","args":{}}', maxSteps: 12,
  });
  assert.equal(stepCount, 12);
  assert.match(cap, /^I stopped after 12 steps so I would not run forever\. Last step: Searching saved notes$/);
});
