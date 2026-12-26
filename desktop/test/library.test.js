'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const { tmpDirs } = require('./helpers');
const M = require('../src/lib/memory');
const Sync = require('../src/lib/sync');
const Library = require('../src/lib/library');
const { SyncService } = require('../src/lib/sync-service');

const NOW = new Date(2026, 11, 26, 12, 0, 0, 0).getTime();
const at = (daysAgo, hour) => new Date(2026, 11, 26 - daysAgo, hour, 0, 0, 0).getTime();
const item = (id, botId, kind, title, ref = '', createdAt = NOW, pinned = false) => ({ id: String(id), botId, kind, title, ref, preview: '', createdAt, pinned, updatedAt: createdAt });

test('type chips, counts and filters follow the phone rules', () => {
  assert.deepEqual(Library.TYPE_CHIPS.map((x) => x[1]), ['All', 'Files', 'Pages', 'Images', 'Links', 'Results']);
  assert.equal(Library.kindOfFile('rook.jpg'), Library.IMAGE);
  assert.equal(Library.kindOfFile('brief.pdf'), Library.FILE);
  const items = [
    item(1, 1, Library.FILE, 'brief.pdf'),
    item(2, 1, Library.IMAGE, 'rook.jpg'),
    item(3, 1, Library.PAGE, 'News page', 'https://thatscorb98-create.github.io/rook-pages/share/abc.html'),
    item(4, 2, Library.LINK, 'example.com', 'https://example.com/a'),
    item(5, 2, Library.RESULT, 'Launch checklist'),
  ];
  const c = Library.counts(items);
  assert.equal(c.all, 5);
  for (const k of ['file', 'page', 'image', 'link', 'result']) assert.equal(c[k], 1);
  assert.deepEqual(Library.filterEntries(items, Library.FILE, '', {}).map((x) => x.title), ['brief.pdf']);
  assert.deepEqual(Library.filterEntries(items, Library.PAGE, '', {}).map((x) => x.title), ['News page']);
  assert.deepEqual(Library.filterEntries(items, Library.IMAGE, '', {}).map((x) => x.title), ['rook.jpg']);
  assert.deepEqual(Library.filterEntries(items, Library.LINK, '', {}).map((x) => x.title), ['example.com']);
  assert.deepEqual(Library.filterEntries(items, Library.RESULT, '', {}).map((x) => x.title), ['Launch checklist']);
});

test('one bot library is private and all-bots view shows every bot', () => {
  const bots = [{ id: 1, name: 'Rook' }, { id: 2, name: 'Scout' }];
  const items = [item(1, 1, Library.FILE, 'rook-file.pdf'), item(2, 2, Library.FILE, 'scout-file.pdf'), item(3, 2, Library.RESULT, 'Scout result')];
  const scout = items.filter((x) => Library.visibleTo(x, 2));
  assert.equal(scout.length, 2);
  assert.ok(scout.every((x) => x.botId === 2));
  assert.ok(!scout.some((x) => x.title === 'rook-file.pdf'));
  assert.equal(items.filter((x) => Library.visibleTo(x, 0)).length, 3);
  assert.deepEqual(Library.filterEntries(scout, Library.ALL, '', Library.botNames(bots)).map((x) => x.title), ['scout-file.pdf', 'Scout result']);
});

test('search finds by title and by bot name', () => {
  const bots = [{ id: 1, name: 'Rook' }, { id: 2, name: 'Scout' }];
  const items = [item(1, 1, Library.FILE, 'Chess report.pdf'), item(2, 2, Library.RESULT, 'Launch checklist')];
  assert.deepEqual(Library.filterEntries(items, Library.ALL, 'chess', bots).map((x) => x.title), ['Chess report.pdf']);
  assert.deepEqual(Library.filterEntries(items, Library.ALL, 'scout', bots).map((x) => x.title), ['Launch checklist']);
  assert.equal(Library.filterEntries(items, Library.ALL, 'rook', bots).length, 1);
  assert.equal(Library.filterEntries(items, Library.ALL, 'nothing', bots).length, 0);
});

test('recency groups are Today, Yesterday, This week, Earlier newest first', () => {
  const items = [
    item(1, 1, Library.FILE, 'earlier', '', at(20, 9)),
    item(2, 1, Library.FILE, 'old today', '', at(0, 8)),
    item(3, 1, Library.FILE, 'new today', '', at(0, 10)),
    item(4, 1, Library.FILE, 'yesterday', '', at(1, 9)),
    item(5, 1, Library.FILE, 'this week', '', at(4, 9)),
  ];
  const g = Library.grouped(items, NOW);
  assert.deepEqual(g.map((x) => x[0]), ['Today', 'Yesterday', 'This week', 'Earlier']);
  assert.deepEqual(g[0][1].map((x) => x.title), ['new today', 'old today']);
  assert.deepEqual(g[1][1].map((x) => x.title), ['yesterday']);
  assert.deepEqual(g[2][1].map((x) => x.title), ['this week']);
  assert.deepEqual(g[3][1].map((x) => x.title), ['earlier']);
});

