'use strict';
// Rook agent delegation: one bot hands a piece of the job to another bot.
// Pure rules plus a session that caps active pieces, blocks loops, enforces depth and timeout,
// and joins results. The sync record lives in the existing tasks kind as a reserved `dlg-` record.

const crypto = require('crypto');

const RECORD_PREFIX = 'dlg-';
const ACTIVE_LIMIT = 3;
const MAX_DEPTH = 2;
const PIECE_TIMEOUT_MS = 60000;
const JOIN_TIMEOUT_MS = 65000;
const MAX_TASK_CHARS = 2000;
const MAX_TEXT_CHARS = 6000;
const MAX_RESULT_CHARS = 4000;
const MAX_FILES = 8;

function oneLine(s, max = 80) {
  const clean = String(s == null ? '' : s).replace(/\s+/g, ' ').trim();
  return clean.length > max ? clean.slice(0, max - 1).trimEnd() + '…' : clean;
}

function listOf(value) {
  if (Array.isArray(value)) return value.map(v => String(v == null ? '' : v).trim()).filter(Boolean);
  if (typeof value === 'string' && value.trim()) return value.split(',').map(v => v.trim()).filter(Boolean);
  return [];
}

const DelegationRules = {
  RECORD_PREFIX, ACTIVE_LIMIT, MAX_DEPTH, PIECE_TIMEOUT_MS, JOIN_TIMEOUT_MS,
  MAX_TASK_CHARS, MAX_TEXT_CHARS, MAX_RESULT_CHARS, MAX_FILES, oneLine, listOf,

  isRecord(id) {
    return typeof id === 'string' && id.startsWith(RECORD_PREFIX);
  },

  recordId(pieceId) {
    return RECORD_PREFIX + String(pieceId);
  },

  pieceIdFromRecord(id) {
    const s = String(id || '');
    return s.startsWith(RECORD_PREFIX) ? s.slice(RECORD_PREFIX.length) : s;
  },

  /** Finds an active (not archived) bot by id or name. Never returns the caller itself. */
  resolveBot(bots, wanted, callerBotId = null) {
    const raw = String(wanted == null ? '' : wanted).trim().replace(/^@/, '');
    if (!raw) return null;
    const list = Array.isArray(bots) ? bots : [];
    const lower = raw.toLowerCase();
    let found = list.find(b => String(b.id) === raw);
    if (!found) found = list.find(b => String(b.name || '').trim().toLowerCase() === lower);
    if (!found || found.archived) return null;
    if (callerBotId != null && Number(found.id) === Number(callerBotId)) return null;
    return found;
  },

  /** Plain task message handed to the target's own chat. Only the task, supplied text and file names cross. */
  contextMessage(callerName, task, text, files) {
    const lines = [`Task from ${callerName || 'another bot'}:`, String(task || '').trim()];
    const body = String(text == null ? '' : text).trim();
    if (body) lines.push('', 'Text you were given:', body.length > MAX_TEXT_CHARS ? body.slice(0, MAX_TEXT_CHARS) + '\n…' : body);
    const names = listOf(files).slice(0, MAX_FILES);
    if (names.length) lines.push('', 'Files in Rook\'s folder you were given: ' + names.join(', ') + ' (use read_file or your file tools).');
    lines.push('', 'Complete this piece with your own tools and reply with the result as plain text. You see only your own memory, not the caller\'s chat.');
    return lines.join('\n');
  },

  /** Checks one hand-off request. Returns { ok: true, target, task, text, files } or { ok: false, error }. */
  validate({ bots, callerBotId, targetWanted, task, text, files, depth = 0, lineage = [], activeCount = 0, isNormal = true, isIncognito = false }) {
    if (!isNormal || isIncognito) return { ok: false, error: 'Error: delegation is off in Abliterated mode. Nothing was handed out.' };
    if (activeCount >= ACTIVE_LIMIT) {
      return { ok: false, error: `Error: hand-off cap reached (${ACTIVE_LIMIT} pieces at once). Join existing pieces with join_delegations before handing out more.` };
    }
    if (Number(depth) >= MAX_DEPTH) {
      return { ok: false, error: `Error: depth limit reached (max ${MAX_DEPTH}). This bot was handed a piece and cannot hand it onward again.` };
    }
    const cleanTask = String(task == null ? '' : task).replace(/\s+/g, ' ').trim();
    if (!cleanTask) return { ok: false, error: 'Error: a hand-off needs a plain task.' };
    if (cleanTask.length > MAX_TASK_CHARS) return { ok: false, error: `Error: the task is too long (max ${MAX_TASK_CHARS} characters).` };
    const rawTarget = String(targetWanted == null ? '' : targetWanted).trim();
    if (!rawTarget) return { ok: false, error: 'Error: a hand-off needs a bot name or id.' };
    const list = Array.isArray(bots) ? bots : [];
    const byId = list.find(b => String(b.id) === rawTarget);
    const byName = list.find(b => String(b.name || '').trim().toLowerCase() === rawTarget.replace(/^@/, '').toLowerCase());
    const candidate = byId || byName;
    if (!candidate || candidate.archived) {
      return { ok: false, error: `Error: no active bot named "${oneLine(rawTarget, 40)}". Ask Corbin to check Bots, or pick another bot.` };
    }
    if (callerBotId != null && Number(candidate.id) === Number(callerBotId)) {
      return { ok: false, error: `Error: ${candidate.name} cannot hand a piece to itself. Pick another bot.` };
    }
    const lineageIds = (Array.isArray(lineage) ? lineage : []).map(Number).filter(Number.isFinite);
    if (lineageIds.includes(Number(candidate.id))) {
      return { ok: false, error: `Error: loop refused. ${candidate.name} already has this piece in its chain. Pick another bot.` };
    }
    return { ok: true, target: candidate, task: cleanTask, text: String(text == null ? '' : text), files: listOf(files).slice(0, MAX_FILES) };
  },

  /** Builds the reserved tasks record for a hand-off. */
  makeRecord(piece) {
    return {
      id: RECORD_PREFIX + piece.pieceId,
      deleted: false,
      updatedAt: piece.updatedAt || piece.createdAt,
      data: {
        type: 'delegation',
        pieceId: piece.pieceId,
        callerBotId: Number(piece.callerBotId),
        callerName: piece.callerName,
        targetBotId: Number(piece.targetBotId),
        targetName: piece.targetName,
        task: piece.task,
        text: piece.text || '',
        files: Array.isArray(piece.files) ? piece.files : [],
        status: piece.status,
        result: piece.result || '',
        error: piece.error || '',
        depth: Number(piece.depth),
        parentId: piece.parentId || '',
        lineage: Array.isArray(piece.lineage) ? piece.lineage : [],
        createdAt: piece.createdAt,
        updatedAt: piece.updatedAt || piece.createdAt,
        finishedAt: piece.finishedAt || 0,
      },
    };
  },

  /** Reads a sync record back into plain fields. */
  parseRecord(record) {
    if (!record || !DelegationRules.isRecord(record.id)) return null;
    const d = record.data || {};
    if (d.type && d.type !== 'delegation') return null;
    return {
      recordId: record.id,
      pieceId: String(d.pieceId || DelegationRules.pieceIdFromRecord(record.id)),
      callerBotId: Number(d.callerBotId || 0),
      callerName: String(d.callerName || ''),
      targetBotId: Number(d.targetBotId || 0),
      targetName: String(d.targetName || 'bot'),
      task: String(d.task || ''),
      text: String(d.text || ''),
      files: Array.isArray(d.files) ? d.files.map(String) : [],
      status: String(d.status || 'running'),
      result: String(d.result || ''),
      error: String(d.error || ''),
      depth: Number(d.depth || 0),
      parentId: String(d.parentId || ''),
      lineage: Array.isArray(d.lineage) ? d.lineage.map(Number).filter(Number.isFinite) : [],
      createdAt: Number(d.createdAt || record.updatedAt || 0),
      updatedAt: Number(d.updatedAt || record.updatedAt || 0),
      finishedAt: Number(d.finishedAt || 0),
    };
  },

  /** Small chat line: which bot took which piece and its state. */
  handoffLine(rec) {
    const r = rec && rec.data ? DelegationRules.parseRecord(rec) || rec : (rec || {});
    const target = r.targetName || 'bot';
    const task = oneLine(r.task || '', 70);
    const status = String(r.status || 'running');
    const suffix = status === 'running' ? '' : status === 'done' ? ' · done' : status === 'timeout' ? ' · timed out' : status === 'cancelled' ? ' · stopped' : ' · failed';
    return `→ ${target} took: ${task}${suffix}`;
  },

  /** Joined result text the caller can keep working on. */
  joinText(pieces) {
    const list = Array.isArray(pieces) ? pieces : [];
    if (!list.length) return 'No hand-offs to join.';
    const done = list.filter(p => p.status && p.status !== 'running');
    const running = list.filter(p => !p.status || p.status === 'running');
    const lines = [];
    if (done.length) {
      lines.push(`Joined ${done.length} hand-off result${done.length === 1 ? '' : 's'}:`);
      done.forEach((p, i) => {
        lines.push(`[${i + 1}] ${p.targetName || 'bot'} — ${p.status} — piece: ${oneLine(p.task || '', 70)}`);
        if (p.status === 'done') lines.push(String(p.result || '').trim() || '(no result text)');
        else if (p.status === 'timeout') lines.push(String(p.result || `Timed out after ${Math.round((p.timeoutMs || PIECE_TIMEOUT_MS) / 1000)} s.`));
        else lines.push(String(p.result || p.error || 'The hand-off did not finish.'));
        lines.push('');
      });
      while (lines.length && lines[lines.length - 1] === '') lines.pop();
    }
    if (running.length) {
      if (lines.length) lines.push('');
      for (const p of running) lines.push(`Hand-off to ${p.targetName || 'bot'} (piece ${p.pieceId}) is still running. Call join_delegations again to collect it.`);
    }
    return lines.join('\n');
  },
};

