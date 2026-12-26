'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Updates = require('../src/lib/updates');

function release(version, extra = {}) {
  return {
    tag_name: `desktop-v${version}`,
    draft: false,
    assets: [
      { name: `Rook-Setup-${version}.exe`, size: 80123456, browser_download_url: `https://example.test/Rook-Setup-${version}.exe` },
      { name: `Rook-${version}-win.zip`, size: 70123456, browser_download_url: `https://example.test/Rook-${version}-win.zip` },
    ],
    ...extra,
  };
}

test('pickUpdate chooses the newest desktop-v release with the Setup exe', () => {
  const r = Updates.pickUpdate([
    { tag_name: 'v1.22.0', draft: false, assets: [{ name: 'pocket-agent.apk', size: 1, browser_download_url: 'x' }] },
    release('0.7.0'),
    release('0.8.0'),
    release('0.9.0', { draft: true }),
  ], '0.7.0');
  assert.equal(r.available, true);
  assert.equal(r.version, '0.8.0');
  assert.equal(r.size, 80123456);
  assert.equal(r.name, 'Rook-Setup-0.8.0.exe');
  assert.equal(r.downloadUrl, 'https://example.test/Rook-Setup-0.8.0.exe');
});

test('pickUpdate reports no update for equal or older releases', () => {
  assert.equal(Updates.pickUpdate([release('0.8.0')], '0.8.0').available, false);
  assert.equal(Updates.pickUpdate([release('0.7.0')], '0.8.0').available, false);
  assert.equal(Updates.pickUpdate([{ tag_name: 'v1.22.0', assets: [] }], '0.1.0').available, false);
});

test('pickUpdate ignores a stale tag with no matching Setup exe and picks the newest valid version by version number', () => {
  const stale = { tag_name: 'desktop-v0.16.0', draft: false, assets: [{ name: 'Rook-Setup-0.15.0.exe', browser_download_url: 'https://example.test/wrong.exe' }] };
  const r = Updates.pickUpdate([stale, release('0.15.1'), release('0.7.0'), release('0.15.0', { draft: true })], '0.7.0');
  assert.equal(r.available, true);
  assert.equal(r.version, '0.15.1');
  assert.ok(r.ignored.includes('desktop-v0.16.0'));
  const onlyStale = Updates.pickUpdate([stale], '0.7.0');
  assert.equal(onlyStale.available, false);
});

test('checkForUpdate reads the public releases API and maps HTTP failures to one line', async () => {
  const fetchImpl = async (url, opts) => {
    assert.match(url, /\/repos\/thatscorb98-create\/pocket-agent\/releases\?per_page=100$/);
    assert.equal(opts.headers.Accept, 'application/vnd.github+json');
    return { ok: true, status: 200, json: async () => [release('0.8.0')] };
  };
  const r = await Updates.checkForUpdate('0.7.0', { fetchImpl, apiBase: 'https://api.test' });
  assert.equal(r.available, true);
  assert.equal(r.version, '0.8.0');
  const bad = await Updates.checkForUpdate('0.7.0', {
    fetchImpl: async () => ({ ok: false, status: 403, json: async () => [] }),
    apiBase: 'https://api.test',
  });
  assert.match(bad.error, /^GitHub releases API answered HTTP 403\.$/);
});

