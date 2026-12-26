'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Guard = require('../scripts/release-guard');

function distWith(version, extra = []) {
  return [`Rook-Setup-${version}.exe`, `Rook-${version}-win.zip`, 'latest.yml', ...extra];
}

test('release guard passes when tag, package, installer, artifacts and latest.yml agree', () => {
  const r = Guard.verifyRelease({
    tag: 'desktop-v0.15.1', packageVersion: '0.15.1', installerVersion: '0.15.1.0',
    distFiles: distWith('0.15.1'), latestVersion: '0.15.1',
  });
  assert.equal(r.ok, true, r.errors.join('; '));
  assert.equal(r.expectedTag, 'desktop-v0.15.1');
});

test('release guard fails when tag does not match package.json', () => {
  const r = Guard.verifyRelease({
    tag: 'desktop-v0.14.0', packageVersion: '0.15.1', installerVersion: '0.15.1',
    distFiles: distWith('0.15.1'), latestVersion: '0.15.1',
  });
  assert.equal(r.ok, false);
  assert.match(r.errors.join(' '), /Release tag "desktop-v0\.14\.0" does not match package\.json version 0\.15\.1/);
});

test('release guard fails when installer version does not match package.json', () => {
  const r = Guard.verifyRelease({
    tag: 'desktop-v0.15.1', packageVersion: '0.15.1', installerVersion: '0.15.0',
    distFiles: distWith('0.15.1'),
  });
  assert.equal(r.ok, false);
  assert.match(r.errors.join(' '), /Installer version "0\.15\.0" does not match package\.json version 0\.15\.1/);
});

test('release guard fails on wrong artifact names, a second-version artifact, or wrong latest.yml', () => {
  const wrong = Guard.verifyRelease({
    tag: 'desktop-v0.15.1', packageVersion: '0.15.1', installerVersion: '0.15.1',
    distFiles: ['Rook-Setup-0.15.0.exe', 'Rook-0.15.0-win.zip'],
    latestVersion: '0.15.0',
  });
  assert.equal(wrong.ok, false);
  const text = wrong.errors.join(' ');
  assert.match(text, /Installer Rook-Setup-0\.15\.1\.exe was not built/);
  assert.match(text, /Portable zip Rook-0\.15\.1-win\.zip was not built/);
  assert.match(text, /artifacts for another version/);
  assert.match(text, /latest\.yml version "0\.15\.0"/);
});

test('release guard command exits 1 on a mismatched tag and 0 on a matching build', () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-guard-'));
  try {
    const dist = path.join(root, 'dist');
    fs.mkdirSync(dist);
    fs.writeFileSync(path.join(root, 'package.json'), JSON.stringify({ version: '0.15.1' }));
    for (const f of distWith('0.15.1')) fs.writeFileSync(path.join(dist, f), f === 'latest.yml' ? 'version: 0.15.1\n' : 'x');
    const quiet = { log() {}, error() {} };
    assert.equal(Guard.main(['--tag', 'desktop-v0.14.0', '--package', path.join(root, 'package.json'), '--dist', dist, '--installer-version', '0.15.1']), 1);
    assert.equal(Guard.main(['--tag', 'desktop-v0.15.1', '--package', path.join(root, 'package.json'), '--dist', dist, '--installer-version', '0.15.1.0']), 0);
    assert.equal(Guard.main(['--tag', 'desktop-v0.15.1', '--package', path.join(root, 'package.json'), '--dist', dist, '--installer-version', '0.15.0']), 1);
    void quiet;
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});
