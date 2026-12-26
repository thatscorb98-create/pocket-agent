'use strict';
// Piece 30: external triggers for Rook desktop.
// GitHub repository events and a private webhook link can start a saved instruction or any workflow.
// Pure rules plus a dependency-injectable service. Abliterated mode never reads or writes state.

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const ABL_REFUSAL = 'Abliterated mode: triggers are off. Nothing is read or written.';
const GITHUB_EVENTS = [
  { id: 'issue_opened', label: 'Issue opened' },
  { id: 'pr_opened', label: 'Pull request opened' },
  { id: 'push', label: 'Commit lands on a branch' },
];
const NTFY_BASE = 'https://ntfy.sh';
const EVENT_HISTORY = 20;
const GITHUB_POLL_MS = 20000;
const WEBHOOK_BASE = 'https://ntfy.sh';

function oneLine(s, max = 160) {
  const clean = String(s == null ? '' : s).replace(/\s+/g, ' ').trim();
  return clean.length > max ? clean.slice(0, max - 1).trimEnd() + '…' : clean;
}

function eventLabel(id) {
  const e = GITHUB_EVENTS.find((x) => x.id === id);
  return e ? e.label : id;
}

function newWebhookToken(random = crypto.randomBytes) {
  return 'rook-' + Buffer.from(random(12)).toString('hex');
}

function webhookLink(token) { return WEBHOOK_BASE + '/' + token; }

