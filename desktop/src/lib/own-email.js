'use strict';
// Piece 33: Rook's own AgentMail inbox and address on desktop.
// Uses the existing baked AGENTMAIL_API_KEY only. The key is never logged or written to files.
// Rook creates one inbox with a stable client_id and reuses it on every start, reinstall and sync.

const fs = require('node:fs');
const path = require('node:path');

const CLIENT_ID = 'rook-own-inbox-v1';
const PREFERRED_USERNAME = 'rook';
const DISPLAY_NAME = 'Rook';
const SEND_LIMIT_PER_HOUR = 5;
const UNAVAILABLE = 'Email is not available right now';
const ABL_OFF = 'Email: off';
const API = 'https://api.agentmail.to/v0';
const THIS_GOES_OUT = 'This email goes out as Corbin, from Rook\'s own address.';

function clean(v, max = 2000) {
  return String(v == null ? '' : v).replace(/\r\n/g, '\n').trim().slice(0, max);
}

function parseJson(text) {
  try { return text ? JSON.parse(text) : null; } catch (e) { return null; }
}

function extractSender(value) {
  if (typeof value === 'string') return value.trim();
  if (Array.isArray(value)) return value.map(extractSender).filter(Boolean).join(', ');
  if (value && typeof value === 'object') {
    if (value.email) return value.name ? `${value.name} <${value.email}>` : String(value.email);
    if (value.address) return String(value.address);
  }
  return '';
}

function plainText(m) {
  if (!m || typeof m !== 'object') return '';
  const raw = m.extracted_text != null && String(m.extracted_text).trim()
    ? m.extracted_text
    : (m.text != null && String(m.text).trim() ? m.text : (m.preview != null ? m.preview : ''));
  return String(raw == null ? '' : raw).replace(/\r\n/g, '\n').trim();
}

function ownFromInboxList(body) {
  const list = Array.isArray(body) ? body : (body && Array.isArray(body.inboxes) ? body.inboxes : []);
  for (const own of list) {
    if (!own || typeof own !== 'object') continue;
    // AgentMail's list can omit client_id; a missing client_id is matched by the exact display name "Rook".
    const cid = String(own.client_id || '').trim();
    const mine = cid ? cid === CLIENT_ID : String(own.display_name || '').trim() === DISPLAY_NAME;
    if (!mine) continue;
    const inboxId = String(own.inbox_id || own.id || own.email || '').trim();
    const address = String(own.email || own.inbox_id || own.id || '').trim();
    if (!inboxId || !address) continue;
    return { inboxId, address };
  }
  return null;
}

function createBodies() {
  return [
    { username: PREFERRED_USERNAME, display_name: DISPLAY_NAME, client_id: CLIENT_ID },
    { display_name: DISPLAY_NAME, client_id: CLIENT_ID },
  ];
}

function approvalDetail(from, to, subject, text) {
  return `From: ${from || '(no address yet)'}\nTo: ${to}\nSubject: ${subject}\n\n${text}\n\n${THIS_GOES_OUT}`;
}

function sendLimitMessage(limit = SEND_LIMIT_PER_HOUR) {
  return `Email send limit reached: ${limit} emails per hour. Try again later. The draft is saved.`;
}

class OwnEmailService {
  constructor({
    key = '',
    filePath = '',
    fetchImpl = null,
    clock = () => Date.now(),
    incognito = () => false,
    syncService = null,
    timeoutMs = 25000,
  } = {}) {
    this.key = String(key || '').trim();
    this.filePath = filePath;
    this.fetchImpl = fetchImpl;
    this.clock = clock;
    this.incognito = incognito;
    this.syncService = syncService;
    this.timeoutMs = timeoutMs;
    this.memory = { address: '', inboxId: '', updatedAt: 0, sendTimes: [], drafts: [] };
  }

  isOff() { return !!this.incognito(); }

  load() {
    if (this.isOff()) return { address: '', inboxId: '', updatedAt: 0, sendTimes: [], drafts: [] };
    try {
      if (!this.filePath) return { ...this.memory, sendTimes: [...this.memory.sendTimes], drafts: [...this.memory.drafts] };
      const j = JSON.parse(fs.readFileSync(this.filePath, 'utf8'));
      return {
        address: String(j && j.address || '').trim(),
        inboxId: String(j && j.inboxId || '').trim(),
        updatedAt: Number(j && j.updatedAt) || 0,
        sendTimes: Array.isArray(j && j.sendTimes) ? j.sendTimes.map(Number).filter((n) => Number.isFinite(n)) : [],
        drafts: Array.isArray(j && j.drafts) ? j.drafts : [],
      };
    } catch (e) {
      return { address: '', inboxId: '', updatedAt: 0, sendTimes: [], drafts: [] };
    }
  }

