#!/usr/bin/env node
'use strict';
// Piece 32: fails the desktop release build when the release tag, package.json version,
// installer version, built artifact names and latest.yml do not all agree.

const fs = require('node:fs');
const path = require('node:path');

const TAG_PREFIX = 'desktop-v';
const PLAIN_VERSION = /^\d+\.\d+\.\d+$/;

function normalizeInstallerVersion(value) {
  let s = String(value == null ? '' : value).trim().replace(/^v/i, '');
  if (/^\d+\.\d+\.\d+\.0$/.test(s)) s = s.slice(0, -2);
  return s;
}

function verifyRelease({ tag, packageVersion, installerVersion, distFiles, latestVersion } = {}) {
  const errors = [];
  const pv = String(packageVersion == null ? '' : packageVersion).trim();
  const expectedTag = `${TAG_PREFIX}${pv}`;
  if (!PLAIN_VERSION.test(pv)) errors.push(`package.json version "${pv}" is not plain x.y.z.`);
  const actualTag = String(tag == null ? '' : tag).trim();
  if (actualTag !== expectedTag) {
    errors.push(`Release tag "${actualTag}" does not match package.json version ${pv} (expected "${expectedTag}").`);
  }
  if (installerVersion != null && String(installerVersion).trim() !== '') {
    const iv = normalizeInstallerVersion(installerVersion);
    if (iv !== normalizeInstallerVersion(pv)) {
      errors.push(`Installer version "${installerVersion}" does not match package.json version ${pv}.`);
    }
  }
  if (Array.isArray(distFiles)) {
    const setup = `Rook-Setup-${pv}.exe`;
    const zip = `Rook-${pv}-win.zip`;
    if (!distFiles.includes(setup)) errors.push(`Installer ${setup} was not built.`);
    if (!distFiles.includes(zip)) errors.push(`Portable zip ${zip} was not built.`);
    const wrong = distFiles.filter((n) => (
      (/^Rook-Setup-.*\.exe$/i.test(n) && n !== setup) ||
      (/^Rook-.*-win\.zip$/i.test(n) && n !== zip)
    ));
    if (wrong.length) errors.push(`Build contains artifacts for another version: ${wrong.join(', ')}.`);
  }
  if (latestVersion != null && String(latestVersion).trim() !== '') {
    if (normalizeInstallerVersion(latestVersion) !== normalizeInstallerVersion(pv)) {
      errors.push(`latest.yml version "${latestVersion}" does not match package.json version ${pv}.`);
    }
  }
  return { ok: errors.length === 0, errors, expectedTag, packageVersion: pv };
}

function readLatestYml(distDir) {
  try {
    const text = fs.readFileSync(path.join(distDir, 'latest.yml'), 'utf8');
    const m = /^version:\s*['"]?([^\s'"]+)/m.exec(text);
    return m ? m[1] : null;
  } catch (e) {
    return null;
  }
}

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === '--tag') args.tag = argv[++i];
    else if (a === '--package') args.packageFile = argv[++i];
    else if (a === '--dist') args.dist = argv[++i];
    else if (a === '--installer-version') args.installerVersion = argv[++i];
    else if (a === '--help' || a === '-h') args.help = true;
  }
  return args;
}

function main(argv = process.argv.slice(2)) {
  const args = parseArgs(argv);
  if (args.help) {
    console.log('Usage: node scripts/release-guard.js --tag desktop-vX.Y.Z [--package package.json] [--dist dist] [--installer-version X.Y.Z]');
    return 0;
  }
  let packageVersion = '';
  try {
    const pkg = JSON.parse(fs.readFileSync(args.packageFile || 'package.json', 'utf8'));
    packageVersion = String(pkg.version || '');
  } catch (e) {
    console.error(`Release guard failed:\n - Could not read package version from ${args.packageFile || 'package.json'}: ${e.message}`);
    return 1;
  }
  const distDir = args.dist || 'dist';
  const distFiles = fs.existsSync(distDir) && fs.statSync(distDir).isDirectory() ? fs.readdirSync(distDir) : [];
  const result = verifyRelease({
    tag: args.tag,
    packageVersion,
    installerVersion: args.installerVersion,
    distFiles,
    latestVersion: readLatestYml(distDir),
  });
  if (!result.ok) {
    console.error('Release guard failed:');
    for (const e of result.errors) console.error(' - ' + e);
    return 1;
  }
  console.log(`Release guard passed: tag ${args.tag}, package ${packageVersion}, installer ${args.installerVersion || '(not given)'}.`);
  return 0;
}

if (require.main === module) process.exit(main());

module.exports = { TAG_PREFIX, normalizeInstallerVersion, verifyRelease, readLatestYml, parseArgs, main };
