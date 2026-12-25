'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { tmpDirs, tinyPng } = require('./helpers');
const M = require('../src/lib/memory');
const Files = require('../src/lib/files');
const Tools = require('../src/lib/tools');
const Readers = require('../src/lib/readers');

function makeRunner(t, extra = {}) {
  const store = new M.MemoryFile(t.userData);
  const memory = new M.MemoryService(store, { incognito: () => !!extra.incognito });
  const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp, incognito: () => !!extra.incognito });
  const made = [];
  const opened = [];
  const runner = new Tools.ToolRunner({
    memory,
    files,
    readers: Readers,
    fetchImpl: extra.fetchImpl,
    imageBytes: extra.imageBytes,
    imageEditBytes: extra.imageEditBytes,
    onFileMade: (f) => made.push(f),
    openFile: async (f) => { opened.push(f); return 'Opened ' + path.basename(f) + ' with the default Windows app.'; },
  });
  return { runner, memory, files, made, opened };
}

test('remember and recall route through the tool runner', async () => {
  const t = tmpDirs();
  try {
    const { runner } = makeRunner(t);
    const r = await runner.run({ name: 'remember', args: { text: 'Corbin uses Windows 11' } });
    assert.equal(r.ok, true);
    assert.equal(r.text, 'Remembered: Corbin uses Windows 11');
    const q = await runner.run({ name: 'recall', args: { query: 'windows' } });
    assert.equal(q.text, '- Corbin uses Windows 11');
  } finally { t.cleanup(); }
});

test('write_file, make_file, list_files and read_file stay in Documents/Rook', async () => {
  const t = tmpDirs();
  try {
    const { runner, made } = makeRunner(t);
    const w = await runner.run({ name: 'write_file', args: { name: 'notes.txt', text: 'hello rook' } });
    assert.equal(w.ok, true);
    assert.equal(w.file, path.join(t.docs, 'notes.txt'));
    assert.equal(fs.readFileSync(path.join(t.docs, 'notes.txt'), 'utf8'), 'hello rook');

    const csv = await runner.run({ name: 'make_file', args: { name: 'items.csv', format: 'csv', content: '[["Item","Qty"],["Chips",2],["Soda \\"cold\\"",3]]' } });
    assert.equal(csv.ok, true);
    assert.equal(path.basename(csv.file), 'items.csv');
    assert.equal(fs.readFileSync(csv.file, 'utf8'), 'Item,Qty\r\nChips,2\r\n"Soda ""cold""",3\r\n');
    // Never overwrites: a second file gets a number.
    const csv2 = await runner.run({ name: 'make_file', args: { name: 'items.csv', format: 'csv', content: 'a,b\n1,2' } });
    assert.equal(path.basename(csv2.file), 'items (2).csv');
    // pdf/docx making is refused plainly on desktop.
    const pdf = await runner.run({ name: 'make_file', args: { name: 'report.pdf', format: 'pdf', content: '# Hi' } });
    assert.equal(pdf.ok, false);
    assert.match(pdf.text, /cannot make pdf files on the desktop yet/);
    const md = await runner.run({ name: 'make_file', args: { name: 'plan', format: 'md', content: '# Plan' } });
    assert.equal(path.basename(md.file), 'plan.md');

    assert.equal(made.length, 4);
    const list = await runner.run({ name: 'list_files', args: {} });
    assert.match(list.text, /notes\.txt \(\d+ bytes\)/);
    assert.match(list.text, /plan\.md/);

    const read = await runner.run({ name: 'read_file', args: { name: 'notes.txt' } });
    assert.equal(read.ok, true);
    assert.match(read.text, /hello rook/);

    // Traversal names are made safe, never escape the folder.
    const bad = await runner.run({ name: 'write_file', args: { name: '../../evil.txt', text: 'x' } });
    assert.equal(bad.ok, true);
    assert.ok(path.resolve(bad.file).startsWith(path.resolve(t.docs) + path.sep));
  } finally { t.cleanup(); }
});