  save(data) {
    if (this.isOff()) return;
    const out = {
      address: String(data.address || '').trim(),
      inboxId: String(data.inboxId || '').trim(),
      updatedAt: Number(data.updatedAt) || 0,
      sendTimes: (Array.isArray(data.sendTimes) ? data.sendTimes : []).map(Number).filter((n) => Number.isFinite(n)),
      drafts: Array.isArray(data.drafts) ? data.drafts : [],
    };
    if (!this.filePath) { this.memory = out; return; }
    try {
      fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
      const tmp = this.filePath + '.tmp';
      fs.writeFileSync(tmp, JSON.stringify(out, null, 2), 'utf8');
      fs.renameSync(tmp, this.filePath);
    } catch (e) { /* a local save failure never breaks the chat */ }
  }

  getInfo() {
    if (this.isOff()) return { ok: true, off: true, address: '', line: ABL_OFF };
    const d = this.load();
    return { ok: true, off: false, address: d.address, line: d.address || UNAVAILABLE };
  }

  /** Uses a newer phone-synced address when this laptop has none or the record is newer. */
  async acceptSyncedRecord(record) {
    if (this.isOff() || !record || !record.address) return false;
    const d = this.load();
    const remoteAt = Number(record.updatedAt) || 0;
    if (d.address && remoteAt <= d.updatedAt) return false;
    d.address = String(record.address || '').trim();
    d.inboxId = String(record.inboxId || record.address || '').trim();
    d.updatedAt = Math.max(remoteAt, this.clock());
    this.save(d);
    return true;
  }

  async fetchJson(url, options) {
    const fn = this.fetchImpl || fetch;
    const opts = { ...options, headers: { ...(options && options.headers), Accept: 'application/json' }, signal: AbortSignal.timeout(this.timeoutMs) };
    let res;
    try { res = await fn(url, opts); } catch (e) { return { ok: false, status: 0, data: null }; }
    let text = '';
    try { text = await res.text(); } catch (e) { text = ''; }
    return { ok: !!res.ok, status: Number(res.status) || 0, data: parseJson(text) };
  }

  headers() {
    return { Authorization: `Bearer ${this.key}`, 'Content-Type': 'application/json' };
  }

  unavailable() {
    return { ok: false, error: UNAVAILABLE, line: UNAVAILABLE };
  }

  async remember(own) {
    const prev = this.load();
    const d = { ...prev, address: own.address, inboxId: own.inboxId, updatedAt: this.clock() };
    this.save(d);
    if (this.syncService && typeof this.syncService.upsertOwnEmailRecord === 'function') {
      try { await this.syncService.upsertOwnEmailRecord(d); } catch (e) { /* sync failure never blocks email */ }
    }
    return d;
  }

  async ensureInbox() {
    if (this.isOff()) return { ok: false, off: true, error: ABL_OFF };
    const local = this.load();
    if (local.address && local.inboxId) return { ok: true, address: local.address, inboxId: local.inboxId };
    if (!this.key) return this.unavailable();
    const list = await this.fetchJson(`${API}/inboxes`, { method: 'GET', headers: this.headers() });
    if (!list.ok) return this.unavailable();
    const existing = ownFromInboxList(list.data);
    if (existing) {
      await this.remember(existing);
      return { ok: true, ...existing };
    }
    const bodies = createBodies();
    for (let i = 0; i < bodies.length; i++) {
      const res = await this.fetchJson(`${API}/inboxes`, { method: 'POST', headers: this.headers(), body: JSON.stringify(bodies[i]) });
      if (res.ok && res.data) {
        const inboxId = String(res.data.inbox_id || res.data.id || res.data.email || '').trim();
        const address = String(res.data.email || res.data.inbox_id || res.data.id || '').trim();
        if (inboxId && address) {
          await this.remember({ inboxId, address });
          return { ok: true, inboxId, address };
        }
        return this.unavailable();
      }
      if (i === 0 && ![400, 403, 409, 422].includes(res.status)) return this.unavailable();
    }
    return this.unavailable();
  }

  async withInbox(pathname, method, body, timeoutMs) {
    if (this.isOff()) return { ok: false, off: true, error: ABL_OFF };
    const own = await this.ensureInbox();
    if (!own.ok) return own;
    const url = `${API}/inboxes/${encodeURIComponent(own.inboxId)}${pathname}`;
    const options = { method, headers: this.headers() };
    if (body !== undefined) options.body = JSON.stringify(body);
    const res = await this.fetchJson(url, options);
    if (!res.ok) return this.unavailable();
    return { ok: true, data: res.data || {}, inbox: own };
  }

