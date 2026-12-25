'use strict';
// Copied behaviour from ModelClient.kt: Gemini generateContent (streaming SSE) and
// OpenAI-compatible /chat/completions (built-in NVIDIA / Kitani). Same body fields and error text.

const Endpoints = require('./endpoints');

class ModelException extends Error {}

function describeNetworkError(e) {
  const base = String((e && e.message) || 'network error');
  const cause = e && e.cause;
  const detail = cause && (cause.code || cause.message);
  return detail && !base.includes(String(detail)) ? `${base} (${detail})` : base;
}

function extractError(raw) {
  try {
    const o = JSON.parse(raw);
    const err = o && o.error;
    if (err && typeof err === 'object') return String(err.message || raw);
    if (typeof err === 'string') return err;
    return raw;
  } catch (e) {
    return raw;
  }
}

function geminiParts(m) {
  const parts = [];
  if (m.content) parts.push({ text: m.content });
  for (const a of m.attachments || []) {
    if (a.base64) parts.push({ inline_data: { mime_type: a.mime, data: a.base64 } });
    else if (a.text != null) parts.push({ text: `[Attached file ${a.name}]\n${a.text}` });
  }
  if (parts.length === 0) parts.push({ text: '' });
  return parts;
}

function openAiContent(m) {
  const hasImage = (m.attachments || []).some((a) => a.base64);
  if (!hasImage) {
    const extra = (m.attachments || []).filter((a) => a.text != null).map((a) => `[Attached file ${a.name}]\n${a.text}`);
    return [m.content, ...extra].filter((x) => x).join('\n\n');
  }
  const arr = [];
  if (m.content) arr.push({ type: 'text', text: m.content });
  for (const a of m.attachments || []) {
    if (a.base64) arr.push({ type: 'image_url', image_url: { url: `data:${a.mime};base64,${a.base64}` } });
    else if (a.text != null) arr.push({ type: 'text', text: `[Attached file ${a.name}]\n${a.text}` });
  }
  return arr;
}

function parseSse(text, onEvent) {
  // Splits an SSE body into JSON events. Calls onEvent(obj) for each data line.
  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line.startsWith('data:')) continue;
    const data = line.slice(5).trim();
    if (!data || data === '[DONE]') continue;
    try {
      onEvent(JSON.parse(data));
    } catch (e) {
      // ignore keep-alive or partial junk
    }
  }
}

async function readStream(response, onJson) {
  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buf = '';
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buf += decoder.decode(value, { stream: true });
    let idx;
    while ((idx = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, idx).replace(/\r$/, '');
      buf = buf.slice(idx + 1);
      parseSse(line, onJson);
    }
  }
  if (buf.trim()) parseSse(buf, onJson);
}

async function postJson(url, headers, body, { signal, fetchImpl = fetch } = {}) {
  let res;
  try {
    res = await fetchImpl(url, { method: 'POST', headers, body: JSON.stringify(body), signal });
  } catch (e) {
    if (e && e.name === 'AbortError') throw e;
    return { error: e };
  }
  return { res };
}

