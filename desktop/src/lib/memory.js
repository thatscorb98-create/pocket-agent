'use strict';
// Memory store with the same record shape as the phone's MemoryDb v4 (fixer_memory.db):
// facts(id, text, learnedAt, source, botId), tasks(id, text, status, done, updatedAt, botId),
// messages(id, botId, role, content, createdAt), notes(id, text, createdAt),
// bots(id, name, job, color, archived, createdAt), skills(id, botId, name, whenToUse, steps, createdAt, updatedAt).
// Stored in one JSON file in %APPDATA%/Rook so a later sync piece can share it with the phone.

const fs = require('node:fs');
const path = require('node:path');

const SCHEMA_VERSION = 4;
const ROOK_ID = 1;
const ROOK_BOT = { id: ROOK_ID, name: 'Rook', job: 'Primary bot. Runs chat, memory, files and tools.', color: 'blue', archived: false };

function emptyStore(now = Date.now()) {
  return {
    schema: SCHEMA_VERSION,
    bots: [{ ...ROOK_BOT, createdAt: now }],
    facts: [],
    tasks: [],
    messages: [],
    notes: [],
    skills: [],
    files: [],
    library: [],
    timers: [],
    nextIds: {},
  };
}

function normalize(store, now = Date.now()) {
  const out = store && typeof store === 'object' ? store : {};
  const base = emptyStore(now);
  const merged = {
    schema: SCHEMA_VERSION,
    bots: Array.isArray(out.bots) && out.bots.length ? out.bots : base.bots,
    facts: Array.isArray(out.facts) ? out.facts : [],
    tasks: Array.isArray(out.tasks) ? out.tasks : [],
    messages: Array.isArray(out.messages) ? out.messages : [],
    notes: Array.isArray(out.notes) ? out.notes : [],
    skills: Array.isArray(out.skills) ? out.skills : [],
    files: Array.isArray(out.files) ? out.files : [],
    library: Array.isArray(out.library) ? out.library : [],
    timers: Array.isArray(out.timers) ? out.timers : [],
    nextIds: out.nextIds && typeof out.nextIds === 'object' ? out.nextIds : {},
  };
  if (!merged.bots.some((b) => b.id === ROOK_ID)) merged.bots.unshift({ ...ROOK_BOT, createdAt: now });
  return merged;
}

class MemoryFile {
  constructor(dir) {
    this.dir = dir;
    this.file = path.join(dir, 'memory.json');
    this.data = null;
  }
  load() {
    if (this.data) return this.data;
    try {
      this.data = normalize(JSON.parse(fs.readFileSync(this.file, 'utf8')));
    } catch (e) {
      this.data = emptyStore();
    }
    return this.data;
  }
  save() {
    if (!this.data) return;
    fs.mkdirSync(this.dir, { recursive: true });
    const tmp = this.file + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2), 'utf8');
    fs.renameSync(tmp, this.file);
  }
  // ---- Timers (piece 25). Local only; Abliterated never reaches these helpers. ----
  timers() {
    return [...this.load().timers];
  }
  timer(id) {
    return this.load().timers.find((t) => Number(t.id) === Number(id)) || null;
  }
  addTimer(timer) {
    const db = this.load();
    const id = this.nextId(db.timers, 'timers');
    const saved = { ...timer, id };
    db.timers.push(saved);
    this.save();
    return saved;
  }
  updateTimer(timer) {
    const db = this.load();
    const i = db.timers.findIndex((t) => Number(t.id) === Number(timer.id));
    if (i < 0) return null;
    db.timers[i] = { ...db.timers[i], ...timer };
    this.save();
    return db.timers[i];
  }
  deleteTimer(id) {
    const db = this.load();
    const n = db.timers.length;
    db.timers = db.timers.filter((t) => Number(t.id) !== Number(id));
    if (db.timers.length === n) return false;
    this.save();
    return true;
  }
  nextId(list, kind = null) {
    const max = list.reduce((m, x) => Math.max(m, Number(x.id) || 0), 0);
    if (!kind) return max + 1;
    // Monotonic per table, like SQLite AUTOINCREMENT on the phone: a deleted id is never reused.
    if (!this.data) this.load();
    if (!this.data.nextIds || typeof this.data.nextIds !== 'object') this.data.nextIds = {};
    const next = Math.max(max, Number(this.data.nextIds[kind]) || 0) + 1;
    this.data.nextIds[kind] = next;
    return next;
  }
}

const TASK_STATUS = { OPEN: 'open', WORKING: 'working', DONE: 'done', FAILED: 'failed' };
const isOpen = (s) => s === TASK_STATUS.OPEN || s === TASK_STATUS.WORKING;

