'use strict';
// Per-bot Library rules shared by the desktop window, tests and sync mirror.
// Same record data as the phone: botId, kind, title, ref, preview, createdAt, pinned, updatedAt.

const ALL = 'all';
const FILE = 'file';
const PAGE = 'page';
const IMAGE = 'image';
const LINK = 'link';
const RESULT = 'result';

const TYPE_CHIPS = [
  [ALL, 'All'],
  [FILE, 'Files'],
  [PAGE, 'Pages'],
  [IMAGE, 'Images'],
  [LINK, 'Links'],
  [RESULT, 'Results'],
];

const GROUP_ORDER = ['Today', 'Yesterday', 'This week', 'Earlier'];

const IMAGE_EXT = new Set(['png', 'jpg', 'jpeg', 'webp', 'gif', 'bmp']);

function kindOfFile(name) {
  const ext = String(name || '').split('.').pop().toLowerCase();
  return IMAGE_EXT.has(ext) ? IMAGE : FILE;
}

function kindLabel(kind) {
  switch (kind) {
    case IMAGE: return 'Image';
    case FILE: return 'File';
    case PAGE: return 'Page';
    case LINK: return 'Link';
    case RESULT: return 'Result';
    default: return 'File';
  }
}

function titleFromText(text) {
  const lines = String(text || '').split(/\r?\n/).map((x) => x.trim()).filter(Boolean);
  let line = lines[0] || 'Saved result';
  line = line.replace(/^[#>*\-\s]+/, '').trim() || 'Saved result';
  return line.length <= 60 ? line : line.slice(0, 59).trimEnd() + '…';
}

function previewLine(text) {
  const one = String(text || '').replace(/^[ \t]*#+[ \t]*/gm, '').replace(/\s+/g, ' ').trim();
  return one.length <= 120 ? one : one.slice(0, 119).trimEnd() + '…';
}

function host(url) {
  const m = /^[a-zA-Z][a-zA-Z0-9+.-]*:\/\/([^/?#]+)/.exec(String(url || '').trim());
  if (!m) return String(url || '').trim();
  return m[1].split('@').pop().split(':')[0].toLowerCase();
}

function sizeText(bytes) {
  const n = Number(bytes) || 0;
  if (n < 1024) return `${Math.max(0, Math.trunc(n))} B`;
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB';
  return (n / (1024 * 1024)).toFixed(1) + ' MB';
}

function fileLabel(name) {
  const clean = String(name || 'file');
  const ext = clean.includes('.') ? clean.split('.').pop() : 'file';
  return ext.toUpperCase();
}

function fileFact(name, bytes) {
  return `${fileLabel(name)} · ${sizeText(bytes)}`;
}

function pageFact(url) { return `Page · ${host(url)}`; }
function linkFact(url) { return `Link · ${host(url)}`; }

/** One fact line for a card. Size is used when the caller knows it; otherwise kind or host. */
function factFor(item, extra = {}) {
  const kind = item && item.kind;
  if (kind === PAGE) return pageFact(item.ref || item.preview || '');
  if (kind === LINK) return linkFact(item.ref || '');
  if (kind === FILE || kind === IMAGE) {
    if (Number.isFinite(extra.bytes)) return fileFact(item.ref || 'File', extra.bytes);
    return kindLabel(kind);
  }
  if (kind === RESULT) return 'Result · ' + previewLine(item.ref || item.preview || '');
  return String(item.preview || '');
}

function visibleTo(item, botId) {
  const want = Number(botId) || 0;
  return want <= 0 || (Number(item.botId) || 1) === want;
}

function typeMatches(item, kind) {
  return !kind || kind === ALL || item.kind === kind;
}

function searchMatches(item, botName, query) {
  const q = String(query || '').trim().toLowerCase();
  if (!q) return true;
  return String(item.title || '').toLowerCase().includes(q) || String(botName || '').toLowerCase().includes(q);
}

function botNames(bots) {
  const map = new Map();
  for (const b of Array.isArray(bots) ? bots : []) map.set(Number(b.id) || 1, String(b.name || 'Rook'));
  return map;
}

function filterEntries(items, kind, query, names) {
  const map = names instanceof Map ? names : botNames(names);
  const list = Array.isArray(items) ? items : [];
  return list
    .filter((it) => typeMatches(it, kind) && searchMatches(it, map.get(Number(it.botId) || 1) || 'Rook', query))
    .sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0));
}

function counts(items) {
  const out = { [ALL]: 0, [FILE]: 0, [PAGE]: 0, [IMAGE]: 0, [LINK]: 0, [RESULT]: 0 };
  for (const it of Array.isArray(items) ? items : []) {
    out[ALL]++;
    if (Object.prototype.hasOwnProperty.call(out, it.kind)) out[it.kind]++;
  }
  return out;
}

function startOfDay(ms) {
  const d = new Date(ms);
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

function groupFor(at, now) {
  const today = startOfDay(now);
  const yesterday = startOfDay(now - 24 * 60 * 60 * 1000);
  const y = new Date(now);
  y.setHours(0, 0, 0, 0);
  y.setDate(y.getDate() - 1);
  const w = new Date(now);
  w.setHours(0, 0, 0, 0);
  w.setDate(w.getDate() - 6);
  const t = Number(at) || 0;
  if (t >= today) return 'Today';
  if (t >= y.getTime() || t >= yesterday) return 'Yesterday';
  if (t >= w.getTime()) return 'This week';
  return 'Earlier';
}

function grouped(items, now) {
  const sorted = [...(Array.isArray(items) ? items : [])].sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0));
  const out = [];
  for (const g of GROUP_ORDER) {
    const rows = sorted.filter((it) => groupFor(it.createdAt, now) === g);
    if (rows.length) out.push([g, rows]);
  }
  return out;
}

function pinned(items) {
  return [...(Array.isArray(items) ? items : [])]
    .filter((it) => !!it.pinned)
    .sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0));
}

function unpinned(items) {
  return (Array.isArray(items) ? items : []).filter((it) => !it.pinned);
}

/** Turns a sync \"library\" record into a plain item. Tombstones and bad rows return null. */
function fromRecord(rec) {
  if (!rec || rec.deleted) return null;
  const d = rec.data || {};
  const title = String(d.title || '').trim();
  if (!title) return null;
  const kind = [FILE, PAGE, IMAGE, LINK, RESULT].includes(String(d.kind)) ? String(d.kind) : FILE;
  return {
    id: String(rec.id || ''),
    botId: Number(d.botId) || 1,
    kind,
    title,
    ref: String(d.ref || ''),
    preview: String(d.preview || ''),
    createdAt: Number(d.createdAt) || Number(rec.updatedAt) || 0,
    pinned: !!d.pinned,
    updatedAt: Number(d.updatedAt) || Number(rec.updatedAt) || 0,
  };
}

module.exports = {
  ALL, FILE, PAGE, IMAGE, LINK, RESULT, TYPE_CHIPS, GROUP_ORDER,
  kindOfFile, kindLabel, titleFromText, previewLine, host, sizeText, fileLabel, fileFact,
  pageFact, linkFact, factFor, visibleTo, typeMatches, searchMatches, botNames,
  filterEntries, counts, groupFor, grouped, pinned, unpinned, fromRecord,
};