function splitRepo(ownerRepo) {
  const s = String(ownerRepo || '').trim().replace(/^https?:\/\/github\.com\//i, '').replace(/\.git$/i, '');
  const m = /^([A-Za-z0-9_.-]+)\/([A-Za-z0-9_.-]+)$/.exec(s);
  return m ? { owner: m[1], repo: m[2] } : null;
}

const TriggerRules = {
  ABL_REFUSAL, GITHUB_EVENTS, EVENT_HISTORY, GITHUB_POLL_MS, WEBHOOK_BASE,
  oneLine, eventLabel, newWebhookToken, webhookLink, splitRepo,

  allowedEvents() { return GITHUB_EVENTS.map((e) => e.id); },

  /** Plain error line, or null when the trigger is valid. */
  validate(input, workflows = []) {
    const t = input || {};
    const kind = t.kind === 'webhook' ? 'webhook' : 'github';
    if (t.kind && t.kind !== 'github' && t.kind !== 'webhook') return 'Pick GitHub or Webhook as the trigger kind.';
    const name = String(t.name || '').trim();
    if (name.length > 80) return 'Keep the trigger name to 80 letters or less.';
    if (kind === 'github') {
      const r = splitRepo(t.repo || (t.owner && t.repoName ? `${t.owner}/${t.repoName}` : ''));
      if (!r) return 'Pick a repository, like owner/repo.';
      if (!this.allowedEvents().includes(t.event)) return 'Pick an event: issue opened, pull request opened, or a commit on a branch.';
      if (t.event === 'push') {
        const branch = String(t.branch == null ? '' : t.branch).trim();
        if (branch && !/^[A-Za-z0-9._/-]+$/.test(branch)) return 'Branch names use letters, numbers, dots, dashes and slashes only.';
        if (branch.length > 120) return 'Keep the branch name under 120 letters.';
      }
    }
    const tt = t.targetType === 'workflow' ? 'workflow' : 'instruction';
    if (tt === 'workflow') {
      const id = String(t.workflowId || '').trim();
      if (!id) return 'Pick a workflow for the trigger to start.';
      if (!Array.isArray(workflows) || !workflows.some((w) => w && String(w.id) === id)) return 'That workflow no longer exists. Pick another workflow or a saved instruction.';
    } else {
      const text = String(t.instruction || '').trim();
      if (!text) return 'Write what Rook should do, in plain words.';
      if (text.length > 1200) return 'Keep the instruction to 1200 letters or less.';
    }
    return null;
  },

  /** Builds the clean saved trigger record. */
  clean(input) {
    const t = input || {};
    const kind = t.kind === 'webhook' ? 'webhook' : 'github';
    const base = {
      id: String(t.id || '').trim() || ('trg-' + Date.now().toString(36) + '-' + crypto.randomBytes(3).toString('hex')),
      kind,
      name: oneLine(t.name || '', 80),
      enabled: t.enabled !== false,
      targetType: t.targetType === 'workflow' ? 'workflow' : 'instruction',
      instruction: String(t.instruction || '').trim().slice(0, 1200),
      workflowId: String(t.workflowId || '').trim(),
      createdAt: Number(t.createdAt) || Date.now(),
      cursor: String(t.cursor || ''),
      cursorAt: Number(t.cursorAt) || 0,
    };
    if (kind === 'github') {
      const r = splitRepo(t.repo || '') || { owner: '', repo: '' };
      base.owner = r.owner;
      base.repo = r.repo;
      base.repoFull = r.owner && r.repo ? `${r.owner}/${r.repo}` : '';
      base.event = String(t.event || '');
      base.branch = String(t.branch == null ? '' : t.branch).trim() || 'main';
      if (!base.name) base.name = `${this.eventLabel(base.event)} in ${base.repoFull}`;
    } else {
      if (!base.name) base.name = 'Webhook';
    }
    return base;
  },

  /** Classifies one GitHub event for one trigger. Returns null when it does not match. */
  classifyEvent(ev, trigger) {
    if (!ev || !trigger || trigger.kind !== 'github') return null;
    const repoFull = trigger.repoFull || `${trigger.owner || ''}/${trigger.repo || ''}`;
    const actor = (ev.actor && ev.actor.login) || '';
    let number = 0, title = '', url = '', text = '', summary = '';
    if (trigger.event === 'issue_opened') {
      if (ev.type !== 'IssuesEvent' || !ev.payload || ev.payload.action !== 'opened') return null;
      const issue = ev.payload.issue || {};
      number = Number(issue.number) || 0;
      title = String(issue.title || '');
      url = String(issue.html_url || '');
      summary = `Issue #${number} opened: ${title}`;
      text = `Repository: ${repoFull}\nEvent: issue opened (#${number})\nTitle: ${title}\nBy: ${actor || (issue.user && issue.user.login) || 'unknown'}\nLink: ${url}`;
    } else if (trigger.event === 'pr_opened') {
      if (ev.type !== 'PullRequestEvent' || !ev.payload || ev.payload.action !== 'opened') return null;
      const pr = ev.payload.pull_request || {};
      number = Number(pr.number) || 0;
      title = String(pr.title || '');
      url = String(pr.html_url || '');
      summary = `Pull request #${number} opened: ${title}`;
      text = `Repository: ${repoFull}\nEvent: pull request opened (#${number})\nTitle: ${title}\nBy: ${actor || (pr.user && pr.user.login) || 'unknown'}\nLink: ${url}`;
    } else if (trigger.event === 'push') {
      if (ev.type !== 'PushEvent' || !ev.payload) return null;
      const ref = String(ev.payload.ref || '');
      const branch = trigger.branch || 'main';
      if (ref !== 'refs/heads/' + branch) return null;
      const commits = Array.isArray(ev.payload.commits) ? ev.payload.commits : [];
      const first = commits[0] || {};
      number = commits.length;
      title = String(first.message || '').split('\n')[0];
      url = String(first.url || (ev.payload.head ? `https://github.com/${repoFull}/commit/${ev.payload.head}` : ''));
      const by = (ev.payload.pusher && ev.payload.pusher.name) || actor || 'unknown';
      summary = `Commit on ${branch}: ${title || '(no message)'}`;
      text = `Repository: ${repoFull}\nEvent: commit on ${branch}\nCommits: ${commits.length}\nMessage: ${title || '(no message)'}\nBy: ${by}\nLink: ${url}`;
    } else return null;
    const at = Date.parse(ev.created_at || '');
    return {
      id: String(ev.id || ''),
      type: 'github',
      event: trigger.event,
      at: Number.isFinite(at) ? at : 0,
      summary: oneLine(summary, 200),
      text,
      number,
      title,
      url,
      actor,
    };
  },

  /** History append, newest first, capped at EVENT_HISTORY. */
  pushEvent(events, rec) {
    const list = Array.isArray(events) ? events.slice() : [];
    list.unshift(rec);
    return list.slice(0, EVENT_HISTORY);
  },
};

/** File backed store for triggers, webhook config and event history. */
class TriggerStore {
  constructor(filePath) {
    this.filePath = filePath;
    this.data = null;
  }
  _blank() {
    return {
      version: 1,
      triggers: [],
      webhook: { enabled: false, token: '', createdAt: 0, lastId: '', lastTime: 0 },
      events: [],
    };
  }
  load() {
    if (this.data) return this.data;
    try {
      const o = JSON.parse(fs.readFileSync(this.filePath, 'utf8'));
      const b = this._blank();
      this.data = {
        version: 1,
        triggers: Array.isArray(o.triggers) ? o.triggers : [],
        webhook: { ...b.webhook, ...(o.webhook && typeof o.webhook === 'object' ? o.webhook : {}) },
        events: Array.isArray(o.events) ? o.events.slice(0, EVENT_HISTORY) : [],
      };
    } catch (e) {
      this.data = this._blank();
    }
    return this.data;
  }
  save() {
    if (!this.data) return;
    try {
      fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
      const tmp = this.filePath + '.tmp';
      fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2), 'utf8');
      fs.renameSync(tmp, this.filePath);
    } catch (e) { /* best effort */ }
  }
}