const STOP = new Set([
  'the', 'and', 'for', 'that', 'this', 'with', 'what', 'when', 'where', 'who', 'why', 'how',
  'are', 'was', 'were', 'you', 'your', 'his', 'her', 'have', 'has', 'had', 'did', 'does',
  'can', 'could', 'would', 'should', 'about', 'from', 'they', 'them', 'then', 'than', 'into',
  'please', 'tell', 'give', 'make', 'just', 'like', 'want', 'need', 'know', 'remember',
]);

function tokens(text) {
  return String(text || '').toLowerCase().split(/[^a-z0-9]+/).filter((w) => w.length > 1 && !STOP.has(w));
}

function rankFacts(facts, query) {
  const q = [...new Set(tokens(query))];
  if (q.length === 0) return facts;
  return [...facts].sort((a, b) => {
    const at = new Set(tokens(a.text));
    const bt = new Set(tokens(b.text));
    return q.filter((w) => bt.has(w)).length - q.filter((w) => at.has(w)).length;
  });
}

function day(at) {
  const dt = new Date(at);
  const p = (n) => String(n).padStart(2, '0');
  return `${dt.getFullYear()}-${p(dt.getMonth() + 1)}-${p(dt.getDate())}`;
}

// Same rules and limits as MemoryService in Memory.kt.
class MemoryService {
  constructor(store, { incognito = () => false, clock = () => Date.now(), botId = ROOK_ID } = {}) {
    this.store = store;
    this.incognito = incognito;
    this.clock = clock;
    this.botId = botId;
  }
  isIncognito() { return !!this.incognito(); }
  db() { return this.store.load(); }

  remember(text, source = 'chat') {
    if (this.isIncognito()) return { ok: false, message: 'Not saved: incognito mode writes nothing to memory.' };
    const clean = String(text || '').trim().replace(/\s+/g, ' ').slice(0, MemoryService.MAX_FACT_CHARS);
    if (!clean) return { ok: false, message: 'Nothing to remember: the text was empty.' };
    const db = this.db();
    const existing = db.facts.find((f) => f.botId === this.botId && String(f.text).toLowerCase() === clean.toLowerCase());
    if (existing) return { ok: true, message: 'Already remembered: ' + clean };
    db.facts.push({ id: this.store.nextId(db.facts, 'facts'), botId: this.botId, text: clean, source, learnedAt: this.clock() });
    this.store.save();
    return { ok: true, message: 'Remembered: ' + clean };
  }

  facts() {
    if (this.isIncognito()) return [];
    return this.db().facts.filter((f) => f.botId === this.botId).sort((a, b) => b.learnedAt - a.learnedAt || b.id - a.id);
  }

  recall(query) {
    if (this.isIncognito()) return [];
    const q = [...new Set(tokens(query))];
    const ranked = rankFacts(this.facts(), query);
    const hits = q.length === 0 ? ranked : ranked.filter((f) => tokens(f.text).some((w) => q.includes(w)));
    return hits.slice(0, MemoryService.RECALL_LIMIT).map((f) => f.text);
  }

  recallText(query) {
    if (this.isIncognito()) return 'Memory is off in incognito mode. Nothing is read or written.';
    const hits = this.recall(query);
    if (hits.length === 0) return 'No matching facts in memory.';
    return hits.map((h) => '- ' + h).join('\n');
  }

  deleteFact(id) {
    if (this.isIncognito()) return false;
    const db = this.db();
    db.facts = db.facts.filter((f) => f.id !== id);
    this.store.save();
    return true;
  }

  startTask(text) {
    if (this.isIncognito()) return null;
    const clean = String(text || '').trim();
    if (!clean) return null;
    const db = this.db();
    const id = this.store.nextId(db.tasks, 'tasks');
    db.tasks.push({ id, botId: this.botId, text: clean.slice(0, MemoryService.MAX_TASK_CHARS), status: TASK_STATUS.OPEN, done: '', updatedAt: this.clock() });
    this.store.save();
    return id;
  }

  touchTask(id, status, step) {
    if (id == null || this.isIncognito()) return;
    const t = this.db().tasks.find((x) => x.id === id);
    if (!t) return;
    t.status = status; t.done = String(step || '').slice(0, 300); t.updatedAt = this.clock();
    this.store.save();
  }

  finishTask(id, status, summary) {
    if (id == null || this.isIncognito()) return;
    const t = this.db().tasks.find((x) => x.id === id);
    if (!t) return;
    t.status = status; t.done = String(summary || '').slice(0, 300); t.updatedAt = this.clock();
    this.store.save();
  }

  openTasks() {
    if (this.isIncognito()) return [];
    return this.db().tasks.filter((t) => t.botId === this.botId && isOpen(t.status)).sort((a, b) => b.updatedAt - a.updatedAt || b.id - a.id);
  }