class DelegationSession {
  constructor(opts = {}) {
    this.getBots = typeof opts.bots === 'function' ? opts.bots : () => (Array.isArray(opts.bots) ? opts.bots : []);
    this.runPiece = opts.runPiece || (async () => { throw new Error('No runner for handed-out pieces.'); });
    this.publish = opts.publish || (() => {});
    this.onChange = opts.onChange || (() => {});
    this.isNormal = opts.isNormal || (() => true);
    this.isIncognito = opts.isIncognito || (() => false);
    this.timeoutMs = Number(opts.timeoutMs || PIECE_TIMEOUT_MS);
    this.joinTimeoutMs = Number(opts.joinTimeoutMs || JOIN_TIMEOUT_MS);
    this.clock = opts.clock || (() => Date.now());
    this.newId = opts.newId || (() => `${this.clock()}-${crypto.randomBytes(3).toString('hex')}`);
    this.active = new Map();
    this.closed = false;
  }

  activeCount() { return this.active.size; }

  async delegate(args = {}) {
    if (this.closed) return 'Error: this turn is finished; nothing was handed out.';
    const now = this.clock();
    const check = DelegationRules.validate({
      bots: this.getBots(),
      callerBotId: args.callerBotId,
      targetWanted: args.target,
      task: args.task,
      text: args.text,
      files: args.files,
      depth: args.depth,
      lineage: args.lineage,
      activeCount: this.active.size,
      isNormal: this.isNormal(),
      isIncognito: this.isIncognito(),
    });
    if (!check.ok) return check.error;

    const pieceId = String(this.newId());
    const lineage = Array.from(new Set([...(Array.isArray(args.lineage) ? args.lineage : []).map(Number).filter(Number.isFinite), Number(args.callerBotId), Number(check.target.id)]));
    const piece = {
      pieceId,
      callerBotId: Number(args.callerBotId),
      callerName: String(args.callerName || 'another bot'),
      targetBotId: Number(check.target.id),
      targetName: String(check.target.name || 'bot'),
      task: check.task,
      text: check.text,
      files: check.files,
      status: 'running',
      result: '',
      error: '',
      depth: Number(args.depth || 0) + 1,
      parentId: String(args.parentId || ''),
      lineage,
      createdAt: now,
      updatedAt: now,
      finishedAt: 0,
      timeoutMs: this.timeoutMs,
      controller: new AbortController(),
      timedOut: false,
      cancelled: false,
      resolveDone: null,
    };
    piece.done = new Promise(resolve => { piece.resolveDone = resolve; });
    this.active.set(pieceId, piece);
    await this._publish(piece);
    const runPromise = this._run(piece);
    piece.runPromise = runPromise;
    if (args.wait === false) {
      return `Started hand-off to ${piece.targetName} (piece ${pieceId}) on: ${DelegationRules.oneLine(piece.task, 80)}\nUse join_delegations to collect its result.`;
    }
    await this._wait([piece], this.joinTimeoutMs);
    return this._finishJoin([piece]);
  }