test('downloadUpdate writes the file, reports progress, and fails cleanly', async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-update-'));
  try {
    const dest = path.join(root, 'updates', 'Rook-Setup-0.8.0.exe');
    const bytes = Buffer.from('fake installer bytes');
    const seen = [];
    const fetchImpl = async () => ({
      ok: true,
      status: 200,
      headers: new Map([['content-length', String(bytes.length)]]),
      body: new ReadableStream({
        start(c) { c.enqueue(new Uint8Array(bytes.subarray(0, 5))); c.enqueue(new Uint8Array(bytes.subarray(5))); c.close(); },
      }),
    });
    const r = await Updates.downloadUpdate({ url: 'https://example.test/setup.exe', dest, fetchImpl, onProgress: (n, t) => seen.push([n, t]) });
    assert.equal(r.ok, true);
    assert.equal(fs.readFileSync(dest, 'utf8'), 'fake installer bytes');
    assert.deepEqual(seen[seen.length - 1], [bytes.length, bytes.length]);

    const bad = await Updates.downloadUpdate({
      url: 'https://example.test/setup.exe',
      dest: path.join(root, 'updates', 'bad.exe'),
      fetchImpl: async () => ({ ok: false, status: 404, headers: new Map(), body: null }),
    });
    assert.equal(bad.ok, false);
    assert.equal(bad.error, 'Download failed: GitHub answered HTTP 404.');
    assert.equal(fs.existsSync(path.join(root, 'updates', 'bad.exe.part')), false);
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('installerScript waits for the silent installer then starts Rook again', () => {
  const s = Updates.installerScript('C:\\Users\\Corbin\\AppData\\Roaming\\Rook\\updates\\Rook-Setup-0.8.0.exe', 'C:\\Users\\Corbin\\AppData\\Local\\Programs\\Rook\\Rook.exe');
  assert.match(s, /^@echo off\r\n/);
  assert.match(s, /start "" \/wait "C:\\Users\\Corbin\\AppData\\Roaming\\Rook\\updates\\Rook-Setup-0\.8\.0\.exe" \/S/);
  assert.match(s, /start "" "C:\\Users\\Corbin\\AppData\\Local\\Programs\\Rook\\Rook\.exe"/);
});

test('auto check throttle: 10 minutes since last check or 30 seconds away, never during busy or update', () => {
  const T0 = 1000000;
  assert.equal(Updates.shouldCheck({ lastCheckAt: 0, leftAt: 0, now: T0, busy: false, updating: false }), true);
  assert.equal(Updates.shouldCheck({ lastCheckAt: T0, leftAt: 0, now: T0 + 60 * 1000 }), false);
  assert.equal(Updates.shouldCheck({ lastCheckAt: T0, leftAt: 0, now: T0 + 10 * 60 * 1000 }), true);
  assert.equal(Updates.shouldCheck({ lastCheckAt: T0, leftAt: T0 + 20 * 1000, now: T0 + 45 * 1000 }), false);
  assert.equal(Updates.shouldCheck({ lastCheckAt: T0, leftAt: T0 + 20 * 1000, now: T0 + 50 * 1000 }), true);
  assert.equal(Updates.shouldCheck({ lastCheckAt: 0, busy: true, now: T0 }), false);
  assert.equal(Updates.shouldCheck({ lastCheckAt: 0, updating: true, now: T0 }), false);
  assert.equal(Updates.shouldCheck({ lastCheckAt: 0, mode: 'ABLITERATED', now: T0 }), false);
});

test('Skip remembers one version until a newer one appears', () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-skip-'));
  try {
    const file = path.join(root, 'update-skip.json');
    assert.equal(Updates.readSkipped(file), '');
    Updates.writeSkipped(file, '0.8.0');
    assert.equal(Updates.readSkipped(file), '0.8.0');
    assert.ok(Updates.compareVersions('0.9.0', Updates.readSkipped(file)) > 0);
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});


test('pickUpdate handles the real old desktop-v0.14.0 tag with extra 0.15.0 files and newer desktop-v0.15.1 by version', () => {
  const oldTag = {
    tag_name: 'desktop-v0.14.0', draft: false,
    assets: [
      { name: 'Rook-0.14.0-win.zip', size: 1, browser_download_url: 'https://example.test/old.zip' },
      { name: 'Rook-0.15.0-win.zip', size: 1, browser_download_url: 'https://example.test/stale.zip' },
      { name: 'Rook-Setup-0.14.0.exe', size: 11, browser_download_url: 'https://example.test/old.exe' },
      { name: 'Rook-Setup-0.15.0.exe', size: 12, browser_download_url: 'https://example.test/stale.exe' },
    ],
  };
  const list = [release('0.15.1'), oldTag, release('0.7.0')];
  assert.deepEqual(
    ['0.7.0', '0.14.0', '0.15.0', '0.15.1'].map((v) => {
      const r = Updates.pickUpdate(list, v);
      return [v, r.available, r.version || ''];
    }),
    [['0.7.0', true, '0.15.1'], ['0.14.0', true, '0.15.1'], ['0.15.0', true, '0.15.1'], ['0.15.1', false, '0.15.1']],
  );
  const onlyOld = Updates.pickUpdate([oldTag], '0.15.0');
  assert.equal(onlyOld.available, false);
  assert.equal(onlyOld.version, '0.14.0');
});