test('read_file reads xlsx sheets and image info; missing files give plain errors', async () => {
  const t = tmpDirs();
  try {
    const { runner, files } = makeRunner(t);
    const XLSX = require('xlsx');
    const wb = XLSX.utils.book_new();
    XLSX.utils.book_append_sheet(wb, XLSX.utils.aoa_to_sheet([['Item', 'Cost'], ['Rent', 1200], ['Coffee', 4.5]]), 'Budget');
    fs.writeFileSync(path.join(t.docs, 'budget.xlsx'), XLSX.write(wb, { type: 'buffer', bookType: 'xlsx' }));
    fs.writeFileSync(path.join(t.docs, 'pic.png'), tinyPng());

    const x = await runner.run({ name: 'read_file', args: { name: 'budget.xlsx' } });
    assert.equal(x.ok, true);
    assert.match(x.text, /Sheet: Budget \(3 rows\)/);
    assert.match(x.text, /\| Rent \| 1200 \|/);

    const img = await runner.run({ name: 'read_file', args: { name: 'pic.png' } });
    assert.equal(img.ok, true);
    assert.match(img.text, /Image pic\.png \(PNG, 2 x 3/);

    const missing = await runner.run({ name: 'read_file', args: { name: 'nope.txt' } });
    assert.equal(missing.ok, false);
    assert.match(missing.text, /no file named nope\.txt/);
    const empty = await runner.run({ name: 'read_file', args: {} });
    assert.equal(empty.ok, false);
  } finally { t.cleanup(); }
});

test('open_file opens local files through the host and refuses paths outside Rook folders', async () => {
  const t = tmpDirs();
  try {
    const { runner, opened } = makeRunner(t);
    await runner.run({ name: 'write_file', args: { name: 'a.txt', text: 'a' } });
    const r = await runner.run({ name: 'open_file', args: { name: 'a.txt' } });
    assert.equal(r.ok, true);
    assert.equal(opened.length, 1);
    assert.equal(path.basename(opened[0]), 'a.txt');
    const outside = await runner.run({ name: 'open_file', args: { name: '/etc/passwd' } });
    assert.equal(outside.ok, false);
    assert.equal(opened.length, 1);
  } finally { t.cleanup(); }
});

test('make_image routes to Pollinations bytes and saves a real file card', async () => {
  const t = tmpDirs();
  try {
    let asked = '';
    const { runner, made } = makeRunner(t, { imageBytes: async (prompt) => { asked = prompt; return tinyPng(); } });
    const r = await runner.run({ name: 'make_image', args: { prompt: 'a rook on a dark blue board', name: 'rook-picture' } });
    assert.equal(r.ok, true);
    assert.equal(asked, 'a rook on a dark blue board');
    assert.equal(path.basename(r.file), 'rook-picture.png');
    assert.equal(made.length, 1);
    assert.deepEqual(fs.readFileSync(r.file), tinyPng());
  } finally { t.cleanup(); }
});

test('make_image edits an existing picture through the same tool and reports the failing step', async () => {
  const t = tmpDirs();
  try {
    fs.writeFileSync(path.join(t.docs, 'receipt.png'), tinyPng());
    const seen = {};
    const { runner, made } = makeRunner(t, {
      imageEditBytes: async (instruction, bytes, mime, width, height) => {
        seen.instruction = instruction;
        seen.bytes = bytes.length;
        seen.mime = mime;
        seen.width = width;
        seen.height = height;
        return tinyPng();
      },
    });
    const r = await runner.run({ name: 'make_image', args: { prompt: 'make the receipt look old, portrait', source: 'receipt.png' } });
    assert.equal(r.ok, true);
    assert.equal(seen.instruction, 'make the receipt look old, portrait');
    assert.equal(seen.mime, 'image/png');
    assert.equal(seen.bytes, tinyPng().length);
    assert.equal(seen.width, 432);
    assert.equal(seen.height, 768);
    assert.equal(path.basename(r.file), 'edited-receipt.png');
    assert.equal(made.length, 1);

    const missing = await runner.run({ name: 'make_image', args: { prompt: 'make it old', source: 'nope.png' } });
    assert.equal(missing.ok, false);
    assert.match(missing.text, /Failing step: source picture/);
    assert.match(missing.text, /No file named nope\.png/);
  } finally { t.cleanup(); }
});

test('make_image failure shows the real error, names image generation and creates no picture', async () => {
  const t = tmpDirs();
  try {
    const { runner, made } = makeRunner(t, { imageBytes: async () => { throw new Error('The free image service returned HTTP 500. Try again in a moment.'); } });
    const r = await runner.run({ name: 'make_image', args: { prompt: 'a receipt' } });
    assert.equal(r.ok, false);
    assert.match(r.text, /could not make the picture/);
    assert.match(r.text, /Failing step: image generation/);
    assert.match(r.text, /HTTP 500/);
    assert.equal(made.length, 0);
    assert.deepEqual(fs.readdirSync(t.docs), []);
  } finally { t.cleanup(); }
});

test('open_url fetches a page, strips HTML and returns URL, title and text', async () => {
  const t = tmpDirs();
  try {
    const fakeFetch = async (url) => {
      if (url.includes('x.test')) throw new Error('getaddrinfo ENOTFOUND x.test');
      return { ok: true, status: 200, url, headers: new Headers(), text: async () => '<html><head><title>Example Page</title><style>x{}</style></head><body><h1>Hello</h1><p>World &amp; friends</p><script>bad()</script></body></html>' };
    };
    const { runner } = makeRunner(t, { fetchImpl: fakeFetch });
    const r = await runner.run({ name: 'open_url', args: { url: 'example.com' } });
    assert.equal(r.ok, true);
    assert.match(r.text, /^URL: https:\/\/example\.com\nTitle: Example Page\nVisible text:\nHello World & friends$/);
    const bad = await runner.run({ name: 'open_url', args: {} });
    assert.equal(bad.ok, false);
    const fail = await runner.run({ name: 'open_url', args: { url: 'https://x.test' } });
    assert.equal(fail.ok, false);
  } finally { t.cleanup(); }
});

test('unknown tools and phone-only tools are refused with the desktop tool list', async () => {
  const t = tmpDirs();
  try {
    const { runner } = makeRunner(t);
    assert.equal(Tools.imageSizeFor('a wide poster').width, 768);
    assert.equal(Tools.imageSizeFor('a wide poster').height, 432);
    assert.equal(Tools.IMAGE_EDIT_SYSTEM.includes('text-to-image prompt'), true);
    for (const name of ['tap_text', 'gmail_send', 'spawn_agent', 'schedule_job', 'use_skill']) {
      const r = await runner.run({ name, args: {} });
      assert.equal(r.ok, false, name + ' should be refused on desktop');
      assert.match(r.text, /unknown tool/);
      assert.match(r.text, /open_url, remember, recall, list_files, read_file, write_file, make_file, make_image, open_file/);
    }
  } finally { t.cleanup(); }
});

test('sanitize rules match the phone app', () => {
  assert.equal(Files.sanitizeForFile('../../a b?.txt'), 'a b_.txt');
  assert.equal(Files.sanitizeForFile('..'), null);
  assert.equal(Files.sanitizeForFile(''), null);
  assert.equal(Files.sanitizeForFile('C:\\temp\\report.csv'), 'report.csv');
  assert.equal(Files.sanitizeForFile('x'.repeat(100)).length, 80);
  assert.equal(Files.fileNameFor('report.pdf', 'md'), 'report.md');
  assert.equal(Files.normalizeFormat('Markdown'), 'md');
  assert.equal(Files.normalizeFormat('exe'), null);
  assert.equal(Files.looksLikeImage(tinyPng()), true);
  assert.equal(Files.looksLikeImage(Buffer.from('not an image')), false);
});
