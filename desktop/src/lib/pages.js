'use strict';
// Piece 31: share pages and typed-city location rules for Rook desktop.

const crypto = require('node:crypto');

class PageRules {
  static get OWNER() { return 'thatscorb98-create'; }
  static get REPO() { return 'rook-pages'; }
  static get BRANCH() { return 'main'; }
  static get BASE_URL() { return 'https://thatscorb98-create.github.io/rook-pages/'; }
  static get SLUG_LENGTH() { return 8; }
  static get ALPHABET() { return 'abcdefghijkmnpqrstuvwxyz23456789'; }

  static newSlug(randomBytes = crypto.randomBytes) {
    const buf = randomBytes(PageRules.SLUG_LENGTH);
    let out = '';
    for (let i = 0; i < PageRules.SLUG_LENGTH; i++) out += PageRules.ALPHABET[buf[i] % PageRules.ALPHABET.length];
    return out;
  }

  static validSlug(slug) {
    return new RegExp(`^[${PageRules.ALPHABET}]{${PageRules.SLUG_LENGTH}}$`).test(String(slug || ''));
  }

  static pagePath(slug) { return `share/${slug}.html`; }
  static publicUrl(slug) { return `${PageRules.BASE_URL}share/${slug}.html`; }
  static canShare(isNormal, abliterated = false) { return !!isNormal && !abliterated; }

  static escapeHtml(text) {
    return String(text == null ? '' : text).replace(/[&<>"']/g, (c) => (
      c === '&' ? '&amp;' : c === '<' ? '&lt;' : c === '>' ? '&gt;' : c === '"' ? '&quot;' : '&#39;'
    ));
  }

  static cleanForPage(content, keys = {}) {
    let out = String(content == null ? '' : content);
    for (const v of Object.values(keys || {})) {
      const s = String(v || '').trim();
      if (s.length >= 6) out = out.split(s).join('[hidden]');
    }
    out = out.replace(/(bearer\s+)[A-Za-z0-9._~+/=-]{12,}/gi, '$1[removed]');
    out = out.replace(/\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{16,}\b/g, '[removed]');
    out = out.replace(/\bgithub_pat_[A-Za-z0-9_]{16,}\b/g, '[removed]');
    out = out.replace(/\bsk-[A-Za-z0-9_-]{12,}\b/g, '[removed]');
    out = out.replace(/\b(?:AIza|tvly-|re_|pk_|rk_|am_)[A-Za-z0-9_-]{10,}\b/g, '[removed]');
    out = out.replace(/((?:api[_-]?key|token|secret|password|passwd)\s*[:=]\s*)[^\s,;]+/gi, '$1[removed]');
    out = out.replace(/-?\d{1,2}\.\d{2,}\s*,\s*-?\d{1,3}\.\d{2,}/g, '[location removed]');
    out = out.replace(/\b(lat(?:itude)?|lon(?:gitude)?)\s*[:=]?\s*-?\d{1,3}\.\d{2,}/gi, '$1 [removed]');
    return out.trim();
  }

