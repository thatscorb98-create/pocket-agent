'use strict';
// All Rook desktop tools live in this one module. Laptop control (terminal, apps) can be added
// later as more cases in run(); it is NOT built now.
// Same result shape as Tools.kt: { text, ok, file? }.

const fs = require('node:fs');
const path = require('node:path');
const Endpoints = require('./endpoints');
const { looksLikeImage, mimeFor } = require('./files');
const Keys = require('./keys');
const Models = require('./models');
const LrwTools = require('./lrw-tools');

const TOOL_NAMES = ['open_url', 'remember', 'recall', 'list_files', 'read_file', 'write_file', 'make_file', 'make_image', 'open_file', 'delegate_to_bot', 'join_delegations', 'set_timer', 'list_timers', 'cancel_timer', ...LrwTools.LRW_TOOL_NAMES];

const IMAGE_EDIT_SYSTEM =
  'You prepare one clean text-to-image prompt for the free image generator. ' +
  'You see the source picture and Corbin\'s edit instruction. Describe the edited result as one short prompt of 60 words or less. ' +
  'Keep what should stay the same and apply the edit. Reply with ONLY the prompt text, no quotes, no JSON, no tool call.';

function editAsk(instruction) {
  return 'Edit this picture as Corbin asks and describe the result as an image prompt.\nEdit instruction: ' + String(instruction || '').trim();
}

// Same sensible defaults as the phone: square 768x768 unless Corbin asks for a size in words.
function imageSizeFor(text) {
  const l = String(text || '').toLowerCase();
  if (/\b(landscape|wide|16:9|horizontal|banner)\b/.test(l)) return { width: 768, height: 432 };
  if (/\b(portrait|tall|vertical|phone|9:16|story)\b/.test(l)) return { width: 432, height: 768 };
  if (/\b(4:3|three by four)\b/.test(l)) return { width: 768, height: 576 };
  if (/\b(3:4|four by three)\b/.test(l)) return { width: 576, height: 768 };
  if (/\b(small|thumbnail|tiny|little)\b/.test(l)) return { width: 512, height: 512 };
  return { width: 768, height: 768 };
}

function imageNameFor(text, editing, sourceName) {
  if (editing) {
    const base = String(sourceName || '').replace(/\.[^.]+$/, '').trim();
    return base ? `edited-${base}` : 'edited-image';
  }
  const l = String(text || '').toLowerCase();
  if (l.includes('receipt')) return 'receipt';
  if (l.includes('youtube')) return 'youtube-screenshot';
  if (l.includes('screenshot')) return 'screenshot';
  if (l.includes('logo')) return 'logo';
  if (l.includes('poster')) return 'poster';
  if (l.includes('wallpaper')) return 'wallpaper';
  if (l.includes('avatar')) return 'avatar';
  return 'image';
}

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