class TriggerService {
  constructor(opts = {}) {
    this.store = opts.store || new TriggerStore(opts.filePath || path.join(process.cwd(), 'triggers.json'));
    this.isAbliterated = opts.isAbliterated || (() => false);
    this.fetchGithubEvents = opts.fetchGithubEvents || (async () => ({ ok: false, error: 'GitHub is not connected.' }));
    this.fetchWebhookMessages = opts.fetchWebhookMessages || (async () => ({ ok: true, messages: [] }));
    this.runInstruction = opts.runInstruction || (async () => ({ ok: false, error: 'No instruction runner is ready.' }));
    this.runWorkflow = opts.runWorkflow || (async () => ({ ok: false, error: 'No workflow runner is ready.' }));
    this.onChange = opts.onChange || (() => {});
    this.workflows = opts.workflows || (() => []);
    this.clock = opts.clock || (() => Date.now());
    this.random = opts.random || crypto.randomBytes;
    this.polling = false;
  }

  _off() { return !!this.isAbliterated(); }

  /** Public state. The private webhook link and token are never returned here. */
  state() {
    if (this._off()) return { ok: true, incognito: true, triggers: [], events: [], webhook: { enabled: false, hasToken: false, hidden: true, link: null, token: null } };
    const d = this.store.load();
    return {
      ok: true,
      incognito: false,
      triggers: d.triggers.map((t) => ({ ...t })),
      events: d.events.map((e) => ({ ...e })),
      webhook: {
        enabled: !!d.webhook.enabled,
        hasToken: !!d.webhook.token,
        hidden: true,
        link: null,
        token: null,
        createdAt: d.webhook.createdAt || 0,
      },
    };
  }

  saveTrigger(input) {
    if (this._off()) return { ok: false, error: ABL_REFUSAL };
    const d = this.store.load();
    const live = typeof this.workflows === 'function' ? this.workflows() : (this.workflows || []);
    const workflows = Array.isArray(input && input.workflows) ? input.workflows : live;
    const err = TriggerRules.validate(input, workflows);
    if (err) return { ok: false, error: err };
    const old = input.id ? d.triggers.find((t) => t.id === input.id) : null;
    const rec = TriggerRules.clean({ ...input, createdAt: old ? old.createdAt : input.createdAt, cursor: old && old.kind === input.kind ? old.cursor : '', cursorAt: old && old.kind === input.kind ? old.cursorAt : 0 });
    if (rec.kind === 'webhook') rec.name = rec.name || 'Webhook';
    if (old) Object.assign(old, rec); else d.triggers.unshift(rec);
    this.store.save();
    this._changed();
    return { ok: true, trigger: rec, ...this.state() };
  }

  deleteTrigger(id) {
    if (this._off()) return { ok: false, error: ABL_REFUSAL };
    const d = this.store.load();
    const before = d.triggers.length;
    d.triggers = d.triggers.filter((t) => t.id !== id);
    if (d.triggers.length === before) return { ok: false, error: 'That trigger was not found.' };
    this.store.save();
    this._changed();
    return { ok: true, ...this.state() };
  }

