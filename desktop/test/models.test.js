'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const Models = require('../src/lib/models');
const Endpoints = require('../src/lib/endpoints');
const Agent = require('../src/lib/agent');

function startServer(handler) {
  return new Promise((resolve) => {
    const server = http.createServer((req, res) => {
      let body = '';
      req.on('data', (c) => { body += c; });
      req.on('end', () => handler(req, res, body));
    });
    server.listen(0, '127.0.0.1', () => resolve({ server, url: `http://127.0.0.1:${server.address().port}` }));
  });
}

test('Gemini streaming request matches ModelClient.kt and streams SSE text', async () => {
  let seen = null;
  const { server, url } = await startServer((req, res, body) => {
    seen = { path: req.url, method: req.method, headers: req.headers, body: JSON.parse(body) };
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write('data: {"candidates":[{"content":{"parts":[{"text":"Hel"}]}}]}\n\n');
    res.write('data: {"candidates":[{"content":{"parts":[{"text":"lo"}]},"finishReason":"STOP"}]}\n\n');
    res.end();
  });
  try {
    const ep = { provider: 'gemini', displayName: 'Gemini', baseUrl: url + '/v1beta', key: 'g-secret', model: 'gemini-3.5-flash-lite', supportsImages: true };
    const deltas = [];
    const out = await Models.chat(ep, 'SYS', [{ role: 'user', content: 'Hi' }], { onDelta: (d) => deltas.push(d) });
    assert.equal(out, 'Hello');
    assert.deepEqual(deltas, ['Hel', 'lo']);
    assert.equal(seen.method, 'POST');
    assert.equal(seen.path, '/v1beta/models/gemini-3.5-flash-lite:streamGenerateContent?alt=sse');
    assert.equal(seen.headers['x-goog-api-key'], 'g-secret');
    assert.equal(seen.body.system_instruction.parts[0].text, 'SYS');
    assert.equal(seen.body.contents[0].role, 'user');
    assert.deepEqual(seen.body.generationConfig, { temperature: 0.4, maxOutputTokens: 1500 });
  } finally { server.close(); }
});

test('Gemini inline images and text attachments are sent as parts', async () => {
  let seen = null;
  const { server, url } = await startServer((req, res, body) => { seen = JSON.parse(body); res.writeHead(200, { 'Content-Type': 'text/plain' }); res.end(JSON.stringify({ candidates: [{ content: { parts: [{ text: 'A rook.' }] } }] })); });
  try {
    const ep = { provider: 'gemini', displayName: 'Gemini', baseUrl: url, key: 'k', model: 'm', supportsImages: true };
    const out = await Models.chat(ep, 'S', [{ role: 'user', content: 'What is this?', attachments: [{ name: 'p.png', mime: 'image/png', base64: 'AAAA' }, { name: 'n.txt', mime: 'text/plain', text: 'note' }] }]);
    assert.equal(out, 'A rook.');
    const parts = seen.contents[0].parts;
    assert.deepEqual(parts[0], { text: 'What is this?' });
    assert.deepEqual(parts[1], { inline_data: { mime_type: 'image/png', data: 'AAAA' } });
    assert.deepEqual(parts[2], { text: '[Attached file n.txt]\nnote' });
  } finally { server.close(); }
});