// Pollinations Free API Classic: no key, one image per 45 s, sana model, 768x768 max (live checked).
async function fetchImage(prompt, { seed = Date.now() % 1000000, width = 768, height = 768, fetchImpl = fetch } = {}) {
  const clean = String(prompt || '').trim();
  if (!clean) throw new Error('make_image needs a prompt that describes the picture.');
  let res;
  try {
    res = await fetchImpl(Endpoints.pollinationsImageUrl(clean, seed, width, height), { headers: { 'User-Agent': 'Rook/0.6.0' } });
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

// Uses the baked Normal vision model to turn an edit instruction + source picture into one prompt.
async function rewriteEditPrompt(instruction, sourceBytes, mime, { keys = null, chatImpl = Models.chat, fetchImpl = fetch } = {}) {
  const loaded = keys || Keys.loadKeys();
  const ep = Keys.normalEndpoints(loaded).find((e) => e.supportsImages);
  if (!ep) throw new Error('Editing a picture needs the Normal vision model, and this build has no key for it.');
  const source = { name: 'source', mime: String(mime || 'image/jpeg'), base64: Buffer.from(sourceBytes).toString('base64') };
  const reply = await chatImpl(ep, IMAGE_EDIT_SYSTEM, [{ role: 'user', content: editAsk(instruction), attachments: [source] }], { nonStream: true, fetchImpl, signal: AbortSignal.timeout(90000) });
  return String(reply || '').trim().replace(/^```(?:json)?/i, '').replace(/```$/, '').trim().replace(/^"|"$/g, '').trim().slice(0, 600);
}

class ToolRunner {
  constructor({ memory, files, readers, fetchImpl = fetch, imageBytes = null, imageEditBytes = null, onFileMade = null, openFile = null, openDemo = null, docsDir = null, tempDir = null, delegation = null, keys = null, timers = null, lrw = null, approve = null, ownEmail = null }) {
    this.memory = memory;
    this.files = files;
    this.readers = readers;
    this.fetchImpl = fetchImpl;
    this.imageBytes = imageBytes;
    this.imageEditBytes = imageEditBytes;
    this.keys = keys;
    this.imageGen = (prompt, width, height) => fetchImage(prompt, { width, height, fetchImpl });
    this.onFileMade = onFileMade;
    this.openFile = openFile;
    this.docsDir = docsDir;
    this.tempDir = tempDir;
    this.delegation = delegation;
    this.timers = timers;
    this.lrw = lrw;
    this.ownEmail = ownEmail;
    this.approve = approve;
    this.openDemo = openDemo;
  }

  async run(call) {
    const name = String((call && call.name) || '').trim();
    const a = (call && call.args && typeof call.args === 'object') ? call.args : {};
    try {
      const lrwOut = await LrwTools.run(this, name, a);
      if (lrwOut) return lrwOut;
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
          const rawName = String(a.name || '').trim();
          const sourceRaw = String(a.source || a.image || '').trim();
          if (!prompt) return { text: 'Error: make_image needs a prompt that describes the picture, or an edit instruction with a source picture.', ok: false };
          const isEdit = !!sourceRaw;
          const { width, height } = imageSizeFor(prompt);
          const verb = isEdit ? 'edit' : 'make';
          const step = isEdit ? 'image edit' : 'image generation';
          let sourceFile = null;
          let sourceMime = '';
          if (isEdit) {
            sourceFile = this.files.find(sourceRaw);
            const ext = path.extname(sourceRaw).slice(1).toLowerCase();
            if (!sourceFile) return { text: `Error: could not edit the picture. Failing step: source picture. No file named ${sourceRaw} in Rook's folder. Use list_files to see what exists.`, ok: false };
            if (!['png', 'jpg', 'jpeg', 'webp', 'gif', 'bmp'].includes(ext)) return { text: `Error: could not edit the picture. Failing step: source picture. ${sourceRaw} is not a picture file.`, ok: false };
            sourceMime = mimeFor(sourceRaw);
          }
          let bytes;
          try {
            if (isEdit) {
              const src = fs.readFileSync(sourceFile);
              if (!src.length) throw new Error('That source picture is empty.');
              if (src.length > 8 * 1024 * 1024) throw new Error('That source picture is too large to edit (over 8 MB).');
              if (!looksLikeImage(src)) throw new Error('That source file is not a readable picture.');
              if (this.imageEditBytes) {
                bytes = await this.imageEditBytes(prompt, src, sourceMime, width, height);
              } else {
                const rewritten = await rewriteEditPrompt(prompt, src, sourceMime, { keys: this.keys, fetchImpl: this.fetchImpl });
                bytes = await this.imageGen(rewritten, width, height);
              }
            } else if (this.imageBytes) {
              bytes = await this.imageBytes(prompt);
            } else {
              bytes = await this.imageGen(prompt, width, height);
            }
          } catch (e) {
            return { text: `Error: could not ${verb} the picture. Failing step: ${step}. ${e && e.message ? e.message : 'unknown error'}`, ok: false };
          }
          const defaultName = imageNameFor(prompt, isEdit, sourceFile ? path.basename(sourceFile) : '');
          const r = this.files.saveImageBytes(rawName || defaultName, bytes);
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
            res = await this.fetchImpl(full, { headers: { 'User-Agent': 'Rook/0.6.0' }, signal: AbortSignal.timeout(30000) });
          } catch (e) {
            return { text: `Error: could not fetch ${full}: ${e.message || 'network error'}`, ok: false };
          }
          const raw = await res.text();
          if (!res.ok) return { text: `Error: the page returned HTTP ${res.status}.`, ok: false };
          const { title, text } = stripHtml(raw);
          return { text: `URL: ${res.url || full}\nTitle: ${title}\nVisible text:\n${text.slice(0, 3000)}`, ok: true };
        }
        case 'set_timer': {
          if (this.memory && this.memory.isIncognito && this.memory.isIncognito()) {
            return { text: 'Not saved: Abliterated mode never sets timers.', ok: false };
          }
          if (!this.timers) return { text: 'Error: timers are not available here.', ok: false };
          const when = String(a.when || a.time || a.at || '').trim();
          const what = String(a.what || a.text || a.task || '').trim();
          if (!when) return { text: 'Error: set_timer needs a when (for example "at 3pm" or "in 20 minutes").', ok: false };
          if (!what) return { text: 'Error: set_timer needs a what (what the reminder says).', ok: false };
          const out = this.timers.add(when, what);
          return { text: out.message, ok: !!out.ok };
        }
        case 'list_timers': {
          if (this.memory && this.memory.isIncognito && this.memory.isIncognito()) {
            return { text: 'Abliterated mode: timers are off. Nothing is read or written.', ok: false };
          }
          if (!this.timers) return { text: 'Error: timers are not available here.', ok: false };
          return { text: this.timers.listText(), ok: true };
        }
        case 'cancel_timer': {
          if (this.memory && this.memory.isIncognito && this.memory.isIncognito()) {
            return { text: 'Abliterated mode: timers are off. Nothing is changed.', ok: false };
          }
          if (!this.timers) return { text: 'Error: timers are not available here.', ok: false };
          const id = Number(a.id);
          if (!Number.isFinite(id) || id <= 0) return { text: 'Error: cancel_timer needs a timer id (a number from list_timers).', ok: false };
          const out = this.timers.cancel(id);
          return { text: out.message, ok: !!out.ok };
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

module.exports = { ToolRunner, TOOL_NAMES, fetchImage, stripHtml, imageSizeFor, imageNameFor, rewriteEditPrompt, IMAGE_EDIT_SYSTEM, editAsk };