  setEnabled(id, enabled) {
    if (this._off()) return { ok: false, error: ABL_REFUSAL };
    const d = this.store.load();
    const t = d.triggers.find((x) => x.id === id);
    if (!t) return { ok: false, error: 'That trigger was not found.' };
    t.enabled = !!enabled;
    this.store.save();
    this._changed();
    return { ok: true, trigger: t, ...this.state() };
  }

  /** Creates a fresh private link and returns it ONCE. */
  _newWebhook() {
    const d = this.store.load();
    const now = this.clock();
    const token = TriggerRules.newWebhookToken(this.random);
    d.webhook = { enabled: true, token, createdAt: now, lastId: '', lastTime: Math.floor(now / 1000) };
    this.store.save();
    this._changed();
    return { ok: true, link: TriggerRules.webhookLink(token), token, createdAt: now, ...this.state() };
  }

  /** Creates a webhook link. Optional input sets or updates the webhook trigger target. */
  createWebhook(input) {
    if (this._off()) return { ok: false, error: ABL_REFUSAL };
    const d = this.store.load();
    let wt = d.triggers.find((t) => t.kind === 'webhook');
    if (input && typeof input === 'object' && (input.instruction !== undefined || input.workflowId !== undefined || input.targetType !== undefined || input.name !== undefined)) {
      const wlive = typeof this.workflows === 'function' ? this.workflows() : (this.workflows || []);
      const workflows = Array.isArray(input.workflows) ? input.workflows : wlive;
      const cand = { ...(wt || {}), ...input, kind: 'webhook', id: wt ? wt.id : '' };
      const err = TriggerRules.validate(cand, workflows);
      if (err) return { ok: false, error: err };
      const rec = TriggerRules.clean(cand);
      rec.enabled = true;
      if (wt) Object.assign(wt, rec); else { d.triggers.unshift(rec); wt = rec; }
      this.store.save();
      this._changed();
    } else if (!wt) {
      return { ok: false, error: 'Write what Rook should do before you create a webhook link.' };
    }
    if (!input && wt && d.webhook.token) {
      // Turn the same link back on. A new link needs rotate.
      d.webhook.enabled = true;
      this.store.save();
      this._changed();
      return { ok: true, link: null, token: null, hidden: true, ...this.state() };
    }
    return this._newWebhook();
  }

  rotateWebhook() {
    if (this._off()) return { ok: false, error: ABL_REFUSAL };
    const d = this.store.load();
    if (!d.webhook.token) return { ok: false, error: 'No webhook link exists yet. Create one first.' };
    return this._newWebhook();
  }

  webhookOff() {
    if (this._off()) return { ok: false, error: ABL_REFUSAL };
    const d = this.store.load();
    d.webhook.enabled = false;
    this.store.save();
    this._changed();
    return { ok: true, ...this.state() };
  }

  _changed() {
    try { this.onChange(this.state()); } catch (e) { /* ignore */ }
  }

  _target(t) {
    return t.targetType === 'workflow' ? `Workflow: ${t.workflowId}` : `Instruction: ${oneLine(t.instruction, 80)}`;
  }

  /** Runs the target and records one real event. */
  async _fire(t, summary, eventText, extra = {}) {
    const at = this.clock();
    let out;
    try {
      out = t.targetType === 'workflow'
        ? await this.runWorkflow(t.workflowId, eventText)
        : await this.runInstruction(t.instruction, eventText);
    } catch (e) {
      out = { ok: false, error: String((e && e.message) || e) };
    }
    if (out == null) out = { ok: false, error: 'No result.' };
    if (typeof out === 'string') out = { ok: true, text: out };
    const busyRetry = !!out.busy;
    if (busyRetry) return { ok: false, retry: true };
    const ok = out.ok !== false;
    const result = oneLine(out.text || out.summary || out.result || out.error || (ok ? 'Finished.' : 'Failed.'), 200);
    const d = this.store.load();
    const rec = {
      at,
      triggerId: t.id,
      triggerName: t.name,
      kind: t.kind,
      summary: oneLine(summary, 200),
      started: this._target(t),
      startedType: t.targetType,
      startedName: t.targetType === 'workflow' ? t.workflowId : oneLine(t.instruction, 80),
      result,
      ok,
      ...extra,
    };
    d.events = TriggerRules.pushEvent(d.events, rec);
    this.store.save();
    this._changed();
    return { ok: true, event: rec };
  }

