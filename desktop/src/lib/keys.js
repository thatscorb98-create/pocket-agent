'use strict';
// Build-time key loading. Keys come from the environment (CI secrets / local env) or from
// keys.generated.js, which the Windows workflow writes at build time and git ignores.
// Keys are never logged and never sent anywhere except their own provider.

const path = require('node:path');
const Endpoints = require('./endpoints');

const GENERATED_FILE = 'keys.generated.js';

function readGenerated(dir) {
  try {
    const file = path.join(dir || __dirname, GENERATED_FILE);
    delete require.cache[require.resolve(file)];
    const g = require(file);
    return g && typeof g === 'object' ? g : {};
  } catch (e) {
    return {};
  }
}

function loadKeys(env = process.env, generated = readGenerated()) {
  const pick = (name) => String((env && env[name]) || generated[name] || '').trim();
  return {
    gemini: pick('GOOGLE_GEMINI_API_KEY'),
    nvidia: pick('NVIDIA_API_KEY'),
    kitani: pick('KITANI_API_KEY'),
  };
}

/** Shared memory key: same env name and fallback as the phone build. Not shown on screen. */
function loadSyncKey(env = process.env, generated = readGenerated()) {
  return String((env && env.ROOK_SYNC_KEY) || (generated && generated.ROOK_SYNC_KEY) || '').trim();
}

function normalEndpoints(keys) {
  // Gemini first, then NVIDIA, then Kitani as the last free fallback (piece 26).
  return Endpoints.normalAll(keys.gemini, keys.nvidia, keys.kitani);
}

function abliteratedEndpoint(keys, localEndpoint) {
  if (localEndpoint) return localEndpoint;
  return Endpoints.kitani(keys.kitani);
}

function endpointsForMode(mode, keys, localEndpoint) {
  return mode === 'ABLITERATED' ? [abliteratedEndpoint(keys, localEndpoint)].filter(Boolean) : normalEndpoints(keys);
}

/** Status lines for Settings. Never shows a key. */
function statusLines(keys, localEndpoint) {
  const normal = normalEndpoints(keys);
  const ab = abliteratedEndpoint(keys, localEndpoint);
  return {
    normal: normal.length
      ? 'Normal: ' + normal.map((e) => `${e.displayName} (${e.model})`).join(' then ')
      : 'Normal: missing built-in key in this build',
    abliterated: ab
      ? (ab.provider === 'local'
        ? `Abliterated: Local model (${ab.model}) at ${ab.baseUrl}`
        : `Abliterated: ${ab.displayName} (${ab.model}) built in`)
      : 'Abliterated: missing built-in key in this build',
    present: { gemini: !!keys.gemini, nvidia: !!keys.nvidia, kitani: !!keys.kitani },
  };
}

module.exports = { loadKeys, loadSyncKey, readGenerated, normalEndpoints, abliteratedEndpoint, endpointsForMode, statusLines, GENERATED_FILE };
