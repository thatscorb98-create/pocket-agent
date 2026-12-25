'use strict';
// Local file reading for desktop: text, md, csv, xlsx, pdf, docx and images.
// Same caps as the phone attachment limits where they apply (text 8000 chars, image 20 MB).

const fs = require('node:fs');
const path = require('node:path');
const { mimeFor } = require('./files');

const MAX_TEXT_BYTES = 60_000;
const MAX_TEXT_CHARS = 8000;
const MAX_IMAGE_BYTES = 20 * 1024 * 1024;
const MAX_DOC_BYTES = 12 * 1024 * 1024;

function imageSize(buf) {
  try {
    if (buf.length >= 24 && buf[0] === 0x89 && buf[1] === 0x50 && buf[2] === 0x4e && buf[3] === 0x47) {
      return { width: buf.readUInt32BE(16), height: buf.readUInt32BE(20), type: 'PNG' };
    }
    if (buf.length >= 4 && buf[0] === 0xff && buf[1] === 0xd8) {
      let i = 2;
      while (i + 9 < buf.length) {
        if (buf[i] !== 0xff) { i++; continue; }
        const marker = buf[i + 1];
        const len = buf.readUInt16BE(i + 2);
        if (marker >= 0xc0 && marker <= 0xcf && marker !== 0xc4 && marker !== 0xc8 && marker !== 0xcc) {
          return { width: buf.readUInt16BE(i + 7), height: buf.readUInt16BE(i + 5), type: 'JPEG' };
        }
        i += 2 + len;
      }
      return { width: 0, height: 0, type: 'JPEG' };
    }
    if (buf.length >= 30 && buf.slice(0, 4).toString('ascii') === 'RIFF' && buf.slice(8, 12).toString('ascii') === 'WEBP') {
      return { width: 0, height: 0, type: 'WebP' };
    }
    if (buf.length >= 10 && buf.slice(0, 3).toString('ascii') === 'GIF') {
      return { width: buf.readUInt16LE(6), height: buf.readUInt16LE(8), type: 'GIF' };
    }
  } catch (e) {
    // ignore
  }
  return null;
}

async function readXlsx(buf, name) {
  const XLSX = require('xlsx');
  const wb = XLSX.read(buf, { type: 'buffer' });
  const parts = [];
  for (const sheetName of wb.SheetNames.slice(0, 5)) {
    const rows = XLSX.utils.sheet_to_json(wb.Sheets[sheetName], { header: 1, raw: false, defval: '' });
    const shown = rows.slice(0, 60).map((r) => (Array.isArray(r) ? r : [r]).map((c) => String(c == null ? '' : c).replace(/\|/g, '/').replace(/\s+/g, ' ').trim()));
    const cols = Math.min(30, Math.max(1, ...shown.map((r) => r.length)));
    const md = shown.map((r) => '| ' + Array.from({ length: cols }, (_, i) => r[i] || '').join(' | ') + ' |');
    if (md.length > 1) md.splice(1, 0, '| ' + Array.from({ length: cols }, () => '---').join(' | ') + ' |');
    parts.push(`Sheet: ${sheetName} (${rows.length} rows)\n${md.join('\n')}`);
  }
  return parts.join('\n\n').slice(0, MAX_TEXT_CHARS) || 'That spreadsheet has no readable cells.';
}

async function readPdf(buf) {
  const pdfParse = require('pdf-parse');
  const data = await pdfParse(buf);
  const text = String((data && data.text) || '').trim();
  return text ? text.slice(0, MAX_TEXT_CHARS) : 'That PDF has no readable text.';
}

async function readDocx(buf) {
  const mammoth = require('mammoth');
  const res = await mammoth.extractRawText({ buffer: buf });
  const text = String((res && res.value) || '').trim();
  return text ? text.slice(0, MAX_TEXT_CHARS) : 'That Word file has no readable text.';
}

/** Reads a local file into plain text for the model. Plain errors, never throws on bad files. */
async function readFile(filePath) {
  let buf;
  try {
    buf = fs.readFileSync(filePath);
  } catch (e) {
    return { ok: false, text: `Error: could not open ${path.basename(filePath)}: ${e.message}` };
  }
  const name = path.basename(filePath);
  const ext = name.split('.').pop().toLowerCase();
  try {
    if (['png', 'jpg', 'jpeg', 'webp', 'gif', 'bmp'].includes(ext)) {
      const size = imageSize(buf);
      const dims = size && size.width ? `${size.width} x ${size.height}` : 'size unknown';
      return { ok: true, text: `Image ${name} (${size ? size.type : 'image'}, ${dims}, ${buf.length} bytes). Ask Corbin to attach it in the chat if you need to see what is in it.` };
    }
    if (ext === 'xlsx') {
      if (buf.length > MAX_DOC_BYTES) return { ok: false, text: `Error: ${name} is too large to read (over 12 MB).` };
      return { ok: true, text: await readXlsx(buf, name) };
    }
    if (ext === 'pdf') {
      if (buf.length > MAX_DOC_BYTES) return { ok: false, text: `Error: ${name} is too large to read (over 12 MB).` };
      return { ok: true, text: await readPdf(buf) };
    }
    if (ext === 'docx') {
      if (buf.length > MAX_DOC_BYTES) return { ok: false, text: `Error: ${name} is too large to read (over 12 MB).` };
      return { ok: true, text: await readDocx(buf) };
    }
    const text = buf.subarray(0, MAX_TEXT_BYTES).toString('utf8');
    if (!text.trim()) return { ok: false, text: `Error: ${name} is empty.` };
    return { ok: true, text: `File: ${name}\n${text.slice(0, MAX_TEXT_CHARS)}` };
  } catch (e) {
    return { ok: false, text: `Error: could not read ${name}: ${e && e.message ? e.message : 'unknown error'}` };
  }
}

/** Turns a picked file into a chat attachment: images go inline (base64), docs go as text. */
async function attachmentForChat(filePath) {
  const name = path.basename(filePath);
  const ext = name.split('.').pop().toLowerCase();
  const mime = mimeFor(name);
  let buf;
  try {
    buf = fs.readFileSync(filePath);
  } catch (e) {
    return { error: `I could not open ${name}: ${e.message}` };
  }
  if (['png', 'jpg', 'jpeg', 'webp', 'gif'].includes(ext)) {
    if (buf.length > MAX_IMAGE_BYTES) return { error: 'That image is too large for me to read (it is over 20 MB). Pick a smaller image.' };
    if (buf.length > 6 * 1024 * 1024) return { error: `${name} is over 6 MB. Pick a smaller image so it fits in one message.` };
    return { attachment: { name, mime: mime.startsWith('image/') ? mime : 'image/jpeg', base64: buf.toString('base64') }, kind: 'IMAGE' };
  }
  const read = await readFile(filePath);
  if (!read.ok) return { error: read.text.replace(/^Error: /, 'I could not read that file: ') };
  return { attachment: { name, mime: 'text/plain', text: read.text.slice(0, MAX_TEXT_CHARS) }, kind: ext === 'pdf' ? 'PDF' : 'TEXT' };
}

module.exports = { readFile, attachmentForChat, readXlsx, readPdf, readDocx, imageSize, MAX_TEXT_CHARS };
