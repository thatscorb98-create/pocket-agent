'use strict';
// The agent loop, copied from Agent.kt: ask the model, run any tool it asks for,
// feed the result back, repeat until it answers. Streaming goes to onDelta.
// Piece 26: readable labels, model thinking, and automatic model fallback.

const { ModelException } = require('./models');
const Fallback = require('./fallback');
const Steps = require('./steps');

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

function thinkingFrom(obj) {
  if (!obj) return '';
  const v = obj.thinking != null ? obj.thinking : obj.reason;
  return String(v == null ? '' : v).replace(/\s+/g, ' ').trim().slice(0, 140);
}

function toReply(obj) {
  const tool = String(obj.tool || '').trim();
  if (tool) {
    const args = (obj.args && typeof obj.args === 'object') ? obj.args
      : (obj.arguments && typeof obj.arguments === 'object') ? obj.arguments : obj;
    const call = { name: tool, args };
    const thinking = thinkingFrom(obj);
    if (thinking) call.thinking = thinking;
    return { type: 'tool', call };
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

/** Kept for the model-facing TOOL RESULT message (not shown in the chat). */
function describe(call) {
  const name = String((call && call.name) || '');
  const args = JSON.stringify((call && call.args) || {}).slice(0, 160);
  return !call || !call.args || Object.keys(call.args).length === 0 ? name : `${name} ${args}`;
}

/**
 * Runs one turn. endpoints: array in try order. history: [{role, content, attachments?}].
 * tools: object with async run(call). Events: onDelta, onStepStart(label, info), onStepEnd(label, ok, snippet, file, info),
 * onModelSwitch(line, info), onOfferSkill.
 * Piece 26: on a model failure, retry the same model once, then switch to the next endpoint
 * (chosen/Gemini, then NVIDIA, then Kitani). Failed endpoints are skipped for the rest of the turn.
 */
async function run({
  endpoints, system, history, tools, maxSteps = 12, chatImpl, signal,
  onDelta, onStepStart, onStepEnd, onModelSwitch, onOfferSkill,
  retryDelayMs = 1200, sleepImpl = null,
}) {
  const messages = history.map((m) => ({ role: m.role, content: m.content, attachments: m.attachments || [] }));
  let stepCount = 0;
  let active = null;
  const failed = new Set();
  const triedAll = [];
  let lastError = null;
  const sleep = sleepImpl || ((ms) => new Promise((resolve) => setTimeout(resolve, ms)));

  async function askModel() {
    const queue = Fallback.fallbackOrder(endpoints, active).filter((ep) => !failed.has(Fallback.endpointKey(ep)));
    if (queue.length === 0) throw Fallback.finalError(lastError, triedAll);
    for (let i = 0; i < queue.length; i++) {
      const ep = queue[i];
      if (!triedAll.some((t) => Fallback.endpointKey(t) === Fallback.endpointKey(ep))) triedAll.push(ep);
      let epError = null;
      for (let attempt = 0; attempt < 2; attempt++) {
        try {
          const reply = await chatImpl(ep, system, messages, { onDelta, signal });
          active = ep;
          return reply;
        } catch (e) {
          if (Fallback.isAbortError(e)) throw e;
          epError = e;
          lastError = e;
          if (attempt === 0 && Fallback.shouldRetrySame(e)) {
            if (retryDelayMs > 0) await sleep(retryDelayMs);
            continue;
          }
          break;
        }
      }
      failed.add(Fallback.endpointKey(ep));
      const next = queue.slice(i + 1).find((n) => !failed.has(Fallback.endpointKey(n)));
      if (next && onModelSwitch) {
        const line = Fallback.switchLine(ep, next, epError);
        onModelSwitch(line, { from: ep.provider, to: next.provider, reason: Fallback.reasonPhrase(epError) });
      }
    }
    throw Fallback.finalError(lastError, triedAll);
  }

  while (true) {
    const reply = await askModel();
    const parsed = parseReply(reply);
    if (parsed.type === 'final') {
      if (onOfferSkill) onOfferSkill(parsed.offerSkill === true);
      return parsed.text;
    }
    stepCount++;
    const call = parsed.call;
    const label = Steps.stepLabel(call);
    const thinking = Steps.thinkingOf(call);
    const rawCall = JSON.stringify({ tool: call.name, args: call.args || {} });
    if (stepCount > maxSteps) {
      return `I stopped after ${maxSteps} steps so I would not run forever. Last step: ${label}`;
    }
    if (onStepStart) onStepStart(label, { thinking, raw: rawCall, tool: call.name });
    const result = await tools.run(call);
    const ok = !!result.ok;
    const shortLine = Steps.resultLine(call.name, ok, result.text);
    if (onStepEnd) onStepEnd(label, ok, result.text, result.file || null, {
      thinking, raw: rawCall, tool: call.name, resultLine: shortLine,
      rawResult: String(result.text || '').slice(0, 600),
    });
    messages.push({ role: 'assistant', content: reply, attachments: [] });
    messages.push({
      role: 'user',
      content: `TOOL RESULT (${describe(call)}):\n${result.text}\n\nIf the task is done, reply with your plain-text final answer. If not, reply with the next tool call as JSON.`,
      attachments: result.attachments || [],
    });
  }
}

module.exports = { run, parseReply, describe, matchingBrace, splitOffer, thinkingFrom };