test('pinned items sit apart from the recency groups', () => {
  const items = [item(1, 1, Library.FILE, 'pinned file', '', NOW - 10000, true), item(2, 1, Library.FILE, 'normal file', '', NOW - 5000)];
  assert.deepEqual(Library.pinned(items).map((x) => x.title), ['pinned file']);
  assert.deepEqual(Library.unpinned(items).map((x) => x.title), ['normal file']);
  assert.deepEqual(Library.grouped(Library.unpinned(items), NOW).flatMap((x) => x[1]).map((x) => x.title), ['normal file']);
});

test('facts show URL host, file kind and result preview', () => {
  assert.equal(Library.host('https://example.com/a/b?x=1'), 'example.com');
  assert.equal(Library.pageFact('https://thatscorb98-create.github.io/rook-pages/share/abc.html'), 'Page · thatscorb98-create.github.io');
  assert.equal(Library.linkFact('https://example.com/a'), 'Link · example.com');
  assert.equal(Library.fileFact('brief.pdf', 2048), 'PDF · 2.0 KB');
  assert.equal(Library.sizeText(1024 * 1024 + 512 * 1024), '1.5 MB');
  assert.equal(Library.factFor(item(1, 1, Library.PAGE, 'P', 'https://example.com/p')), 'Page · example.com');
  assert.equal(Library.factFor(item(2, 1, Library.LINK, 'L', 'https://example.com/p')), 'Link · example.com');
  assert.equal(Library.factFor(item(3, 1, Library.RESULT, 'R', '# Title\nBody')), 'Result · Title Body');
});

test('saved result title and preview come from the first line', () => {
  assert.equal(Library.titleFromText('# Launch checklist\n\n- Ship it'), 'Launch checklist');
  assert.equal(Library.previewLine('# Launch checklist\n\n- Ship it'), 'Launch checklist - Ship it');
  assert.equal(Library.titleFromText('   \n  '), 'Saved result');
});

test('sync kind library is recognized and remembered by the desktop mirror', () => {
  assert.ok(Sync.SyncRules.KINDS.includes('library'));
  const t = tmpDirs();
  try {
    const mf = new M.MemoryFile(t.userData);
    const mirror = new Sync.DesktopMirror(mf);
    const ids = new Sync.SyncIds({});
    mirror.apply('library', { id: 'dphone-library-1', updatedAt: 5000, deleted: false, data: { botId: 2, kind: 'page', title: 'Scout page', ref: 'https://example.com/p', preview: 'https://example.com/p', createdAt: 4000, pinned: true, updatedAt: 5000 } }, ids);
    const db = mf.load();
    assert.equal(db.library.length, 1);
    assert.equal(db.library[0].title, 'Scout page');
    assert.equal(db.library[0].pinned, true);
    assert.equal(ids.localFor('library', 'dphone-library-1'), '1');
    const rec = Library.fromRecord({ id: 'dphone-library-1', updatedAt: 5000, data: { botId: 2, kind: 'page', title: 'Scout page', ref: 'https://example.com/p', createdAt: 4000, pinned: true } });
    assert.equal(rec.kind, 'page');
    assert.equal(Library.fromRecord({ id: 'x', deleted: true }), null);
  } finally { t.cleanup(); }
});

test('desktop library records can be added, pinned, renamed and deleted; Abliterated writes nothing', async () => {
  const t = tmpDirs();
  try {
    const mf = new M.MemoryFile(t.userData);
    let incognito = false;
    const svc = new SyncService({
      memoryFile: mf,
      syncDir: path.join(t.userData, 'sync'),
      auth: { token: () => '', login: () => '' },
      incognito: () => incognito,
      clock: () => NOW,
    });
    const saved = await svc.recordLibraryItem({ botId: 2, kind: 'file', title: 'brief.pdf', ref: 'brief.pdf', preview: '', createdAt: NOW });
    assert.ok(saved && saved.id);
    assert.equal(svc.libraryItems().length, 1);
    assert.equal((await svc.libraryPin(saved.id, true)).ok, true);
    assert.equal(svc.libraryItems()[0].pinned, true);
    assert.equal((await svc.libraryRename(saved.id, 'Renamed brief')).ok, true);
    assert.equal(svc.libraryItems()[0].title, 'Renamed brief');
    assert.equal((await svc.libraryDelete(saved.id)).ok, true);
    assert.equal(svc.libraryItems().length, 0);
    incognito = true;
    assert.deepEqual(svc.libraryItems(), []);
    assert.equal(await svc.recordLibraryItem({ botId: 1, kind: 'result', title: 'No save', ref: 'x' }), null);
    assert.equal(mf.load().library.length, 0);
    svc.stop();
  } finally { t.cleanup(); }
});
