'use strict';
// In-app update checks and installer handoff for Windows.
// Uses the public GitHub releases API with no key. Nothing installs until Update is pressed.

const fs = require('node:fs');
const path = require('node:path');

const REPO = 'thatscorb98-create/pocket-agent';
const RELEASES_PATH = `/repos/${REPO}/releases?per_page=100`;
const ASSET_PREFIX = 'Rook-Setup-';

function apiBase() {
  return String(process.env.ROOK_UPDATE_API_BASE || 'https://api.github.com').replace(/\/+$/, '');
}

function describeError(e) {
  const base = String((e && e.message) || e || 'unknown error').replace(/\s+/g, ' ').trim();
  const cause = e && e.cause;
  const detail = cause && (cause.code || cause.message);
  const line = detail && !base.includes(String(detail)) ? `${base} (${detail})` : base;
  return line.slice(0, 300);
}

function parseVersion(value) {
  const text = String(value || '').trim().replace(/^desktop-v/i, '').replace(/^v/i, '');
  const m = /^(\d+)\.(\d+)\.(\d+)(?:[-+].*)?$/.exec(text);
  if (!m) return null;
  return [Number(m[1]), Number(m[2]), Number(m[3])];
}

function compareVersions(a, b) {
  const x = parseVersion(a);
  const y = parseVersion(b);
  if (!x || !y) return 0;
  for (let i = 0; i < 3; i++) {
    if (x[i] !== y[i]) return x[i] > y[i] ? 1 : -1;
  }
  return 0;
}

/**
 * Picks the newest published desktop-v* release by version, not by list order.
 * A release is ignored as stale when its tag version is not plain x.y.z, when it is a draft or
 * prerelease, or when it has no Rook-Setup-<tag version>.exe asset. Extra assets for other
 * versions in an old tag (the old desktop-v0.14.0 mistake) never make that tag newer.
 */
function pickUpdate(releases, currentVersion) {
  if (!Array.isArray(releases)) return { error: 'The releases list was not readable.' };
  let best = null;
  const ignored = [];
  for (const rel of releases) {
    if (!rel || rel.draft || rel.prerelease) continue;
    const tag = String(rel.tag_name || '').trim();
    if (!tag.startsWith('desktop-v')) continue;
    const version = tag.slice('desktop-v'.length);
    if (!/^\d+\.\d+\.\d+$/.test(version) || !parseVersion(version)) { ignored.push(tag); continue; }
    const assets = Array.isArray(rel.assets) ? rel.assets : [];
    const wanted = `${ASSET_PREFIX}${version}.exe`;
    const asset = assets.find((a) => a && a.name === wanted && a.browser_download_url);
    if (!asset) { ignored.push(tag); continue; }
    if (!best || compareVersions(version, best.version) > 0) {
      best = { version, asset, wanted, release: rel };
    }
  }
  if (!best) return { available: false, ignored };
  if (compareVersions(best.version, currentVersion) <= 0) return { available: false, version: best.version, ignored };
  return {
    available: true,
    version: best.version,
    size: Number(best.asset.size) || 0,
    name: best.wanted,
    downloadUrl: String(best.asset.browser_download_url),
    ignored,
  };
}

async function checkForUpdate(currentVersion, opts = {}) {
  const fetchImpl = opts.fetchImpl || fetch;
  const base = String(opts.apiBase || apiBase()).replace(/\/+$/, '');
  const timeoutMs = opts.timeoutMs || 30000;
  try {
    const res = await fetchImpl(`${base}${RELEASES_PATH}`, {
      headers: {
        Accept: 'application/vnd.github+json',
        'User-Agent': `Rook-Desktop/${currentVersion}`,
      },
      signal: AbortSignal.timeout(timeoutMs),
    });
    if (!res.ok) return { error: `GitHub releases API answered HTTP ${res.status}.` };
    const releases = await res.json();
    const picked = pickUpdate(releases, currentVersion);
    if (picked.error) return { error: picked.error };
    return picked;
  } catch (e) {
    return { error: `Could not check for updates: ${describeError(e)}` };
  }
}

