'use strict';
// Model fallback rules for piece 26 (desktop). Plain error reasons, try order and
// skip-already-failed state so a turn can never loop on the same dead provider.

const PROVIDER_ORDER = ['gemini', 'nvidia', 'kitani'];

function endpointKey(ep) {
  if (!ep) return '';
  return `${ep.provider || ''}|${ep.baseUrl || ''}|${ep.model || ''}`;
}

/** Orders endpoints: the chosen/preferred provider first, then Gemini, NVIDIA, Kitani. Dedupes. */
function fallbackOrder(endpoints, preferred = null) {
  const list = (Array.isArray(endpoints) ? endpoints : []).filter(Boolean);
  const seen = new Set();
  const out = [];
  const add = (ep) => {
    if (!ep) return;
    const key = endpointKey(ep);
    if (seen.has(key)) return;
    seen.add(key);
    out.push(ep);
  };
  const prefKey = typeof preferred === 'string' ? preferred : (preferred && preferred.provider) || '';
  if (prefKey) {
    for (const ep of list) if (ep.provider === prefKey) add(ep);
  }
  for (const provider of PROVIDER_ORDER) {
    for (const ep of list) if (ep.provider === provider) add(ep);
  }
  // Anything else (custom or local) keeps its given order after the known providers.
  for (const ep of list) add(ep);
  return out;
}

function errorText(e) {
  if (!e) return '';
  return String(e.message || e || '').toLowerCase();
}

function isAbortError(e) {
  return !!e && (e.name === 'AbortError' || errorText(e).includes('aborted') || errorText(e).includes('cancel'));
}

/** True for failures worth one short retry on the same model before switching. */
function shouldRetrySame(e) {
  if (!e || isAbortError(e)) return false;
  const m = errorText(e);
  if (/error (401|403|404)\b/.test(m)) return false;
  if (m.includes('api key is empty') || m.includes('unreadable reply')) return false;
  return true;
}

/** One plain reason word or short phrase for the user, never raw JSON or status dumps. */
function reasonPhrase(e) {
  const m = errorText(e);
  if (!m) return 'did not answer';
  if (m.includes('429') || m.includes('quota') || m.includes('rate limit') || m.includes('rate-limit')) return 'busy or rate limited';
  if (m.includes('503') || m.includes('500') || m.includes('502') || m.includes('504') || m.includes('high demand') || m.includes('overload')) return 'busy right now';
  if (m.includes('timeout') || m.includes('timed out') || m.includes('abort')) return 'too slow to answer';
  if (m.includes('empty answer') || m.includes('empty reply')) return 'an empty reply';
  if (m.includes('network') || m.includes('fetch failed') || m.includes('econn') || m.includes('enotfound') || m.includes('socket') || m.includes('connection')) return 'a connection problem';
  if (m.includes('unreadable')) return 'an unreadable reply';
  if (/error 4\d\d/.test(m)) return 'a refused request';
  return 'an error';
}

function isPlainFinal(e) {
  return !!(e && (e.plain === true || e.isFinalModelError === true));
}

/** One plain step line when switching away from a failed model. */
function switchLine(failed, next, e) {
  const from = (failed && failed.displayName) || 'The model';
  const why = reasonPhrase(e);
  const to = next && next.displayName;
  return to
    ? `${from} did not answer (${why}). Switching to ${to} and trying again.`
    : `${from} did not answer (${why}). Trying another model.`;
}

/** One plain final line when every allowed model failed. */
function finalLine(lastError, triedEndpoints) {
  const last = Array.isArray(triedEndpoints) && triedEndpoints.length ? triedEndpoints[triedEndpoints.length - 1] : null;
  const who = (last && last.displayName) || 'The model';
  const why = reasonPhrase(lastError);
  return `I could not get an answer from any model. Last reason: ${who} gave ${why}.`;
}

function finalError(lastError, triedEndpoints) {
  const err = new Error(finalLine(lastError, triedEndpoints));
  err.name = 'ModelException';
  err.plain = true;
  err.isFinalModelError = true;
  return err;
}

module.exports = {
  PROVIDER_ORDER, endpointKey, fallbackOrder, isAbortError, shouldRetrySame,
  reasonPhrase, switchLine, finalLine, finalError, isPlainFinal,
};