  async _pollGithub() {
    const d = this.store.load();
    const errors = [];
    for (const t of d.triggers.filter((x) => x.kind === 'github' && x.enabled)) {
      if (this._off()) break;
      const r = await this.fetchGithubEvents(t.owner, t.repo);
      if (!r || r.ok === false) {
        errors.push(`${t.repoFull}: ${oneLine((r && r.error) || 'GitHub did not answer.', 100)}`);
        continue;
      }
      const events = Array.isArray(r.events) ? r.events : [];
      if (!events.length) continue;
      if (!t.cursor) {
        // Baseline: remember the latest event without firing old events.
        const top = events[0];
        t.cursor = String(top.id || '');
        t.cursorAt = Date.parse(top.created_at || '') || this.clock();
        this.store.save();
        continue;
      }
      const idx = events.findIndex((e) => String(e.id) === t.cursor);
      let fresh;
      if (idx >= 0) fresh = events.slice(0, idx);
      else fresh = events.filter((e) => (Date.parse(e.created_at || '') || 0) > (t.cursorAt || 0));
      fresh = fresh.slice().reverse(); // oldest first
      for (const ev of fresh) {
        if (this._off()) break;
        const match = TriggerRules.classifyEvent(ev, t);
        const at = Date.parse(ev.created_at || '') || this.clock();
        if (match) {
          const fired = await this._fire(t, match.summary, match.text, { eventId: match.id, githubAt: at, url: match.url || '' });
          if (fired.retry) break; // app is busy: keep the cursor and try next poll
        }
        t.cursor = String(ev.id || t.cursor);
        t.cursorAt = at;
        this.store.save();
      }
    }
    return errors;
  }

  async _pollWebhook() {
    const d = this.store.load();
    const w = d.webhook;
    if (!w.enabled || !w.token) return [];
    const since = w.lastTime || Math.floor((w.createdAt || this.clock()) / 1000);
    const r = await this.fetchWebhookMessages(w.token, since);
    if (!r || r.ok === false) return [`Webhook: ${oneLine((r && r.error) || 'relay did not answer', 100)}`];
    const msgs = (Array.isArray(r.messages) ? r.messages : [])
      .filter((m) => m && m.event === 'message' && typeof m.message === 'string')
      .filter((m) => !(m.id && m.id === w.lastId))
      .filter((m) => Number(m.time || 0) >= Math.floor((w.createdAt || 0) / 1000))
      .sort((a, b) => Number(a.time || 0) - Number(b.time || 0));
    const wt = d.triggers.find((t) => t.kind === 'webhook' && t.enabled);
    if (!wt) return [];
    for (const m of msgs) {
      if (this._off()) break;
      if (m.id && String(m.id) === w.lastId) continue;
      const text = String(m.message || '').trim();
      if (!text) { w.lastId = String(m.id || ''); w.lastTime = Number(m.time || w.lastTime); this.store.save(); continue; }
      const fired = await this._fire(wt, 'Webhook: ' + oneLine(text, 140), `Webhook message:\n${text}`, { webhookId: String(m.id || ''), webhookAt: Number(m.time || 0) * 1000 });
      if (fired.retry) break;
      w.lastId = String(m.id || '');
      w.lastTime = Number(m.time || w.lastTime);
      this.store.save();
    }
    return [];
  }

  /** One poll pass. Never overlaps. Returns plain errors if any. */
  async poll() {
    if (this._off()) return { ok: false, error: ABL_REFUSAL, errors: [] };
    if (this.polling) return { ok: true, skipped: true, errors: [] };
    this.polling = true;
    try {
      const errors = [];
      errors.push(...(await this._pollGithub()));
      errors.push(...(await this._pollWebhook()));
      return { ...this.state(), ok: errors.length === 0, errors };
    } catch (e) {
      return { ...this.state(), ok: false, error: oneLine((e && e.message) || 'Trigger check failed.', 140), errors: [] };
    } finally {
      this.polling = false;
    }
  }
}

module.exports = {
  TriggerRules, TriggerStore, TriggerService,
  ABL_REFUSAL, GITHUB_EVENTS, EVENT_HISTORY, GITHUB_POLL_MS, NTFY_BASE, WEBHOOK_BASE,
  newWebhookToken, webhookLink,
};
