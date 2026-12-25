'use strict';
// All Rook desktop tools live in this one module. Laptop control (terminal, apps) can be added
// later as more cases in run(); it is NOT built now.
// Same result shape as Tools.kt: { text, ok, file? }.

const fs = require('node:fs');
const path = require('node:path');
const Endpoints = require('./endpoints');
const { looksLikeImage } = require('./files');

const TOOL_NAMES = ['open_url', 'remember', 'recall', 'list_files', 'read_file', 'write_file', 'make_file', 'make_image', 'open_file', 'delegate_to_bot', 'join_delegations'];

function stripHtml(html) {
  const titleMatch = /<title[^>]*>([\s\S]*?)<\/title>/i.exec(html);
  const title = titleMatch ? titleMatch[1].replace(/\s+/g, ' ').trim() : '';
  const text = html
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<title[\s\S]*?<\/title>/gi, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/\s+/g, ' ')
    .trim();
  return { title, text };
}

// Same rules as ImageGen.kt: Pollinations Free API Classic, no key, one image per 45 s, 768x768.
async function fetchImage(prompt, { seed = Date.now() % 1000000, fetchImpl = fetch } = {}) {
  const clean = String(prompt || '').trim();
  if (!clean) throw new Error('make_image needs a prompt that describes the picture.');
  let res;
  try {
    res = await fetchImpl(Endpoints.pollinationsImageUrl(clean, seed), { headers: { 'User-Agent': 'Rook/1.1.1' } });
  } catch (e) {
    throw new Error('Could not reach the free image service: ' + (e.message || 'network error'));
  }
  if (!res.ok) {
    const retry = Number(res.headers.get('retry-after')) || 45;
    if (res.status === 402 || res.status === 429) throw new Error(`The free image service is busy. It allows one image per 45 seconds. Try again in ${retry} seconds.`);
    throw new Error(`The free image service returned HTTP ${res.status}. Try again in a moment.`);
  }
  const bytes = Buffer.from(await res.arrayBuffer());
  if (bytes.length === 0) throw new Error('The image service returned an empty image.');
  if (bytes.length > 8 * 1024 * 1024) throw new Error('That image is too large to save (over 8 MB).');
  if (!looksLikeImage(bytes)) throw new Error('The image service did not return an image. Try again in a moment.');
  return bytes;
}

class ToolRunner {
  constructor({ memory, files, readers, fetchImpl = fetch, imageBytes = null, onFileMade = null, openFile = null, docsDir = null, tempDir = null, delegation = null }) {
    this.memory = memory;
    this.files = files;
    this.readers = readers;
    this.fetchImpl = fetchImpl;
    this.imageBytes = imageBytes || ((prompt) => fetchImage(prompt, { fetchImpl }));
    this.onFileMade = onFileMade;
    this.openFile = openFile;
    this.docsDir = docsDir;
    this.tempDir = tempDir;
    this.delegation = delegation;
  }

