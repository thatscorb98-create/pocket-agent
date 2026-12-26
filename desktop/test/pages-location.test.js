'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const P = require('../src/lib/pages');
const { PageRules, LocationRules, PageStore, PagesService, makeDraft, publishDraft, removePage } = P;

test('desktop slugs are random, valid and unique', () => {
  const seen = new Set();
  for (let i = 0; i < 600; i++) {
    const s = PageRules.newSlug();
    assert.equal(s.length, 8);
    assert.match(s, /^[abcdefghijkmnpqrstuvwxyz23456789]{8}$/);
    assert.ok(!seen.has(s), 'slug must be unique: ' + s);
    seen.add(s);
  }
  assert.equal(PageRules.publicUrl('abcdefgh'), 'https://thatscorb98-create.github.io/rook-pages/share/abcdefgh.html');
});

test('desktop HTML escapes model markup and never shows secrets or coordinates', () => {
  const html = PageRules.renderHtml('<script>alert(1)</script> & "x"', 1798297200000, { tavily: 'tvly-secretkey123456' });
  assert.ok(!html.includes('<script>alert(1)</script>'));
  assert.ok(html.includes('&lt;script&gt;alert(1)&lt;/script&gt;'));
  assert.ok(html.includes('&amp; &quot;x&quot;'));
  assert.ok(html.includes('Corbin &middot; Rook'));
  assert.ok(html.includes('December 26, 2026'));
  assert.ok(html.includes('#07111f'));
  assert.ok(!html.includes('<script'));
  const clean = PageRules.cleanForPage('key tvly-secretkey123456 token: abc123 home 41.404812, -81.722945', {});
  assert.ok(!clean.includes('tvly-secretkey123456'));
  assert.ok(!clean.includes('abc123'));
  assert.ok(!clean.includes('41.404812'));
  assert.ok(clean.includes('[removed]'));
  assert.ok(clean.includes('[location removed]'));
});

test('desktop failed publish keeps saved copy', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-pages-'));
  const store = new PageStore(path.join(dir, 'pages.json'));
  const draft = makeDraft('Plain text answer.', 1798297200000, {});
  store.upsert(draft);
  const out = await publishDraft(draft, new PagesService({ token: '' }), 1798297200000, {});
  assert.equal(out.published, false);
  assert.equal(out.url, '');
  assert.match(out.error, /Could not publish the page\./);
  assert.match(out.error, /saved on this laptop/);
  store.upsert(out);
  const saved = new PageStore(path.join(dir, 'pages.json')).all();
  assert.equal(saved.length, 1);
  assert.equal(saved[0].content, 'Plain text answer.');
  assert.equal(saved[0].published, false);
  fs.rmSync(dir, { recursive: true, force: true });
});

test('desktop publish then remove deletes the page file', async () => {
  const calls = [];
  let sha = 'blob123';
  const fetchImpl = async (url, opts) => {
    calls.push({ url, method: opts.method, body: opts.body });
    if (opts.method === 'PUT') return { status: 201, text: async () => '{}' };
    if (opts.method === 'GET') return { status: 200, text: async () => JSON.stringify({ sha }) };
    if (opts.method === 'DELETE') return { status: 200, text: async () => '{}' };
    return { status: 405, text: async () => '{}' };
  };
  const service = new PagesService({ token: 't', fetchImpl });
  const draft = makeDraft('Answer to remove.', 1798297200000, {});
  const out = await publishDraft(draft, service, 1798297200000, {});
  assert.equal(out.published, true);
  assert.match(out.url, /\/share\/[a-z2-9]{8}\.html$/);
  assert.ok(calls.some((c) => c.method === 'PUT' && c.url.includes(`/repos/thatscorb98-create/rook-pages/contents/share/${draft.slug}.html`)));
  assert.ok(JSON.parse(calls.find((c) => c.method === 'PUT').body).content);
  const removed = await removePage(out, service);
  assert.equal(removed.error, '');
  assert.equal(removed.published, false);
  assert.equal(removed.url, '');
  const del = calls[calls.length - 1];
  assert.equal(del.method, 'DELETE');
  assert.ok(del.url.includes(`/contents/share/${draft.slug}.html`));
  assert.equal(JSON.parse(del.body).sha, sha);
  assert.ok(calls.some((c) => c.method === 'GET' && c.url.includes(`?ref=main`)));
  // Already missing counts as removed.
  const gone = new PagesService({ token: 't', fetchImpl: async (url, opts) => ({ status: opts.method === 'GET' ? 404 : 200, text: async () => '{}' }) });
  assert.equal((await removePage(out, gone)).error, '');
});

test('desktop location rules use typed city and unknown line', () => {
  assert.ok(LocationRules.needsLocation('best auto repair shops near me'));
  assert.ok(LocationRules.needsLocation('what is closest?'));
  assert.ok(LocationRules.needsLocation('how far is it?'));
  assert.ok(LocationRules.needsLocation("what's around here"));
  assert.ok(!LocationRules.needsLocation('write a short poem'));
  assert.equal(LocationRules.applyToQuery('auto repair shops near me', 'Parma, Ohio'), 'auto repair shops near Parma, Ohio');
  assert.equal(LocationRules.applyToQuery('auto repair shops near me', 'Parma, Ohio'), 'auto repair shops near Parma, Ohio');
  assert.equal(LocationRules.applyToQuery('plumbers in Parma, Ohio', 'Parma, Ohio'), 'plumbers in Parma, Ohio');
  assert.match(LocationRules.contextLine('Parma, Ohio'), /Looking around Parma, Ohio\./);
  assert.equal(LocationRules.ensureLocationLine('Try Joe\'s Garage.', 'Parma, Ohio', true), 'Looking around Parma, Ohio.\n\nTry Joe\'s Garage.');
  assert.equal(LocationRules.ensureLocationLine('Try Joe\'s Garage.', 'Parma, Ohio', false), 'Try Joe\'s Garage.');
  assert.equal(LocationRules.ensureLocationLine('Here is general advice.', '', true), 'I do not know where you are.\n\nHere is general advice.');
});