  async _run(piece) {
    let timer = null;
    try {
      const timeoutPromise = new Promise(resolve => {
        timer = setTimeout(() => {
          piece.timedOut = true;
          try { piece.controller.abort(); } catch (_) { }
          resolve({ __timeout: true });
        }, this.timeoutMs);
        if (timer.unref) timer.unref();
      });
      const run = Promise.resolve().then(() => this.runPiece(piece, piece.depth, piece.lineage, piece.controller.signal));
      const out = await Promise.race([run, timeoutPromise]);
      if (piece.timedOut || (out && out.__timeout)) {
        piece.status = 'timeout';
        piece.result = `Timed out after ${Math.round(this.timeoutMs / 1000) || 1} s.`;
        piece.error = 'timeout';
      } else if (piece.cancelled) {
        piece.status = 'cancelled';
        piece.result = 'The hand-off was stopped before it finished.';
      } else {
        const text = String(out == null ? '' : out).trim();
        if (!text || /^I stopped after\b/i.test(text) || /^Error:/.test(text)) {
          piece.status = 'failed';
          piece.result = text || 'The target bot returned no result.';
          piece.error = text || 'empty result';
        } else {
          piece.status = 'done';
          piece.result = text.length > MAX_RESULT_CHARS ? text.slice(0, MAX_RESULT_CHARS) + '\n…' : text;
        }
      }
    } catch (e) {
      if (piece.timedOut) {
        piece.status = 'timeout';
        piece.result = `Timed out after ${Math.round(this.timeoutMs / 1000) || 1} s.`;
        piece.error = 'timeout';
      } else if (piece.cancelled || (e && (e.name === 'AbortError' || e.code === 'ABORT_ERR'))) {
        piece.status = 'cancelled';
        piece.result = 'The hand-off was stopped before it finished.';
        piece.error = 'cancelled';
      } else {
        piece.status = 'failed';
        piece.error = String((e && e.message) || e);
        piece.result = `The handed-out piece failed: ${piece.error}`;
      }
    } finally {
      if (timer) clearTimeout(timer);
      piece.finishedAt = this.clock();
      piece.updatedAt = piece.finishedAt;
      try { await this._publish(piece); } catch (_) { }
      if (piece.resolveDone) piece.resolveDone(piece);
    }
    return piece;
  }

