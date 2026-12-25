'use strict';
// Copied from FileStore.kt: Rook's folder under Documents, a temp folder for Abliterated mode,
// safe file names, never overwrite (add a number), 2 MB cap for made files, 8 MB cap for images.

const fs = require('node:fs');
const path = require('node:path');

const MAX_FILE_BYTES = 2 * 1024 * 1024;
const MAX_IMAGE_BYTES = 8 * 1024 * 1024;

function sanitizeForFile(name) {
  const base = String(name || '').trim().substring(String(name || '').trim().lastIndexOf('/') + 1).substring(String(name || '').trim().lastIndexOf('\\') + 1);
  if (!base || base === '.' || base === '..') return null;
  const cleaned = base.replace(/[^A-Za-z0-9 ._()-]/g, '_').trim().replace(/^\.+/, '').trim();
  if (!cleaned) return null;
  return cleaned.slice(0, 80);
}

function normalizeFormat(raw) {
  const f = String(raw || '').trim().toLowerCase().replace(/^\./, '');
  if (f === 'pdf') return 'pdf';
  if (f === 'docx') return 'docx';
  if (f === 'csv') return 'csv';
  if (f === 'txt' || f === 'text') return 'txt';
  if (f === 'md' || f === 'markdown') return 'md';
  return null;
}

function fileNameFor(rawName, format) {
  const clean = sanitizeForFile(rawName);
  if (!clean) return null;
  const ext = format === 'markdown' ? 'md' : format;
  const dot = clean.lastIndexOf('.');
  const currentExt = dot > 0 ? clean.slice(dot + 1).toLowerCase() : '';
  const recognized = new Set(['pdf', 'docx', 'csv', 'txt', 'md', 'markdown', 'text', 'log', 'json']);
  const base = dot > 0 && recognized.has(currentExt) ? clean.slice(0, dot) : clean;
  if (!base.trim()) return null;
  return `${base}.${ext}`;
}

function mimeFor(name) {
  const ext = String(name || '').split('.').pop().toLowerCase();
  switch (ext) {
    case 'md': case 'markdown': return 'text/markdown';
    case 'csv': return 'text/csv';
    case 'txt': case 'log': case 'json': return 'text/plain';
    case 'png': return 'image/png';
    case 'jpg': case 'jpeg': return 'image/jpeg';
    case 'webp': return 'image/webp';
    case 'gif': return 'image/gif';
    case 'pdf': return 'application/pdf';
    case 'docx': return 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';
    case 'xlsx': return 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
    default: return 'application/octet-stream';
  }
}

function looksLikeImage(bytes) {
  if (!bytes || bytes.length < 12) return false;
  const jpeg = bytes[0] === 0xff && bytes[1] === 0xd8;
  const png = bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47;
  const webp = bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[8] === 0x57 && bytes[9] === 0x45;
  return jpeg || png || webp;
}

function extensionFor(bytes) {
  if (bytes.length >= 4 && bytes[0] === 0x89 && bytes[1] === 0x50) return 'png';
  if (bytes.length >= 12 && bytes[0] === 0x52 && bytes[8] === 0x57) return 'webp';
  return 'jpg';
}

function uniqueFile(dir, name) {
  const first = path.join(dir, name);
  if (!fs.existsSync(first)) return first;
  const dot = name.lastIndexOf('.');
  const base = dot > 0 ? name.slice(0, dot) : name;
  const ext = dot > 0 ? name.slice(dot) : '';
  for (let i = 2; i <= 999; i++) {
    const candidate = path.join(dir, `${base} (${i})${ext}`);
    if (!fs.existsSync(candidate)) return candidate;
  }
  return path.join(dir, `${base}-${Date.now()}${ext}`);
}

