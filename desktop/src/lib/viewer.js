'use strict';
// In-app file viewer model for the desktop app: image, text and PDF, plus one honest line for other types.

const fs = require('node:fs');
const path = require('node:path');
const Readers = require('./readers');

const MAX_TEXT_VIEW_BYTES = 256 * 1024;
const MAX_IMAGE_VIEW_BYTES = 8 * 1024 * 1024;
const IMAGE_EXT = new Set(['png', 'jpg', 'jpeg', 'webp', 'gif', 'bmp']);
const TEXT_EXT = new Set([
  'txt', 'md', 'markdown', 'csv', 'json', 'yaml', 'yml', 'log', 'tsv', 'ini', 'conf', 'properties',
  'kt', 'kts', 'java', 'py', 'js', 'jsx', 'ts', 'tsx', 'html', 'htm', 'css', 'scss', 'xml', 'sh', 'bat',
  'ps1', 'c', 'h', 'cpp', 'hpp', 'cs', 'go', 'rs', 'rb', 'php', 'sql', 'swift', 'gradle', 'toml',
]);

function extOf(name) {
  const s = String(name || '');
  const i = s.lastIndexOf('.');
  return i > 0 ? s.slice(i + 1).toLowerCase() : '';
}

function kindFor(name) {
  const e = extOf(name);
  if (IMAGE_EXT.has(e)) return 'image';
  if (TEXT_EXT.has(e)) return 'text';
  if (e === 'pdf') return 'pdf';
  return 'other';
}

function sizeLabel(bytes) {
  if (bytes < 1024) return `${bytes} bytes`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function dateLabel(mtimeMs) {
  const d = new Date(mtimeMs);
  const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  const pad = (n) => String(n).padStart(2, '0');
  return `${months[d.getMonth()]} ${d.getDate()}, ${d.getFullYear()} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function infoText(name, bytes, mtimeMs) {
  const ext = extOf(name);
  const type = ext ? ext.toUpperCase() : 'unknown';
  return `Name: ${name}\nSize: ${sizeLabel(bytes)} (${bytes} bytes)\nType: ${type}\nDate: ${dateLabel(mtimeMs)}\n\nRook cannot show this file type yet.`;
}

async function viewFile(filePath) {
  let stat;
  try {
    stat = fs.statSync(filePath);
  } catch (e) {
    return { ok: false, error: 'That file is no longer here.' };
  }
  if (!stat.isFile()) return { ok: false, error: 'That file is no longer here.' };
  const name = path.basename(filePath);
  const kind = kindFor(name);
  const base = { ok: true, name, path: filePath, bytes: stat.size, mtimeMs: stat.mtimeMs, kind, type: extOf(name).toUpperCase() || 'unknown' };
  if (stat.size === 0) {
    return { ...base, empty: true, text: `This file is empty (0 bytes).\n\n${infoText(name, 0, stat.mtimeMs).split('\n\n')[0]}` };
  }
  if (kind === 'image') {
    if (stat.size > MAX_IMAGE_VIEW_BYTES) return { ...base, error: 'That picture is too large to preview (over 8 MB).' };
    try {
      const b64 = fs.readFileSync(filePath).toString('base64');
      const mime = extOf(name) === 'png' ? 'image/png' : extOf(name) === 'webp' ? 'image/webp' : extOf(name) === 'gif' ? 'image/gif' : 'image/jpeg';
      return { ...base, dataUrl: `data:${mime};base64,${b64}` };
    } catch (e) {
      return { ...base, error: 'Rook could not read this image. It may be damaged.' };
    }
  }
  if (kind === 'text') {
    try {
      const fd = fs.openSync(filePath, 'r');
      const len = Math.min(stat.size, MAX_TEXT_VIEW_BYTES);
      const buf = Buffer.alloc(len);
      fs.readSync(fd, buf, 0, len, 0);
      fs.closeSync(fd);
      let text = buf.toString('utf8');
      if (extOf(name) === 'json' && stat.size <= MAX_TEXT_VIEW_BYTES) {
        try { text = JSON.stringify(JSON.parse(text), null, 2); } catch (e) { /* keep raw */ }
      }
      const partial = stat.size > MAX_TEXT_VIEW_BYTES
        ? `Showing the first ${sizeLabel(MAX_TEXT_VIEW_BYTES)} of ${sizeLabel(stat.size)}. This file is only partly shown.`
        : '';
      return { ...base, text, partial };
    } catch (e) {
      return { ...base, error: 'Rook could not read this text file.' };
    }
  }
  if (kind === 'pdf') {
    if (stat.size > 12 * 1024 * 1024) return { ...base, error: 'That PDF is too large to preview (over 12 MB).' };
    try {
      const buf = fs.readFileSync(filePath);
      const pdfParse = require('pdf-parse');
      const data = await pdfParse(buf);
      const text = String((data && data.text) || '').trim();
      const pages = Number(data && data.numpages) || 0;
      if (!text) return { ...base, pages, text: '', info: 'This PDF has no readable text to show here. It may be scanned images, encrypted, or damaged.' };
      return { ...base, pages, text: text.slice(0, 200000) };
    } catch (e) {
      return { ...base, error: 'Rook could not read this PDF. It may be encrypted, damaged, or password protected.' };
    }
  }
  return { ...base, text: infoText(name, stat.size, stat.mtimeMs) };
}

module.exports = { kindFor, infoText, sizeLabel, viewFile, MAX_TEXT_VIEW_BYTES };