async function callGemini(endpoint, system, messages, opts = {}) {
  if (!endpoint.key) throw new ModelException('Gemini API key is empty.');
  const body = {
    system_instruction: { parts: [{ text: system }] },
    contents: messages.map((m) => ({ role: m.role === 'assistant' ? 'model' : 'user', parts: geminiParts(m) })),
    generationConfig: { temperature: 0.4, maxOutputTokens: 1500 },
  };
  const url = opts.nonStream ? Endpoints.geminiUrl(endpoint.baseUrl, endpoint.model) : Endpoints.geminiStreamUrl(endpoint.baseUrl, endpoint.model);
  const { res, error } = await postJson(url, { 'Content-Type': 'application/json; charset=utf-8', 'x-goog-api-key': endpoint.key }, body, opts);
  if (error) throw new ModelException('Network error talking to Gemini: ' + describeNetworkError(error));
  if (!res.ok) {
    const raw = await res.text();
    throw new ModelException(`Gemini error ${res.status}: ${extractError(raw).slice(0, 500)}`);
  }
  let out = '';
  let finishReason = 'unknown';
  const take = (obj) => {
    const cand = obj && obj.candidates && obj.candidates[0];
    if (!cand) return;
    if (cand.finishReason) finishReason = cand.finishReason;
    const parts = (cand.content && cand.content.parts) || [];
    for (const p of parts) {
      if (p.thought) continue;
      if (p.text) {
        out += p.text;
        if (opts.onDelta) opts.onDelta(p.text);
      }
    }
  };
  if (opts.nonStream) {
    const raw = await res.text();
    let json;
    try { json = JSON.parse(raw); } catch (e) { throw new ModelException('Gemini returned an unreadable reply.'); }
    take(json);
  } else {
    const ct = (res.headers.get('content-type') || '').toLowerCase();
    if (ct.includes('text/event-stream')) {
      await readStream(res, take);
    } else {
      // Some proxies or test servers answer with a plain JSON body.
      const raw = await res.text();
      try {
        const json = JSON.parse(raw);
        take(json);
      } catch (e) {
        parseSse(raw, take);
      }
    }
  }
  const answer = out.trim();
  if (!answer) throw new ModelException(`Gemini gave an empty answer (finish reason: ${finishReason}).`);
  return answer;
}

async function callOpenAiCompatible(endpoint, system, messages, opts = {}) {
  const name = endpoint.displayName;
  if (!endpoint.key) throw new ModelException(`${name} API key is empty.`);
  const body = {
    model: endpoint.model,
    messages: [{ role: 'system', content: system }, ...messages.map((m) => ({ role: m.role === 'assistant' ? 'assistant' : 'user', content: openAiContent(m) }))],
    temperature: 0.4,
    max_tokens: 1500,
    stream: !opts.nonStream,
  };
  const { res, error } = await postJson(Endpoints.chatCompletionsUrl(endpoint.baseUrl), { 'Content-Type': 'application/json; charset=utf-8', Authorization: `Bearer ${endpoint.key}` }, body, opts);
  if (error) throw new ModelException(`Network error talking to ${name}: ${describeNetworkError(error)}`);
  if (!res.ok) {
    const raw = await res.text();
    throw new ModelException(`${name} error ${res.status}: ${extractError(raw).slice(0, 500)}`);
  }
  let out = '';
  const take = (obj) => {
    const choice = obj && obj.choices && obj.choices[0];
    if (!choice) return;
    if (opts.nonStream) {
      const c = (choice.message && choice.message.content) || '';
      if (c) { out += c; if (opts.onDelta) opts.onDelta(c); }
    } else {
      const c = (choice.delta && choice.delta.content) || '';
      if (c) { out += c; if (opts.onDelta) opts.onDelta(c); }
    }
  };
  if (opts.nonStream) {
    const raw = await res.text();
    let json;
    try { json = JSON.parse(raw); } catch (e) { throw new ModelException(`${name} returned an unreadable reply.`); }
    take(json);
  } else {
    const ct = (res.headers.get('content-type') || '').toLowerCase();
    if (ct.includes('text/event-stream')) {
      await readStream(res, take);
    } else {
      const raw = await res.text();
      try { take(JSON.parse(raw)); } catch (e) { parseSse(raw, take); }
    }
  }
  const content = out.trim();
  if (!content) throw new ModelException(`${name} gave an empty answer.`);
  return content;
}

async function chat(endpoint, system, messages, opts = {}) {
  if (endpoint.provider === 'gemini') return callGemini(endpoint, system, messages, opts);
  return callOpenAiCompatible(endpoint, system, messages, opts);
}

module.exports = { ModelException, chat, callGemini, callOpenAiCompatible, extractError, describeNetworkError, geminiParts, openAiContent };
