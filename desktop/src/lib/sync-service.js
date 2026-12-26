'use strict';
// Desktop sync manager: background pull/push, quiet retry, status line and "Sync now".
// No Electron imports here so the tests and the main process use the same code.

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { SyncRules, SyncStore, SyncEngine, GitHubSyncRemote, DesktopMirror } = require('./sync');

class SyncService {
  constructor({
    memoryFile,
    syncDir,
    auth,
    key,
    apiBase = 'https://api.github.com',
    incognito = () => false,
    clock = () => Date.now(),
    http = null,
    remoteFactory = null,
    onPulled = null,
    onStatus = null,
    retryMs = SyncRules.RETRY_MS,
    debounceMs = 400,
  } = {}) {
    this.memoryFile = memoryFile;
    this.syncDir = syncDir;
    this.store = new SyncStore(syncDir);
    this.mirror = new DesktopMirror(memoryFile);
    this.auth = auth;
    this.key = key || SyncRules.FALLBACK_KEY;
    this.apiBase = String(apiBase || 'https://api.github.com').replace(/\/+$/, '');
    this.incognito = incognito;
    this.clock = clock;
    this.http = http;
    this.remoteFactory = remoteFactory;
    this.onPulled = onPulled;
    this.onStatus = onStatus;
    this.retryMs = retryMs;
    this.debounceMs = debounceMs;
    this.loaded = false;
    this.deviceId = '';
    this.lastSyncAt = 0;
    this._debounceTimer = null;
    this._retryTimer = null;
    this._chain = Promise.resolve();
  }

  prefsPath() { return path.join(this.syncDir, 'prefs.json'); }

  // Only called in Normal mode with a token. Abliterated never reads or writes sync files.
  ensureLoaded() {
    if (this.loaded) return;
    this.loaded = true;
    try {
      const o = JSON.parse(fs.readFileSync(this.prefsPath(), 'utf8'));
      this.deviceId = String(o.deviceId || '');
      this.lastSyncAt = Number(o.lastSyncAt) || 0;
    } catch (e) { /* first run */ }
    if (!this.deviceId) this.deviceId = 'd' + crypto.randomBytes(5).toString('hex');
  }

