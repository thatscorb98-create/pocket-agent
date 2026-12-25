'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Viewer = require('../src/lib/viewer');
const { FileStore } = require('../src/lib/files');

function tmp() { return fs.mkdtempSync(path.join(os.tmpdir(), 'rook-viewer-desk-')); }

test('viewer kinds cover image, text, pdf and honest other', () => {
  assert.equal(Viewer.kindFor('photo.JPG'), 'image');
  assert.equal(Viewer.kindFor('notes.md'), 'text');
  assert.equal(Viewer.kindFor('data.csv'), 'text');
  assert.equal(Viewer.kindFor('app.log'), 'text');
  assert.equal(Viewer.kindFor('Main.kt'), 'text');
  assert.equal(Viewer.kindFor('doc.pdf'), 'pdf');
  assert.equal(Viewer.kindFor('archive.zip'), 'other');
  const info = Viewer.infoText('archive.zip', 2048, 0);
  assert.match(info, /Name: archive\.zip/);
  assert.match(info, /Size: 2\.0 KB \(2048 bytes\)/);
  assert.match(info, /Type: ZIP/);
  assert.match(info, /Rook cannot show this file type yet\./);
});

test('viewer reads real text, image, zero-byte and other files', async () => {
  const dir = tmp();
  fs.writeFileSync(path.join(dir, 'notes.txt'), 'Hello Rook\nsecond line');
  const text = await Viewer.viewFile(path.join(dir, 'notes.txt'));
  assert.equal(text.ok, true);
  assert.equal(text.kind, 'text');
  assert.match(text.text, /Hello Rook/);

  const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAFgwJ/lK3Q6wAAAABJRU5ErkJggg==', 'base64');
  fs.writeFileSync(path.join(dir, 'dot.png'), png);
  const img = await Viewer.viewFile(path.join(dir, 'dot.png'));
  assert.equal(img.ok, true);
  assert.equal(img.kind, 'image');
  assert.match(img.dataUrl, /^data:image\/png;base64,/);

  fs.writeFileSync(path.join(dir, 'empty.txt'), '');
  const zero = await Viewer.viewFile(path.join(dir, 'empty.txt'));
  assert.equal(zero.ok, true);
  assert.equal(zero.empty, true);
  assert.match(zero.text, /empty \(0 bytes\)/);

  fs.writeFileSync(path.join(dir, 'blob.zip'), Buffer.from([1, 2, 3, 4]));
  const other = await Viewer.viewFile(path.join(dir, 'blob.zip'));
  assert.equal(other.ok, true);
  assert.equal(other.kind, 'other');
  assert.match(other.text, /Rook cannot show this file type yet\./);

  const missing = await Viewer.viewFile(path.join(dir, 'gone.txt'));
  assert.equal(missing.ok, false);
});

test('viewer reads a broken PDF and a real minimal PDF honestly', async () => {
  const dir = tmp();
  fs.writeFileSync(path.join(dir, 'broken.pdf'), Buffer.from('not a pdf at all'));
  const broken = await Viewer.viewFile(path.join(dir, 'broken.pdf'));
  assert.equal(broken.ok, true);
  assert.match(String(broken.error || broken.info || ''), /PDF/);

  const pdf = '%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 1/Kids[3 0 R]>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF';
  fs.writeFileSync(path.join(dir, 'simple.pdf'), pdf);
  const ok = await Viewer.viewFile(path.join(dir, 'simple.pdf'));
  assert.equal(ok.ok, true);
  assert.equal(ok.kind, 'pdf');
});

test('desktop shared bytes keep display name and temp rules in Abliterated', () => {
  const root = tmp();
  const docs = path.join(root, 'docs');
  const temp = path.join(root, 'temp');
  let incognito = false;
  const files = new FileStore({ docsDir: docs, tempDir: temp, incognito: () => incognito });
  const normal = files.saveSharedBytes('Holiday Photo (1).png', Buffer.from([1, 2, 3]));
  assert.equal(normal.ok, true);
  assert.equal(path.basename(normal.file), 'Holiday Photo (1).png');
  assert.equal(fs.existsSync(path.join(docs, 'Holiday Photo (1).png')), true);

  incognito = true;
  const secret = files.saveSharedBytes('secret.pdf', Buffer.from([4, 5, 6]));
  assert.equal(secret.ok, true);
  assert.equal(fs.existsSync(path.join(temp, 'secret.pdf')), true);
  assert.equal(fs.existsSync(path.join(docs, 'secret.pdf')), false);
  files.wipeTemp();
  assert.equal(fs.existsSync(temp), false);

  const tooBig = files.saveSharedBytes('big.bin', Buffer.alloc(25 * 1024 * 1024 + 1));
  assert.equal(tooBig.ok, false);
});