  static titleFor(content) {
    const line = String(content || '').split(/\r?\n/).map((s) => s.trim().replace(/^[#*\-<> ]+/, '').trim()).find((s) => s) || '';
    const clean = line.replace(/\s+/g, ' ').trim();
    if (!clean) return 'Rook answer';
    return clean.length <= 80 ? clean : clean.slice(0, 79).trimEnd() + '\u2026';
  }

  static dateText(now = Date.now()) {
    return new Date(now).toLocaleDateString('en-US', { month: 'long', day: 'numeric', year: 'numeric', timeZone: 'UTC' });
  }

  static renderHtml(content, now = Date.now(), keys = {}) {
    const clean = PageRules.cleanForPage(content, keys);
    const title = PageRules.escapeHtml(PageRules.titleFor(clean));
    const body = clean.replace(/\r\n/g, '\n').trim().split(/\n\s*\n+/).filter((p) => p.trim())
      .map((p) => '<p>' + PageRules.escapeHtml(p).replace(/\n/g, '<br>') + '</p>').join('\n');
    const date = PageRules.escapeHtml(PageRules.dateText(now));
    const iso = new Date(now).toISOString().slice(0, 10);
    return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex,nofollow">
<title>${title}</title>
<style>
:root{color-scheme:dark}
*{box-sizing:border-box}
body{margin:0;background:#07111f;color:#e6edf7;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Helvetica,Arial,sans-serif;line-height:1.6}
.page{max-width:720px;margin:0 auto;padding:28px 20px 56px}
header{display:flex;align-items:center;justify-content:space-between;gap:12px;padding-bottom:14px;border-bottom:1px solid #1d3352;color:#8fb3ff;font-size:13px;letter-spacing:.04em;text-transform:uppercase}
header span:last-child{color:#7f95b3;text-transform:none;letter-spacing:0}
h1{font-size:30px;line-height:1.2;margin:26px 0 8px;color:#f4f8ff;overflow-wrap:anywhere}
time{display:block;color:#8fa6c4;font-size:14px;margin-bottom:24px}
main p{margin:0 0 16px;font-size:17px;overflow-wrap:anywhere;white-space:normal}
main{background:#0c1b30;border:1px solid #1d3352;border-radius:18px;padding:20px}
footer{margin-top:22px;color:#7f95b3;font-size:13px}
</style>
</head>
<body>
<div class="page">
<header><span>Corbin &middot; Rook</span><span>Shared page</span></header>
<h1>${title}</h1>
<time datetime="${iso}">${date}</time>
<main>
${body}
</main>
<footer>Made by Rook for Corbin.</footer>
</div>
</body>
</html>
`;
  }
}

class LocationRules {
  static get UNKNOWN_LINE() { return 'I do not know where you are.'; }

  static needsLocation(query) {
    return /\bnear me\b|\bnearby\b|\bclosest\b|\bnearest\b|\bhow far\b|\bwhat'?s around here\b|\baround here\b|\baround me\b|\bwhere am i\b|\bmy area\b|\blocal (?:shops|stores|restaurants|services|businesses|places)\b/i.test(String(query || ''));
  }

  static cleanCity(city) {
    return String(city || '').replace(/\s+/g, ' ').trim().slice(0, 80);
  }

  static applyToQuery(query, city) {
    const q = String(query || '').trim();
    const label = LocationRules.cleanCity(city);
    if (!q || !label) return q;
    if (q.toLowerCase().includes(label.toLowerCase())) return q;
    const replaced = q.replace(/\bnear me\b|\baround here\b|\bnearby\b/gi, `near ${label}`);
    if (replaced !== q) return replaced;
    return `${q} near ${label}`;
  }

  static lookingLine(city) { return `Looking around ${LocationRules.cleanCity(city)}.`; }

  static contextLine(city) {
    const label = LocationRules.cleanCity(city);
    if (!label) return LocationRules.unknownContextLine();
    return `Location context: The user typed this place in Settings: ${label}. Use it for near-me, closest, how-far and around-here questions. When you use the location, include the short line "${LocationRules.lookingLine(label)}". Never state exact coordinates.`;
  }

  static unknownContextLine() {
    return 'Location note: Rook does not know where the user is. Say plainly that you do not know where he is, and answer without using any location.';
  }

  static ensureLocationLine(answer, city, needed) {
    const text = String(answer == null ? '' : answer).trim();
    if (!needed) return text;
    const label = LocationRules.cleanCity(city);
    if (label) {
      if (text.toLowerCase().includes(`looking around ${label}`.toLowerCase())) return text;
      return text ? `${LocationRules.lookingLine(label)}\n\n${text}` : LocationRules.lookingLine(label);
    }
    if (/do not know where you are|don't know where you are/i.test(text)) return text;
    return text ? `${LocationRules.UNKNOWN_LINE}\n\n${text}` : LocationRules.UNKNOWN_LINE;
  }
}

module.exports = { PageRules, LocationRules };

class PageStore {
  constructor(filePath) { this.filePath = filePath; }
  all() {
    try {
      if (!this.filePath || !require('node:fs').existsSync(this.filePath)) return [];
      const arr = JSON.parse(require('node:fs').readFileSync(this.filePath, 'utf8'));
      return Array.isArray(arr) ? arr.filter((p) => p && p.id && p.slug).sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0)) : [];
    } catch (e) { return []; }
  }
  save(pages) {
    const fs = require('node:fs');
    const path = require('node:path');
    fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
    fs.writeFileSync(this.filePath, JSON.stringify(pages, null, 2), 'utf8');
  }
  upsert(page) {
    const pages = this.all();
    const idx = pages.findIndex((p) => p.id === page.id);
    if (idx >= 0) pages[idx] = page; else pages.push(page);
    this.save(pages);
  }
  remove(id) { this.save(this.all().filter((p) => p.id !== id)); }
}

class PagesService {
  constructor({ token = '', fetchImpl = fetch, base = 'https://api.github.com' } = {}) {
    this.token = String(token || '');
    this.fetchImpl = fetchImpl;
    this.base = String(base || 'https://api.github.com').replace(/\/+$/, '');
  }
  get connected() { return !!this.token; }
  _contentUrl(slug) {
    return `${this.base}/repos/${PageRules.OWNER}/${PageRules.REPO}/contents/${PageRules.pagePath(slug)}`;
  }
  async _error(res, raw) {
    let msg = '';
    try { const j = JSON.parse(raw); msg = j && j.message ? j.message : ''; } catch (e) { msg = ''; }
    return `GitHub error ${res.status}: ${String(msg || raw || '').replace(/\s+/g, ' ').slice(0, 180)}`;
  }
  plainError(raw) {
    const clean = String(raw || '').replace(/\s+/g, ' ').trim();
    if (/not connected/i.test(clean)) return clean;
    if (/404/.test(clean)) return 'The page repository or file was not found.';
    if (/403|401/.test(clean)) return 'GitHub did not allow the page change. Check the GitHub connection.';
    if (/422/.test(clean)) return 'GitHub refused the page change.';
    if (/unreachable|could not be reached/i.test(clean)) return 'GitHub could not be reached. Check the internet connection.';
    return 'GitHub refused the page change. ' + clean.slice(0, 140);
  }
  async publish(slug, html, message = 'Add shared page') {
    if (!this.token) return 'GitHub is not connected on this laptop. Sign in with GitHub in Settings, then try again.';
    let res, raw;
    try {
      res = await this.fetchImpl(this._contentUrl(slug), {
        method: 'PUT',
        headers: { Authorization: `Bearer ${this.token}`, Accept: 'application/vnd.github+json', 'Content-Type': 'application/json', 'User-Agent': 'Rook-Desktop/0.15.0' },
        body: JSON.stringify({ message, content: Buffer.from(html, 'utf8').toString('base64'), branch: PageRules.BRANCH }),
      });
      raw = await res.text();
    } catch (e) { return 'GitHub is unreachable: ' + (e && e.message ? e.message : 'network error'); }
    if (res.status < 200 || res.status >= 300) return await this._error(res, raw);
    return '';
  }
  async remove(slug, message = 'Remove shared page') {
    if (!this.token) return 'GitHub is not connected on this laptop. Sign in with GitHub in Settings, then try again.';
    const headers = { Authorization: `Bearer ${this.token}`, Accept: 'application/vnd.github+json', 'Content-Type': 'application/json', 'User-Agent': 'Rook-Desktop/0.15.0' };
    let res, raw;
    try {
      res = await this.fetchImpl(`${this._contentUrl(slug)}?ref=${PageRules.BRANCH}`, { method: 'GET', headers });
      raw = await res.text();
    } catch (e) { return 'GitHub is unreachable: ' + (e && e.message ? e.message : 'network error'); }
    if (res.status === 404) return '';
    if (res.status < 200 || res.status >= 300) return await this._error(res, raw);
    let sha = '';
    try { sha = JSON.parse(raw).sha || ''; } catch (e) { sha = ''; }
    if (!sha) return 'GitHub did not send the file id needed to remove the page.';
    try {
      res = await this.fetchImpl(this._contentUrl(slug), { method: 'DELETE', headers, body: JSON.stringify({ message, sha, branch: PageRules.BRANCH }) });
      raw = await res.text();
    } catch (e) { return 'GitHub is unreachable: ' + (e && e.message ? e.message : 'network error'); }
    if (res.status === 404) return '';
    if (res.status < 200 || res.status >= 300) return await this._error(res, raw);
    return '';
  }
}

function makeDraft(content, now = Date.now(), keys = {}) {
  const clean = PageRules.cleanForPage(content, keys);
  const slug = PageRules.newSlug();
  return { id: slug, slug, title: PageRules.titleFor(clean), url: '', content: clean, dateText: PageRules.dateText(now), createdAt: now, published: false, error: '' };
}

async function publishDraft(draft, service, now = Date.now(), keys = {}) {
  const html = PageRules.renderHtml(draft.content, now, keys);
  const err = await service.publish(draft.slug, html);
  if (!err) return { ...draft, url: PageRules.publicUrl(draft.slug), published: true, error: '' };
  return { ...draft, url: '', published: false, error: 'Could not publish the page. ' + service.plainError(err) + ' The content is saved on this laptop.' };
}

async function removePage(page, service) {
  const err = await service.remove(page.slug);
  if (!err) return { ...page, url: '', published: false, error: '' };
  return { ...page, error: 'Could not remove the page. ' + service.plainError(err) };
}

module.exports = { PageRules, LocationRules, PageStore, PagesService, makeDraft, publishDraft, removePage };