  async listMessages(limit = 10, opts = {}) {
    if (this.isOff()) return { ok: false, off: true, error: ABL_OFF };
    const own = await this.ensureInbox();
    if (!own.ok) return own;
    const n = Math.max(1, Math.min(25, Number(limit) || 10));
    const res = await this.fetchJson(`${API}/inboxes/${encodeURIComponent(own.inboxId)}/messages?limit=${n}${opts.includeSpam ? '&include_spam=true' : ''}`, { method: 'GET', headers: this.headers() });
    if (!res.ok) return this.unavailable();
    const arr = Array.isArray(res.data) ? res.data : (res.data && Array.isArray(res.data.messages) ? res.data.messages : []);
    const messages = arr.map((m) => ({
      id: String(m.message_id || m.id || '').trim(),
      from: extractSender(m.from || m.from_),
      subject: String(m.subject || '').trim() || '(no subject)',
      timestamp: String(m.timestamp || m.created_at || m.updated_at || ''),
      preview: clean(m.preview || m.snippet || '', 240),
      labels: Array.isArray(m.labels) ? m.labels : [],
      unread: Array.isArray(m.labels) ? m.labels.includes('unread') : false,
    })).filter((m) => m.id);
    return { ok: true, address: own.address, messages };
  }

  async readMessage(id) {
    if (this.isOff()) return { ok: false, off: true, error: ABL_OFF };
    const mid = String(id || '').trim();
    if (!mid) return { ok: false, error: 'No message id.' };
    const own = await this.ensureInbox();
    if (!own.ok) return own;
    const res = await this.fetchJson(`${API}/inboxes/${encodeURIComponent(own.inboxId)}/messages/${encodeURIComponent(mid)}`, { method: 'GET', headers: this.headers() });
    if (!res.ok) return this.unavailable();
    const m = res.data || {};
    return {
      ok: true,
      message: {
        id: String(m.message_id || m.id || mid),
        from: extractSender(m.from || m.from_),
        to: extractSender(m.to),
        subject: String(m.subject || '').trim() || '(no subject)',
        timestamp: String(m.timestamp || m.created_at || ''),
        plain: plainText(m),
        labels: Array.isArray(m.labels) ? m.labels : [],
      },
    };
  }

  async markRead(id) {
    if (this.isOff()) return { ok: false, off: true, error: ABL_OFF };
    return this.withInbox(`/messages/${encodeURIComponent(String(id || '').trim())}`, 'PATCH', { add_labels: ['read'], remove_labels: ['unread'] });
  }

  async deleteMessage(id) {
    if (this.isOff()) return { ok: false, off: true, error: ABL_OFF };
    return this.withInbox(`/messages/${encodeURIComponent(String(id || '').trim())}`, 'DELETE');
  }

  async createDraft(to, subject, text) {
    if (this.isOff()) return { ok: false, off: true, error: ABL_OFF };
    const body = { subject, text };
    if (to) body.to = [to];
    const out = await this.withInbox('/drafts', 'POST', body);
    if (!out.ok) {
      this.keepDraft(to, subject, text);
      return this.unavailable();
    }
    return { ok: true, draftId: String(out.data.draft_id || out.data.id || ''), inbox: out.inbox };
  }

  keepDraft(to, subject, text) {
    if (this.isOff()) return;
    const d = this.load();
    const exists = d.drafts.some((x) => x.to === to && x.subject === subject && x.text === text);
    if (!exists) {
      d.drafts.push({ id: `local-${this.clock()}`, to, subject, text, savedAt: this.clock() });
      d.drafts = d.drafts.slice(-20);
      this.save(d);
    }
  }

  sendLimitError() {
    const d = this.load();
    const now = this.clock();
    const recent = d.sendTimes.filter((t) => now - t < 3600000);
    if (recent.length >= SEND_LIMIT_PER_HOUR) return sendLimitMessage();
    return '';
  }

  async sendEmail(to, subject, text) {
    if (this.isOff()) return { ok: false, off: true, error: ABL_OFF };
    const own = await this.ensureInbox();
    if (!own.ok) {
      this.keepDraft(to, subject, text);
      return this.unavailable();
    }
    const limit = this.sendLimitError();
    if (limit) {
      this.keepDraft(to, subject, text);
      return { ok: false, limit: true, error: limit };
    }
    const res = await this.fetchJson(`${API}/inboxes/${encodeURIComponent(own.inboxId)}/messages/send`, {
      method: 'POST', headers: this.headers(), body: JSON.stringify({ to: [to], subject, text }),
    });
    if (!res.ok) {
      this.keepDraft(to, subject, text);
      return { ok: false, error: `${UNAVAILABLE}. The draft is saved.` };
    }
    const d = this.load();
    const now = this.clock();
    d.sendTimes = d.sendTimes.filter((t) => now - t < 3600000).concat([now]);
    d.drafts = d.drafts.filter((x) => !(x.to === to && x.subject === subject && x.text === text));
    this.save(d);
    return { ok: true, address: own.address, messageId: String(res.data && (res.data.message_id || res.data.id) || ''), data: res.data || {} };
  }
}

module.exports = {
  CLIENT_ID, PREFERRED_USERNAME, DISPLAY_NAME, SEND_LIMIT_PER_HOUR, UNAVAILABLE, ABL_OFF, THIS_GOES_OUT,
  OwnEmailService, extractSender, plainText, ownFromInboxList, createBodies, approvalDetail, sendLimitMessage,
};