function csvCell(v) {
  const s = v == null ? '' : String(v);
  return /[",\n\r]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s;
}

function csvFromContent(content) {
  const text = String(content || '');
  const trimmed = text.trim();
  if (trimmed.startsWith('[')) {
    try {
      const rows = JSON.parse(trimmed);
      if (Array.isArray(rows) && rows.every((r) => Array.isArray(r))) {
        return rows.map((r) => r.map(csvCell).join(',')).join('\r\n') + '\r\n';
      }
    } catch (e) {
      // not JSON rows; treat as plain CSV text
    }
  }
  return text;
}

class FileStore {
  constructor({ docsDir, tempDir, incognito = () => false }) {
    this.docsDir = docsDir;
    this.tempDir = tempDir;
    this.incognito = incognito;
  }
  activeDir() { return this.incognito() ? this.tempDir : this.docsDir; }
  sanitize(name) { return sanitizeForFile(name); }

  write(name, text) {
    const clean = sanitizeForFile(name);
    if (!clean) return { ok: false, message: 'Error: write_file needs a plain file name, for example notes.txt.' };
    const dir = this.activeDir();
    fs.mkdirSync(dir, { recursive: true });
    const file = path.join(dir, clean);
    const buf = Buffer.from(String(text == null ? '' : text), 'utf8');
    fs.writeFileSync(file, buf);
    const where = this.incognito() ? 'the temporary incognito folder (wiped when you leave this mode)' : "Rook's folder under Documents";
    return { ok: true, file, message: `Wrote ${clean} (${buf.length} bytes) to ${where}.` };
  }

  makeFile(rawName, rawFormat, content) {
    const format = normalizeFormat(rawFormat);
    if (!format) return { ok: false, message: 'Error: make_file format must be md, txt or csv on desktop (pdf and docx making is not on the desktop yet).' };
    if (format === 'pdf' || format === 'docx') return { ok: false, message: `Error: make_file cannot make ${format} files on the desktop yet. Use md or txt instead and say so plainly.` };
    const safeName = fileNameFor(rawName, format);
    if (!safeName) return { ok: false, message: 'Error: make_file needs a plain file name, for example report.md.' };
    const text = String(content == null ? '' : content);
    if (Buffer.byteLength(text, 'utf8') > MAX_FILE_BYTES) return { ok: false, message: 'Error: That file is too large. Files are capped at 2 MB each.' };
    const body = format === 'csv' ? csvFromContent(text) : text;
    const buf = Buffer.from(body, 'utf8');
    if (buf.length > MAX_FILE_BYTES) return { ok: false, message: 'Error: That file is too large. Files are capped at 2 MB each.' };
    const dir = this.activeDir();
    fs.mkdirSync(dir, { recursive: true });
    const file = uniqueFile(dir, safeName);
    try {
      fs.writeFileSync(file, buf);
      const label = format.toUpperCase();
      const message = this.incognito()
        ? `Made ${path.basename(file)} (${buf.length} bytes, ${label}) in the temporary incognito folder. It will be deleted when you leave Abliterated mode.`
        : `Made ${path.basename(file)} (${buf.length} bytes, ${label}) in Rook's folder under Documents. Tap the card to open it.`;
      return { ok: true, file, message };
    } catch (e) {
      return { ok: false, message: `Error: could not write ${safeName}: ${e.message}` };
    }
  }

  saveImageBytes(rawName, bytes) {
    if (!bytes || bytes.length === 0) return { ok: false, message: 'Error: the image was empty.' };
    if (bytes.length > MAX_IMAGE_BYTES) return { ok: false, message: 'Error: that image is too large to save (over 8 MB).' };
    if (!looksLikeImage(bytes)) return { ok: false, message: 'Error: the image service did not return an image. Try again in a moment.' };
    const ext = extensionFor(bytes);
    const raw = String(rawName || '').trim() || `image-${Date.now()}`;
    const safe = sanitizeForFile(raw) || `image-${Date.now()}`;
    const lower = safe.toLowerCase();
    let base = safe;
    if (lower.endsWith('.jpeg')) base = safe.slice(0, -5);
    else if (lower.endsWith('.jpg')) base = safe.slice(0, -4);
    else if (lower.endsWith('.png')) base = safe.slice(0, -4);
    else if (lower.endsWith('.webp')) base = safe.slice(0, -5);
    base = base.trim() || `image-${Date.now()}`;
    const fileName = `${base}.${ext}`;
    const dir = this.activeDir();
    fs.mkdirSync(dir, { recursive: true });
    const file = uniqueFile(dir, fileName);
    try {
      fs.writeFileSync(file, bytes);
      const where = this.incognito()
        ? 'the temporary incognito folder. It will be deleted when you leave Abliterated mode.'
        : "Rook's folder under Documents. Tap it in the chat to open it.";
      return { ok: true, file, message: `Made ${path.basename(file)} (${bytes.length} bytes, ${ext.toUpperCase()} image) in ${where}` };
    } catch (e) {
      return { ok: false, message: `Error: could not write ${fileName}: ${e.message}` };
    }
  }

  saveSharedBytes(rawName, bytes) {
    if (!bytes || bytes.length > 25 * 1024 * 1024) return { ok: false, message: 'Error: that file is too large to save (over 25 MB).' };
    const safe = sanitizeForFile(rawName) || `shared-file-${Date.now()}`;
    const dir = this.activeDir();
    fs.mkdirSync(dir, { recursive: true });
    const file = uniqueFile(dir, safe);
    try {
      fs.writeFileSync(file, bytes);
      const where = this.incognito()
        ? 'the temporary incognito folder. It will be deleted when you leave Abliterated mode.'
        : "Rook's folder under Documents. Open it from Files to view it.";
      return { ok: true, file, message: `Saved ${path.basename(file)} (${bytes.length} bytes) to ${where}` };
    } catch (e) {
      return { ok: false, message: `Error: could not write ${safe}: ${e.message}` };
    }
  }

  listFiles() {
    const dir = this.activeDir();
    if (!fs.existsSync(dir)) return [];
    return fs.readdirSync(dir).filter((n) => fs.statSync(path.join(dir, n)).isFile()).sort((a, b) => a.toLowerCase().localeCompare(b.toLowerCase()));
  }

  list() {
    const files = this.listFiles();
    if (files.length === 0) return 'No files yet.';
    return files.map((n) => `${n} (${fs.statSync(path.join(this.activeDir(), n)).size} bytes)`).join('\n');
  }

  newestFirst() {
    const dir = this.activeDir();
    if (!fs.existsSync(dir)) return [];
    return fs.readdirSync(dir).filter((n) => fs.statSync(path.join(dir, n)).isFile()).map((n) => path.join(dir, n))
      .sort((a, b) => fs.statSync(b).mtimeMs - fs.statSync(a).mtimeMs || path.basename(b).toLowerCase().localeCompare(path.basename(a).toLowerCase()));
  }

  find(name) {
    const clean = sanitizeForFile(name);
    if (!clean) return null;
    const file = path.join(this.activeDir(), clean);
    return fs.existsSync(file) && fs.statSync(file).isFile() ? file : null;
  }

  /** True when a path is inside Rook's folder or its incognito folder. */
  isInside(pathname) {
    if (!pathname) return false;
    const abs = path.resolve(pathname);
    const dirs = [path.resolve(this.docsDir), path.resolve(this.tempDir)];
    return dirs.some((d) => abs === d || abs.startsWith(d + path.sep));
  }

  hasTempFiles() {
    return fs.existsSync(this.tempDir) && fs.readdirSync(this.tempDir).length > 0;
  }

  wipeTemp() {
    fs.rmSync(this.tempDir, { recursive: true, force: true });
  }
}

module.exports = { FileStore, sanitizeForFile, normalizeFormat, fileNameFor, mimeFor, looksLikeImage, extensionFor, csvFromContent, MAX_FILE_BYTES, MAX_IMAGE_BYTES };