test('OpenAI-compatible streaming request matches ModelClient.kt (Kitani/NVIDIA)', async () => {
  let seen = null;
  const { server, url } = await startServer((req, res, body) => {
    seen = { path: req.url, headers: req.headers, body: JSON.parse(body) };
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write('data: {"choices":[{"delta":{"content":"Hi "}}]}\n\n');
    res.write('data: {"choices":[{"delta":{"content":"there"}}]}\n\n');
    res.write('data: [DONE]\n\n');
    res.end();
  });
  try {
    const ep = { provider: 'kitani', displayName: 'Kitani', baseUrl: url + '/v1', key: 'k-secret', model: 'qwen/qwen4-35b-a3b-abliterated', supportsImages: false };
    const out = await Models.chat(ep, 'SYS', [{ role: 'user', content: 'Hi' }, { role: 'assistant', content: 'Hello' }, { role: 'user', content: 'Again' }]);
    assert.equal(out, 'Hi there');
    assert.equal(seen.path, '/v1/chat/completions');
    assert.equal(seen.headers.authorization, 'Bearer k-secret');
    assert.equal(seen.body.model, 'qwen/qwen4-35b-a3b-abliterated');
    assert.equal(seen.body.stream, true);
    assert.equal(seen.body.temperature, 0.4);
    assert.equal(seen.body.max_tokens, 1500);
    assert.deepEqual(seen.body.messages.map((m) => m.role), ['system', 'user', 'assistant', 'user']);
  } finally { server.close(); }
});

test('model errors use the same plain wording as the phone app and never print the key', async () => {
  const { server, url } = await startServer((req, res) => { res.writeHead(429, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: { message: 'quota exceeded' } })); });
  try {
    const g = { provider: 'gemini', displayName: 'Gemini', baseUrl: url, key: 'SECRET-KEY', model: 'm' };
    await assert.rejects(() => Models.chat(g, 's', [{ role: 'user', content: 'x' }]), (e) => {
      assert.match(e.message, /^Gemini error 429: quota exceeded$/);
      assert.equal(e.message.includes('SECRET-KEY'), false);
      return true;
    });
    const k = { provider: 'kitani', displayName: 'Kitani', baseUrl: url, key: 'SECRET-KEY', model: 'm' };
    await assert.rejects(() => Models.chat(k, 's', [{ role: 'user', content: 'x' }]), (e) => e.message === 'Kitani error 429: quota exceeded' && !e.message.includes('SECRET-KEY'));
    const empty = { provider: 'nvidia', displayName: 'NVIDIA', baseUrl: url, key: '', model: 'm' };
    await assert.rejects(() => Models.chat(empty, 's', [{ role: 'user', content: 'x' }]), (e) => e.message === 'NVIDIA API key is empty.');
  } finally { server.close(); }
});

test('agent uses real Models.chat against a local SSE server end to end', async () => {
  const replies = [
    '{"tool":"remember","args":{"text":"Smoke fact"}}',
    'All done.',
  ];
  const { server, url } = await startServer((req, res, body) => {
    const parsed = JSON.parse(body);
    const text = replies.shift();
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    // Stream in two pieces to exercise delta handling.
    const mid = Math.floor(text.length / 2);
    res.write('data: ' + JSON.stringify({ candidates: [{ content: { parts: [{ text: text.slice(0, mid) }] } }] }) + '\n\n');
    res.write('data: ' + JSON.stringify({ candidates: [{ content: { parts: [{ text: text.slice(mid) }] }, finishReason: 'STOP' }] }) + '\n\n');
    res.end();
  });
  try {
    const ep = { provider: 'gemini', displayName: 'Gemini', baseUrl: url, key: 'k', model: 'm', supportsImages: true };
    const { tmpDirs } = require('./helpers');
    const t = tmpDirs();
    try {
      const M = require('../src/lib/memory');
      const Files = require('../src/lib/files');
      const Tools = require('../src/lib/tools');
      const Readers = require('../src/lib/readers');
      const Prompt = require('../src/lib/prompt');
      const memory = new M.MemoryService(new M.MemoryFile(t.userData));
      const runner = new Tools.ToolRunner({ memory, files: new Files.FileStore({ docsDir: t.docs, tempDir: t.temp }), readers: Readers });
      const out = await Agent.run({ endpoints: [ep], system: Prompt.normalSystem(memory.promptBlock('Smoke fact')), history: [{ role: 'user', content: 'Remember smoke fact' }], tools: runner, chatImpl: Models.chat });
      assert.equal(out, 'All done.');
      assert.equal(memory.facts()[0].text, 'Smoke fact');
    } finally { t.cleanup(); }
  } finally { server.close(); }
});