/** Downloads the installer to dest, reporting byte progress. Never throws. */
async function downloadUpdate({ url, dest, fetchImpl = fetch, onProgress, timeoutMs = 120000 }) {
  let handle = null;
  const part = `${dest}.part`;
  try {
    if (!url) return { ok: false, error: 'Download failed: no download link.' };
    await fs.promises.mkdir(path.dirname(dest), { recursive: true });
    let res;
    try {
      res = await fetchImpl(url, {
        headers: { 'User-Agent': 'Rook-Desktop-updater' },
        signal: AbortSignal.timeout(timeoutMs),
      });
    } catch (e) {
      return { ok: false, error: `Download failed: ${describeError(e)}` };
    }
    if (!res.ok) return { ok: false, error: `Download failed: GitHub answered HTTP ${res.status}.` };
    if (!res.body) return { ok: false, error: 'Download failed: the reply had no file data.' };
    const total = Number(res.headers.get('content-length')) || 0;
    handle = await fs.promises.open(part, 'w');
    const reader = res.body.getReader();
    let received = 0;
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      const buf = Buffer.from(value);
      await handle.write(buf);
      received += buf.length;
      if (onProgress) onProgress(received, total);
    }
    await handle.close();
    handle = null;
    if (received === 0) {
      await fs.promises.rm(part, { force: true });
      return { ok: false, error: 'Download failed: the file was empty.' };
    }
    await fs.promises.rename(part, dest);
    return { ok: true, path: dest, bytes: received };
  } catch (e) {
    if (handle) { try { await handle.close(); } catch (err) { /* ignore */ } }
    try { await fs.promises.rm(part, { force: true }); } catch (err) { /* ignore */ }
    return { ok: false, error: `Download failed: ${describeError(e)}` };
  }
}

/** The small helper script that runs the installer silently, then starts Rook again. */
function installerScript(setupPath, exePath) {
  return [
    '@echo off',
    `start "" /wait "${setupPath}" /S`,
    `start "" "${exePath}"`,
    '',
  ].join('\r\n');
}

function runInstaller({ setupPath, exePath, spawnImpl, fsImpl = fs }) {
  const spawn = spawnImpl || require('node:child_process').spawn;
  if (process.platform !== 'win32') return { ok: false, error: 'Update install is available on Windows only.' };
  const scriptPath = path.join(path.dirname(setupPath), 'apply-update.cmd');
  fsImpl.writeFileSync(scriptPath, installerScript(setupPath, exePath), 'utf8');
  const child = spawn('cmd.exe', ['/d', '/c', scriptPath], { detached: true, windowsHide: true, stdio: 'ignore' });
  child.unref();
  return { ok: true };
}

function readSkipped(file) {
  try {
    const o = JSON.parse(fs.readFileSync(file, 'utf8'));
    return o && typeof o.version === 'string' ? o.version : '';
  } catch (e) {
    return '';
  }
}

function writeSkipped(file, version) {
  try {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, JSON.stringify({ version: String(version || '') }) + '\n', 'utf8');
  } catch (e) {
    // Skip still works for this run.
  }
}

const TEN_MINUTES = 10 * 60 * 1000;
const AWAY_30S = 30 * 1000;

/**
 * Throttle rule for automatic update checks (piece 26): check when 10 minutes passed since
 * the last check, or the window was away for at least 30 seconds. Never during a turn or a
 * download. Pure, so it is easy to test.
 */
function shouldCheck({ lastCheckAt = 0, leftAt = 0, now = Date.now(), busy = false, updating = false, mode = 'NORMAL' } = {}) {
  if (busy || updating) return false;
  if (String(mode).toUpperCase() === 'ABLITERATED') return false;
  if (!lastCheckAt) return true;
  if (now - lastCheckAt >= TEN_MINUTES) return true;
  if (leftAt && now - leftAt >= AWAY_30S) return true;
  return false;
}

module.exports = {
  REPO, ASSET_PREFIX, apiBase, describeError, parseVersion, compareVersions, pickUpdate,
  checkForUpdate, downloadUpdate, installerScript, runInstaller, readSkipped, writeSkipped,
  shouldCheck, TEN_MINUTES, AWAY_30S,
};