  savePrefs() {
    fs.mkdirSync(this.syncDir, { recursive: true });
    const tmp = this.prefsPath() + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify({ deviceId: this.deviceId, lastSyncAt: this.lastSyncAt }), 'utf8');
    fs.renameSync(tmp, this.prefsPath());
  }

  isAbliterated() { return !!this.incognito(); }
  token() { return this.auth ? String(this.auth.token() || '') : ''; }
  login() { return this.auth ? String(this.auth.login() || '') : ''; }
  signedIn() { return !!this.token(); }

  status() {
    const abliterated = this.isAbliterated();
    const signedIn = this.signedIn();
    if (!abliterated && signedIn) this.ensureLoaded();
    const login = this.login();
    return {
      line: SyncRules.statusLine(abliterated ? 0 : this.lastSyncAt, { signedIn, login, abliterated, now: this.clock() }),
      signedIn,
      login,
      lastSyncAt: abliterated ? 0 : this.lastSyncAt,
      abliterated,
      canSync: signedIn && !abliterated,
    };
  }

  makeRemote() {
    const token = this.token();
    if (!token) return null;
    const opts = { token, login: this.login(), base: this.apiBase, http: this.http };
    if (this.remoteFactory) return this.remoteFactory(opts);
    return new GitHubSyncRemote(opts);
  }

  async runOne() {
    if (this.isAbliterated()) return { ok: false, skipped: true, error: SyncRules.SYNC_OFF_ABLITERATED };
    if (!this.signedIn()) return { ok: false, skipped: true, error: SyncRules.NOT_SIGNED_IN };
    const run = async () => {
      // Check again after waiting for the previous pass, in case the mode changed.
      if (this.isAbliterated()) return { ok: false, skipped: true, error: SyncRules.SYNC_OFF_ABLITERATED };
      if (!this.signedIn()) return { ok: false, skipped: true, error: SyncRules.NOT_SIGNED_IN };
      this.ensureLoaded();
      const remote = this.makeRemote();
      const engine = new SyncEngine(this.store, remote, this.key, {
        deviceId: this.deviceId,
        clock: this.clock,
        mirror: this.mirror,
        blocked: () => this.isAbliterated(),
      });
      let out;
      try {
        out = await engine.syncOnce();
      } catch (e) {
        out = { ok: false, error: e && e.message ? e.message : 'Sync failed.' };
      }
      if (out && out.ok) {
        this.lastSyncAt = this.clock();
        this.savePrefs();
        if (out.pulledChanges && this.onPulled) { try { this.onPulled(out); } catch (e) { /* ignore */ } }
        if (this.onStatus) { try { this.onStatus(out); } catch (e) { /* ignore */ } }
      } else if (out && !out.skipped) {
        // Quiet retry; a failed sync never shows a toast and never damages local data.
        this.scheduleRetry();
      }
      return out;
    };
    const p = this._chain.then(run, run);
    this._chain = p.catch(() => {});
    return p;
  }

  /** Runs a local store change on the same chain as sync passes, so they never overlap. */
  async applyLocal(fn) {
    const run = async () => fn(this.store);
    const p = this._chain.then(run, run);
    this._chain = p.catch(() => {});
    return p;
  }

  scheduleRetry() {
    if (this.isAbliterated() || !this.signedIn()) return;
    if (this._retryTimer) return;
    this._retryTimer = setTimeout(() => {
      this._retryTimer = null;
      this.runOne();
    }, this.retryMs);
    if (this._retryTimer.unref) this._retryTimer.unref();
  }

  /** Pull on open and on the short foreground interval. */
  async pull() {
    return this.runOne();
  }

  /** Settings "Sync now". Runs quietly off the UI path. */
  async syncNow() {
    if (this._debounceTimer) { clearTimeout(this._debounceTimer); this._debounceTimer = null; }
    return this.runOne();
  }

  /** Called after each finished Normal turn and after a saved or deleted memory/bot/skill. */
  requestSync() {
    if (this.isAbliterated() || !this.signedIn()) return;
    if (this._debounceTimer) return;
    this._debounceTimer = setTimeout(() => {
      this._debounceTimer = null;
      this.runOne();
    }, this.debounceMs);
    if (this._debounceTimer.unref) this._debounceTimer.unref();
  }

  /** Chat list for the Memory page: one row per chats record, with message count. */
  chatsSummary() {
    if (this.isAbliterated()) return [];
    const chats = this.store.read('chats').filter((r) => !r.deleted);
    const messages = this.store.read('messages').filter((r) => !r.deleted);
    const counts = new Map();
    for (const m of messages) {
      const b = Number(m.data && m.data.botId) || 1;
      counts.set(b, (counts.get(b) || 0) + 1);
    }
    return chats
      .map((r) => ({
        botId: Number(r.data && r.data.botId) || 1,
        title: String((r.data && r.data.title) || 'Chat'),
        updatedAt: Number((r.data && r.data.updatedAt) || r.updatedAt) || 0,
        messageCount: counts.get(Number(r.data && r.data.botId) || 1) || 0,
      }))
      .sort((a, b) => b.updatedAt - a.updatedAt);
  }

  /** Hand-off records stored in the existing tasks kind as reserved dlg- records. Empty in Abliterated. */
  delegationRecords() {
    if (this.isAbliterated()) return [];
    const { DelegationRules } = require('./delegation');
    return this.store.read('tasks')
      .filter((r) => !r.deleted && DelegationRules.isRecord(r.id))
      .map((r) => DelegationRules.parseRecord(r))
      .filter(Boolean)
      .sort((a, b) => a.createdAt - b.createdAt);
  }

  /** Saves a handed-out piece so the phone and laptop see it. Never writes in Abliterated mode. */
  async upsertDelegation(record) {
    if (this.isAbliterated()) return false;
    const { DelegationRules } = require('./delegation');
    if (!record || !DelegationRules.isRecord(record.id)) return false;
    await this.applyLocal((store) => {
      if (this.isAbliterated()) return;
      const rows = store.read('tasks');
      const at = Math.max(1, Number(record.updatedAt) || Date.now());
      const idx = rows.findIndex((r) => r.id === record.id);
      const next = { id: record.id, deleted: false, updatedAt: at, data: record.data || {} };
      if (idx >= 0) rows[idx] = next; else rows.push(next);
      store.write('tasks', rows);
    });
    this.requestSync();
    return true;
  }

  /** LRW workspace reserved record in tasks kind. Null in Abliterated or when absent. */
  lrwWorkspace() {
    if (this.isAbliterated()) return null;
    const row = this.store.read('tasks').find((r) => !r.deleted && r.id === 'lrw-workspace');
    if (!row || !row.data) return null;
    try {
      if (typeof row.data.workspace === 'string') return JSON.parse(row.data.workspace);
      if (row.data.workspace && typeof row.data.workspace === 'object') return row.data.workspace;
    } catch (e) { return null; }
    return null;
  }

  /** Saves the LRW workspace record so phone and desktop see the same memory. Never in Abliterated. */
  async upsertLrwWorkspace(workspace) {
    if (this.isAbliterated() || !workspace) return false;
    const json = JSON.stringify(workspace);
    const at = Math.max(1, Number(workspace.updatedAt) || Date.now());
    await this.applyLocal((store) => {
      if (this.isAbliterated()) return;
      const rows = store.read('tasks');
      const idx = rows.findIndex((r) => r.id === 'lrw-workspace');
      const next = { id: 'lrw-workspace', deleted: false, updatedAt: at, data: { workspace: json, updatedAt: at } };
      if (idx >= 0) rows[idx] = next; else rows.push(next);
      store.write('tasks', rows);
    });
    this.requestSync();
    return true;
  }

  /** Own email address record shared with the phone. Null in Abliterated or when absent. */
  ownEmailRecord() {
    if (this.isAbliterated()) return null;
    const row = this.store.read('tasks').find((r) => !r.deleted && r.id === 'settings-own-email');
    if (!row || !row.data) return null;
    const address = String(row.data.address || '').trim();
    const inboxId = String(row.data.inboxId || address || '').trim();
    if (!address) return null;
    return { address, inboxId, updatedAt: Number(row.data.updatedAt) || Number(row.updatedAt) || 0 };
  }

  /** Saves Rook's own address record so the phone and laptop share it. Never writes in Abliterated mode. */
  async upsertOwnEmailRecord({ address, inboxId, updatedAt } = {}) {
    if (this.isAbliterated()) return false;
    const cleanAddress = String(address || '').trim();
    if (!cleanAddress) return false;
    const at = Math.max(1, Number(updatedAt) || this.clock());
    const cleanInbox = String(inboxId || cleanAddress).trim();
    await this.applyLocal((store) => {
      if (this.isAbliterated()) return;
      const rows = store.read('tasks');
      const idx = rows.findIndex((r) => r.id === 'settings-own-email');
      const next = { id: 'settings-own-email', deleted: false, updatedAt: at, data: { address: cleanAddress, inboxId: cleanInbox, updatedAt: at } };
      if (idx >= 0) rows[idx] = next; else rows.push(next);
      store.write('tasks', rows);
    });
    this.requestSync();
    return true;
  }

  /** Per-bot Library items from the local memory copy (synced with the phone as kind "library"). */
  libraryItems() {
    if (this.isAbliterated()) return [];
    const db = this.mirror.memory.load();
    const list = Array.isArray(db.library) ? db.library : [];
    return list.map((x) => ({
      id: String(x.id), botId: Number(x.botId) || 1, kind: String(x.kind || 'file'), title: String(x.title || ''),
      ref: String(x.ref || ''), preview: String(x.preview || ''), createdAt: Number(x.createdAt) || 0,
      pinned: !!x.pinned, updatedAt: Number(x.updatedAt) || 0,
    })).filter((x) => x.title);
  }

  /** Records one Library item locally. Sync export pushes it as a normal "library" record. Never in Abliterated. */
  async recordLibraryItem({ botId = 1, kind = 'file', title, ref = '', preview = '', createdAt, pinned = false } = {}) {
    if (this.isAbliterated()) return null;
    const cleanTitle = String(title || '').trim();
    if (!cleanTitle) return null;
    const at = Math.max(1, Number(createdAt) || this.clock());
    let saved = null;
    await this.applyLocal(() => {
      if (this.isAbliterated()) return;
      const db = this.mirror.memory.load();
      if (!Array.isArray(db.library)) db.library = [];
      const id = this.mirror.memory.nextId(db.library, 'library');
      saved = { id: String(id), botId: Number(botId) || 1, kind: String(kind || 'file'), title: cleanTitle, ref: String(ref || ''), preview: String(preview || ''), createdAt: at, pinned: !!pinned, updatedAt: at };
      db.library.push({ id, ...saved });
      this.mirror.memory.save();
    });
    this.requestSync();
    return saved;
  }

  async libraryPin(id, pinned) {
    if (this.isAbliterated()) return { ok: false, error: 'Library is off in Abliterated mode.' };
    let found = false;
    await this.applyLocal(() => {
      if (this.isAbliterated()) return;
      const db = this.mirror.memory.load();
      const item = (db.library || []).find((x) => String(x.id) === String(id));
      if (!item) return;
      item.pinned = !!pinned; item.updatedAt = this.clock();
      this.mirror.memory.save();
      found = true;
    });
    if (found) this.requestSync();
    return found ? { ok: true } : { ok: false, error: 'That Library item was not found.' };
  }

  async libraryRename(id, title) {
    if (this.isAbliterated()) return { ok: false, error: 'Library is off in Abliterated mode.' };
    const clean = String(title || '').trim();
    if (!clean) return { ok: false, error: 'Type a title.' };
    let found = false;
    await this.applyLocal(() => {
      if (this.isAbliterated()) return;
      const db = this.mirror.memory.load();
      const item = (db.library || []).find((x) => String(x.id) === String(id));
      if (!item) return;
      item.title = clean; item.updatedAt = this.clock();
      this.mirror.memory.save();
      found = true;
    });
    if (found) this.requestSync();
    return found ? { ok: true } : { ok: false, error: 'That Library item was not found.' };
  }

  async libraryDelete(id) {
    if (this.isAbliterated()) return { ok: false, error: 'Library is off in Abliterated mode.' };
    let found = false;
    await this.applyLocal(() => {
      if (this.isAbliterated()) return;
      const db = this.mirror.memory.load();
      const list = Array.isArray(db.library) ? db.library : [];
      const next = list.filter((x) => String(x.id) !== String(id));
      if (next.length !== list.length) { db.library = next; this.mirror.memory.save(); found = true; }
    });
    if (found) this.requestSync();
    return found ? { ok: true } : { ok: false, error: 'That Library item was not found.' };
  }

  stop() {
    if (this._debounceTimer) { clearTimeout(this._debounceTimer); this._debounceTimer = null; }
    if (this._retryTimer) { clearTimeout(this._retryTimer); this._retryTimer = null; }
  }
}

module.exports = { SyncService };