  async _publish(piece) {
    if (!this._allowed()) return;
    const record = DelegationRules.makeRecord(piece);
    try { await this.publish(record, piece); } catch (_) { }
    try { this.onChange(record, piece); } catch (_) { }
  }

  _allowed() {
    return !this.isIncognito() && !!this.isNormal();
  }

  async _wait(pieces, waitMs) {
    if (!pieces.length) return false;
    const ms = Math.max(0, Math.min(120000, Number.isFinite(Number(waitMs)) ? Number(waitMs) : this.joinTimeoutMs));
    let timer = null;
    const waitAll = Promise.all(pieces.map(p => p.done));
    const timeout = new Promise(resolve => {
      timer = setTimeout(() => resolve('wait-timeout'), ms);
      if (timer.unref) timer.unref();
    });
    const result = await Promise.race([waitAll, timeout]);
    if (timer) clearTimeout(timer);
    return result !== 'wait-timeout';
  }

  _finishJoin(pieces) {
    const settled = pieces.filter(p => p.status && p.status !== 'running');
    for (const p of settled) this.active.delete(p.pieceId);
    return DelegationRules.joinText(pieces.map(p => ({
      pieceId: p.pieceId, targetName: p.targetName, task: p.task, status: p.status,
      result: p.result, error: p.error, timeoutMs: p.timeoutMs,
    })));
  }

  async join(args = {}) {
    if (!this._allowed()) return 'Error: delegation is off in Abliterated mode. Nothing was joined.';
    const wanted = DelegationRules.listOf(args.ids);
    let pieces;
    if (wanted.length) {
      pieces = [];
      for (const id of wanted) {
        const pid = DelegationRules.pieceIdFromRecord(id);
        const p = this.active.get(pid);
        if (p) pieces.push(p);
      }
      if (!pieces.length) return 'No matching hand-offs are waiting to be joined.';
    } else {
      pieces = Array.from(this.active.values());
    }
    if (!pieces.length) return 'No hand-offs to join.';
    const waitMs = args.waitMs == null ? this.joinTimeoutMs : Number(args.waitMs);
    await this._wait(pieces, waitMs);
    return this._finishJoin(pieces);
  }

  async shutdown() {
    this.closed = true;
    for (const p of this.active.values()) {
      p.cancelled = true;
      try { p.controller.abort(); } catch (_) { }
    }
    for (const p of this.active.values()) {
      if (p.resolveDone) p.resolveDone(p);
    }
    this.active.clear();
  }
}

module.exports = { DelegationRules, DelegationSession, RECORD_PREFIX, ACTIVE_LIMIT, MAX_DEPTH, PIECE_TIMEOUT_MS, JOIN_TIMEOUT_MS };