  async run(call) {
    const name = String((call && call.name) || '').trim();
    const a = (call && call.args && typeof call.args === 'object') ? call.args : {};
    try {
      switch (name) {
        case 'remember': {
          const r = this.memory.remember(String(a.text || ''));
          return { text: r.message, ok: r.ok };
        }
        case 'recall': {
          return { text: this.memory.recallText(String(a.query || '')), ok: true };
        }
        case 'list_files':
          return { text: this.files.list(), ok: true };
        case 'read_file': {
          const raw = String(a.name || a.path || a.file || '').trim();
          if (!raw) return { text: 'Error: read_file needs a file name.', ok: false };
          let file = this.files.find(raw);
          if (!file && path.isAbsolute(raw) && fs.existsSync(raw) && fs.statSync(raw).isFile()) file = raw;
          if (!file) return { text: `Error: no file named ${raw} in Rook's folder. Use list_files to see what exists.`, ok: false };
          const r = await this.readers.readFile(file);
          return { text: r.text, ok: r.ok };
        }
        case 'write_file': {
          const r = this.files.write(String(a.name || ''), a.text == null ? '' : String(a.text));
          if (r.ok) this.notifyFile(r.file);
          return { text: r.message, ok: r.ok, file: r.ok ? r.file : undefined };
        }
        case 'make_file': {
          const r = this.files.makeFile(String(a.name || a.file || ''), String(a.format || a.type || ''), a.content == null ? '' : String(a.content));
          if (r.ok) this.notifyFile(r.file);
          return { text: r.message, ok: r.ok, file: r.ok ? r.file : undefined };
        }
        case 'make_image': {
          const prompt = String(a.prompt || a.text || a.description || '').trim();
          const imgName = String(a.name || a.file || '').trim();
          if (!prompt) return { text: 'Error: make_image needs a prompt that describes the picture.', ok: false };
          const bytes = await this.imageBytes(prompt);
          const r = this.files.saveImageBytes(imgName, bytes);
          if (r.ok) this.notifyFile(r.file);
          return { text: r.message, ok: r.ok, file: r.ok ? r.file : undefined };
        }
        case 'open_file': {
          const raw = String(a.name || a.path || '').trim();
          if (!raw) return { text: 'Error: open_file needs a file name.', ok: false };
          let file = this.files.find(raw);
          if (!file && path.isAbsolute(raw) && fs.existsSync(raw) && fs.statSync(raw).isFile()) file = raw;
          if (!file) return { text: `Error: no file named ${raw} in Rook's folder.`, ok: false };
          if (!this.files.isInside(file)) return { text: 'Error: open_file only opens files in Rook\'s folder.', ok: false };
          if (!this.openFile) return { text: `File is at ${file}. Opening apps is not available here.`, ok: true, file };
          const r = await this.openFile(file);
          return { text: r, ok: true, file };
        }
        case 'delegate_to_bot': {
          if (this.memory && this.memory.isIncognito && this.memory.isIncognito()) {
            return { text: 'Error: delegation is off in Abliterated mode. Nothing was handed out.', ok: false };
          }
          if (!this.delegation) return { text: 'Error: bot delegation is not available in this chat.', ok: false };
          const bot = String(a.bot || a.name || a.agent || a.to || '').trim();
          const task = String(a.task || a.brief || '').trim();
          if (!bot) return { text: 'Error: say which bot should take the piece (bot name or id).', ok: false };
          if (!task) return { text: 'Error: say what the piece is in plain words (task).', ok: false };
          const inputText = String(a.text || a.input || a.context || a.notes || '');
          const files = Array.isArray(a.files) ? a.files : (a.files ? [a.files] : []);
          const wait = a.wait === undefined ? true : a.wait !== false;
          const out = await this.delegation.delegate({ target: bot, task, text: inputText, files, wait, parentId: String(a.parent_id || a.parentId || '') });
          return { text: String(out), ok: !String(out).startsWith('Error') };
        }
        case 'join_delegations': {
          if (this.memory && this.memory.isIncognito && this.memory.isIncognito()) {
            return { text: 'Error: delegation is off in Abliterated mode. Nothing was joined.', ok: false };
          }
          if (!this.delegation) return { text: 'Error: bot delegation is not available in this chat.', ok: false };
          const ids = Array.isArray(a.ids) ? a.ids : (a.ids ? [a.ids] : []);
          const waitMs = a.wait_ms != null ? Number(a.wait_ms) : undefined;
          const out = await this.delegation.join({ ids, waitMs });
          return { text: String(out), ok: !String(out).startsWith('Error') };
        }
        case 'open_url': {
          const url = String(a.url || '').trim();
          if (!url) return { text: 'Error: open_url needs a url argument.', ok: false };
          const full = /^https?:\/\//i.test(url) ? url : 'https://' + url;
          let res;
          try {
            res = await this.fetchImpl(full, { headers: { 'User-Agent': 'Rook/0.1.0' }, signal: AbortSignal.timeout(30000) });
          } catch (e) {
            return { text: `Error: could not fetch ${full}: ${e.message || 'network error'}`, ok: false };
          }
          const raw = await res.text();
          if (!res.ok) return { text: `Error: the page returned HTTP ${res.status}.`, ok: false };
          const { title, text } = stripHtml(raw);
          return { text: `URL: ${res.url || full}\nTitle: ${title}\nVisible text:\n${text.slice(0, 3000)}`, ok: true };
        }
        default:
          return { text: `Error: unknown tool '${name}'. Available desktop tools: ${TOOL_NAMES.join(', ')}.`, ok: false };
      }
    } catch (e) {
      return { text: `Error: ${e && e.message ? e.message : 'tool failed'}`, ok: false };
    }
  }

  notifyFile(file) {
    if (!file || !this.onFileMade) return;
    try { this.onFileMade(file); } catch (e) { /* UI callback must not break tools */ }
  }
}

module.exports = { ToolRunner, TOOL_NAMES, fetchImage, stripHtml };