  saveMessage(role, content, at = this.clock()) {
    if (this.isIncognito()) return null;
    const db = this.db();
    const id = this.store.nextId(db.messages, 'messages');
    db.messages.push({ id, botId: this.botId, role, content: String(content || '').slice(0, MemoryService.MAX_MESSAGE_CHARS), createdAt: at });
    this.store.save();
    return id;
  }

  recentMessages(limit = 40) {
    if (this.isIncognito()) return [];
    // Sort by time so messages pulled from the phone land in the right place; id breaks ties.
    const list = this.db().messages
      .filter((m) => m.botId === this.botId)
      .sort((a, b) => (Number(a.createdAt) || 0) - (Number(b.createdAt) || 0) || a.id - b.id);
    return list.slice(-limit).map((m) => ({ role: m.role, content: m.content, createdAt: m.createdAt }));
  }

  addNote(text) {
    if (this.isIncognito()) return;
    const db = this.db();
    db.notes.push({ id: this.store.nextId(db.notes, 'notes'), text: String(text || '').slice(0, 1000), createdAt: this.clock() });
    this.store.save();
  }

  /** Saved skills for this bot. Empty in Abliterated mode. */
  listSkills() {
    if (this.isIncognito()) return [];
    return this.db().skills
      .filter((s) => (Number(s.botId) || ROOK_ID) === Number(this.botId))
      .sort((a, b) => (Number(b.updatedAt) || 0) - (Number(a.updatedAt) || 0) || Number(b.id) - Number(a.id));
  }

  /** Saves a skill to the local memory store. Abliterated writes nothing. */
  saveSkill(name, steps, { whenToUse = '' } = {}) {
    if (this.isIncognito()) return { ok: false, message: 'Not saved: Abliterated mode writes nothing to any bot\'s skills.' };
    const SkillRules = require('./skills');
    const cleanName = String(name || '').trim();
    const cleanSteps = String(steps || '').trim();
    const cleanWhen = String(whenToUse || '').trim();
    const db = this.db();
    const existing = db.skills.filter((s) => (Number(s.botId) || ROOK_ID) === Number(this.botId));
    const err = SkillRules.validate(cleanName, cleanSteps, existing);
    if (err) return { ok: false, message: 'Error: ' + err };
    const now = this.clock();
    const id = this.store.nextId(db.skills, 'skills');
    const skill = { id, botId: this.botId, name: cleanName, whenToUse: cleanWhen, steps: cleanSteps, createdAt: now, updatedAt: now };
    db.skills.push(skill);
    this.store.save();
    return { ok: true, message: `Saved skill "${cleanName}" for this bot.`, skill };
  }

  logSession() {
    if (this.isIncognito()) return;
    const msgs = this.recentMessages(1000);
    if (msgs.length === 0) return;
    const lastUser = (msgs.filter((m) => m.role === 'user').pop() || { content: '' }).content.replace(/\s+/g, ' ').slice(0, 80);
    const open = this.openTasks().length;
    this.addNote(`Session: ${msgs.length} messages, ${open} open task(s), last ask: ${lastUser}`);
  }

  // Same format as MemoryService.promptBlock.
  promptBlock(query) {
    if (this.isIncognito()) return '';
    const facts = rankFacts(this.facts(), query).slice(0, MemoryService.PROMPT_FACTS);
    const tasks = this.openTasks().slice(0, MemoryService.PROMPT_TASKS);
    if (facts.length === 0 && tasks.length === 0) return '';
    let out = '';
    if (facts.length) {
      out += 'What you remember about Corbin (most relevant first):\n';
      for (const f of facts) out += `- ${f.text} (learned ${day(f.learnedAt)}, from ${f.source})\n`;
    }
    if (tasks.length) {
      out += 'Open tasks from earlier (not finished yet):\n';
      for (const t of tasks) {
        out += `- [${t.status}] ${t.text}`;
        if (t.done && t.done.trim()) out += ` (last step: ${t.done})`;
        out += '\n';
      }
    }
    out = out.trim();
    if (out.length > MemoryService.MAX_PROMPT_CHARS) {
      const cut = out.slice(0, MemoryService.MAX_PROMPT_CHARS);
      const nl = cut.lastIndexOf('\n');
      out = (nl > 0 ? cut.slice(0, nl) : cut).trim();
    }
    return out;
  }
}

Object.assign(MemoryService, {
  PROMPT_FACTS: 15, PROMPT_TASKS: 10, RECALL_LIMIT: 5,
  MAX_FACT_CHARS: 200, MAX_TASK_CHARS: 300, MAX_MESSAGE_CHARS: 4000, MAX_PROMPT_CHARS: 2200,
});

module.exports = { SCHEMA_VERSION, ROOK_ID, ROOK_BOT, TASK_STATUS, MemoryFile, MemoryService, emptyStore, normalize, tokens, rankFacts };
