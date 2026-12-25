'use strict';
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

function tmpDirs() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-test-'));
  const userData = path.join(root, 'appdata');
  const docs = path.join(root, 'Documents', 'Rook');
  const temp = path.join(userData, 'incognito_files');
  fs.mkdirSync(userData, { recursive: true });
  fs.mkdirSync(docs, { recursive: true });
  return { root, userData, docs, temp, cleanup: () => fs.rmSync(root, { recursive: true, force: true }) };
}

// Smallest valid-looking 1x1 PNG (for image checks; not decoded, only signature + size).
function tinyPng() {
  const b = Buffer.alloc(33);
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).copy(b, 0);
  b.writeUInt32BE(13, 8);
  b.write('IHDR', 12, 'ascii');
  b.writeUInt32BE(2, 16);
  b.writeUInt32BE(3, 20);
  return b;
}

module.exports = { tmpDirs, tinyPng };
