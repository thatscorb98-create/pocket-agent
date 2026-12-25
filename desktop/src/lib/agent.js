'use strict';
// The agent loop, copied from Agent.kt: ask the model, run any tool it asks for,
// feed the result back, repeat until it answers. Streaming goes to onDelta.

const { ModelException } = require('./models');

function matchingBrace(text, start) {
  let depth = 0, inString = false, escaped = false;
  for (let i = start; i < text.length; i++) {
    const c = text[i];
    if (inString) {
      if (escaped) escaped = false;
      else if (c === '\\') escaped = true;
      else if (c === '"') inString = false;
    } else if (c === '"') inString = true;
    else if (c === '{') depth++;
    else if (c === '}') {
      depth--;
      if (depth === 0) return i;
    }
  }
  return -1;
}

function tryParseObject(text) {
  try {
    if (text.startsWith('{') && text.endsWith('}')) {
      const o = JSON.parse(text);
      return o && typeof o === 'object' && !Array.isArray(o) ? o : null;
    }
  } catch (e) { /* not JSON */ }
  return null;
}

function splitOffer(raw) {
  let offer = false;
  const kept = String(raw || '').split(/\r?\n/).filter((line) => {
    const t = line.trim();
    if (/^OFFER_SKILL:/i.test(t)) {
      const v = t.slice(t.indexOf(':') + 1).trim().toLowerCase();
      if (v.startsWith('yes') || v === 'true' || v === '1') offer = true;
      return false;
    }
    return true;
  }).join('\n').trim();
  return { text: kept, offerSkill: offer };
}

function toReply(obj) {
  const tool = String(obj.tool || '').trim();
  if (tool) {
    const args = (obj.args && typeof obj.args === 'object') ? obj.args
      : (obj.arguments && typeof obj.arguments === 'object') ? obj.arguments : obj;
    return { type: 'tool', call: { name: tool, args } };
  }
  if (Object.prototype.hasOwnProperty.call(obj, 'final')) {
    const f = String(obj.final || '').trim();
    if (f) {
      const split = splitOffer(f);
      if (!split.text) return null;
      const flag = split.offerSkill || obj.skill === true || obj.offer_skill === true;
      return flag ? { type: 'final', text: split.text, offerSkill: true } : { type: 'final', text: split.text };
    }
  }
  return null;
}

/** Accepts a JSON tool call, a {"final": ...} object, or plain text. Same rules as Agent.parseReply. */
function parseReply(raw) {
  let text = String(raw || '').trim();
  if (text.startsWith('```')) {
    text = text.replace(/^```json/, '').replace(/^```/, '').replace(/```$/, '').trim();
  }
  const direct = tryParseObject(text);
  if (direct) {
    const r = toReply(direct);
    if (r) return r;
  }
  let idx = text.indexOf('{');
  while (idx >= 0) {
    const end = matchingBrace(text, idx);
    if (end > idx) {
      const candidate = text.slice(idx, end + 1);
      const obj = tryParseObject(candidate);
      if (obj && (Object.prototype.hasOwnProperty.call(obj, 'tool') || Object.prototype.hasOwnProperty.call(obj, 'final'))) {
        const r = toReply(obj);
        if (r) return r;
      }
    }
    idx = text.indexOf('{', idx + 1);
  }
  const split = splitOffer(text);
  return split.offerSkill ? { type: 'final', text: split.text, offerSkill: true } : { type: 'final', text: split.text };
}

function describe(call) {
  if (call && call.name === 'make_image') {
    const a = call.args || {};
    const source = String(a.source || a.image || '').trim();
    const prompt = String(a.prompt || a.text || '').trim().replace(/\s+/g, ' ').slice(0, 80);
    return source ? `Editing the picture: ${prompt}` : `Making the picture: ${prompt}`;
  }
  const args = JSON.stringify(call.args || {}).slice(0, 160);
  return !call.args || Object.keys(call.args).length === 0 ? call.name : `${call.name} ${args}`;
}

/**
 * Runs one turn. endpoints: array in try order. history: [{role, content, attachments?}].
 * tools: object with async run(call). events: callbacks onDelta, onStepStart, onStepEnd, onTryProvider.
 */
async function run({ endpoints, system, history, tools, maxSteps = 12, chatImpl, signal, onDelta, onStepStart, onStepEnd, onOfferSkill }) {
  const messages = history.map((m) => ({ role: m.role, content: m.content, attachments: m.attachments || [] }));
  let stepCount = 0;
  let active = null;

  async function askModel() {
    if (active) return chatImpl(active, system, messages, { onDelta, signal });
    let last = null;
    for (const ep of endpoints) {
      try {
        const reply = await chatImpl(ep, system, messages, { onDelta, signal });
        active = ep;
        return reply;
      } catch (e) {
        if (e && e.name === 'AbortError') throw e;
        last = e;
      }
    }
    throw last || new ModelException('No model endpoint is configured.');
  }

  while (true) {
    const reply = await askModel();
    const parsed = parseReply(reply);
    if (parsed.type === 'final') {
      if (onOfferSkill) onOfferSkill(parsed.offerSkill === true);
      return parsed.text;
    }
    stepCount++;
    const label = describe(parsed.call);
    if (stepCount > maxSteps) {
      return `I stopped after ${maxSteps} steps so I would not run forever. Last step: ${label}`;
    }
    if (onStepStart) onStepStart(label);
    const result = await tools.run(parsed.call);
    if (onStepEnd) onStepEnd(label, !!result.ok, result.text, result.file || null);
    messages.push({ role: 'assistant', content: reply, attachments: [] });
    messages.push({
      role: 'user',
      content: `TOOL RESULT (${label}):\n${result.text}\n\nIf the task is done, reply with your plain-text final answer. If not, reply with the next tool call as JSON.`,
      attachments: result.attachments || [],
    });
  }
}

module.exports = { run, parseReply, describe, matchingBrace, splitOffer };
