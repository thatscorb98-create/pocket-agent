'use strict';
// Laptop control engine for Rook desktop v0.3.0.
// Orders, results and laptop status travel as reserved ctl- records in the existing
// "tasks" kind of the pocket-agent-sync store. No new kind and no change to crypto.
// Control is OFF by default. Every action needs approval on the laptop. Abliterated
// is blocked before any state, store, log or remote access.

const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawn } = require('node:child_process');
const { appendActivity, readActivity, LOG_LIMIT } = require('./control-log');

const ControlRules = {
  ACTIONS: ['list_folder', 'read_file', 'write_file', 'run_command', 'open_app', 'open_url'],
  ORDER_PREFIX: 'ctl-order-',
  STOP_PREFIX: 'ctl-stop-',
  STATUS_PREFIX: 'ctl-status-',
  IS_CONTROL: (id) => typeof id === 'string' && id.startsWith('ctl-'),
  MAX_OUTPUT: 4000,
  LOG_LIMIT,
  COMMAND_TIMEOUT_MS: 60000,
  POLL_MS: 12000,
  CONNECTED_MS: 30000,
  ABLITERATED_LINE: 'Laptop control is off in Abliterated mode.',
  OFF_LINE: 'Control is OFF. Phone orders do nothing until you turn the switch on.',
  STOPPED_LINE: 'Control is ON but STOPPED. Turn the switch off and on again on the laptop.',
  ON_LINE: 'Control is ON. Rook asks for approval before every action.',
  STOPPED_ORDER_LINE: 'Stopped. Turn the switch off and on again on the laptop.',
};

function capText(text, max) {
  const s = String(text == null ? '' : text);
  const n = Math.max(16, Number(max) || ControlRules.MAX_OUTPUT);
  if (s.length <= n) return s;
  return s.slice(0, n) + `\n... [output cut at ${n} characters; full length ${s.length}]`;
}

function num(v) { return typeof v === 'number' && Number.isFinite(v) ? v : Number(v) || 0; }

function orderFromRecord(rec) {
  const d = rec.data || {};
  return {
    recordId: rec.id,
    orderId: String(d.orderId || rec.id.replace(ControlRules.ORDER_PREFIX, '')),
    action: String(d.action || ''),
    path: String(d.path || ''),
    content: String(d.content == null ? '' : d.content),
    command: String(d.command || ''),
    app: String(d.app || ''),
    url: String(d.url || ''),
    createdAt: num(d.createdAt) || num(rec.updatedAt),
    requestedBy: String(d.requestedBy || 'phone'),
    status: String(d.status || 'pending'),
    raw: d,
  };
}

function statusFromRecord(rec) {
  const d = rec.data || {};
  return {
    recordId: rec.id,
    laptopName: String(d.laptopName || 'Windows laptop'),
    enabled: !!d.enabled,
    stopped: !!d.stopped,
    lastAction: String(d.lastAction || ''),
    lastResult: String(d.lastResult || ''),
    lastAt: num(d.lastAt),
    lastSeen: num(d.lastSeen) || num(rec.updatedAt),
    appVersion: String(d.appVersion || ''),
  };
}

function describeOrder(order) {
  const action = order.action;
  if (action === 'run_command') {
    const command = order.command;
    return { action, title: 'Run a terminal command', asked: `Run command: ${command}`, detail: command, extra: '' };
  }
  if (action === 'read_file') {
    return { action, title: 'Read a file', asked: `Read file: ${order.path}`, detail: order.path, extra: '' };
  }
  if (action === 'write_file') {
    const preview = order.content.length > 600 ? order.content.slice(0, 600) + '\n... [preview cut]' : order.content;
    return { action, title: 'Write a file', asked: `Write file: ${order.path}`, detail: order.path, extra: `Content (${order.content.length} characters):\n${preview}` };
  }
  if (action === 'list_folder') {
    return { action, title: 'List a folder', asked: `List folder: ${order.path}`, detail: order.path, extra: '' };
  }
  if (action === 'open_app') {
    return { action, title: 'Open an app', asked: `Open app: ${order.app}`, detail: order.app, extra: '' };
  }
  if (action === 'open_url') {
    return { action, title: 'Open a URL', asked: `Open URL: ${order.url}`, detail: order.url, extra: '' };
  }
  return { action, title: 'Not allowed', asked: `Action: ${action}`, detail: action, extra: '' };
}

function killTree(child) {
  if (!child || !child.pid) return;
  try {
    if (process.platform === 'win32') {
      const k = spawn('taskkill', ['/pid', String(child.pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
      k.on('error', () => { try { child.kill(); } catch (e) { /* ignore */ } });
    } else {
      try { process.kill(-child.pid, 'SIGKILL'); } catch (e) { try { child.kill('SIGKILL'); } catch (e2) { /* ignore */ } }
    }
  } catch (e) {
    try { child.kill(); } catch (e2) { /* ignore */ }
  }
}

function runShellCommand(command, { timeoutMs = ControlRules.COMMAND_TIMEOUT_MS, maxOutput = ControlRules.MAX_OUTPUT, register = null } = {}) {
  return new Promise((resolve) => {
    const isWin = process.platform === 'win32';
    let child = null;
    try {
      // shell:true lets Node pass the command to cmd.exe verbatim on Windows.
      // Passing it as a separate arg makes Node escape the quotes and cmd.exe fails on quoted paths.
      child = spawn(command, { shell: true, windowsHide: true, detached: !isWin, stdio: ['ignore', 'pipe', 'pipe'] });
    } catch (e) {
      resolve({ status: 'failed', code: null, output: `Could not start the command: ${e.message}` });
      return;
    }
    let output = '';
    let cut = false;
    const add = (chunk) => {
      if (cut) return;
      output += chunk.toString('utf8');
      if (output.length > maxOutput + 500) { cut = true; output = output.slice(0, maxOutput + 500); }
    };
    let done = false;
    let timedOut = false;
    let stopped = false;
    const timer = setTimeout(() => { timedOut = true; killTree(child); }, Math.max(10, timeoutMs));
    if (timer.unref) timer.unref();
    const finish = (code) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      if (register) register(null);
      const status = stopped ? 'stopped' : timedOut ? 'timeout' : code === 0 ? 'done' : 'failed';
      resolve({ status, code: code == null ? null : code, output: capText(output, maxOutput) });
    };
    child.stdout.on('data', add);
    child.stderr.on('data', add);
    child.on('error', (e) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      if (register) register(null);
      resolve({ status: stopped ? 'stopped' : 'failed', code: null, output: capText(`Could not start the command: ${e.message}`, maxOutput) });
    });
    child.on('close', (code) => finish(code));
    if (register) register({ kill: () => { stopped = true; killTree(child); } });
  });
}

function defaultListFolder(dir) {
  const entries = fs.readdirSync(dir, { withFileTypes: true })
    .map((e) => e.name + (e.isDirectory() ? '/' : ''))
    .sort((a, b) => a.localeCompare(b));
  return entries;
}

function defaultOpenApp(app) {
  return new Promise((resolve, reject) => {
    try {
      const isWin = process.platform === 'win32';
      const child = isWin
        ? spawn(`start "" "${String(app).replace(/"/g, '')}"`, { shell: true, windowsHide: true, detached: true, stdio: 'ignore' })
        : spawn(app, [], { detached: true, stdio: 'ignore' });
      child.on('error', reject);
      child.unref();
      setTimeout(() => resolve(true), 50);
    } catch (e) { reject(e); }
  });
}

function defaultOpenUrl(url) {
  return new Promise((resolve, reject) => {
    try {
      const isWin = process.platform === 'win32';
      const cmd = isWin ? 'cmd.exe' : process.platform === 'darwin' ? 'open' : 'xdg-open';
      const args = [url];
      const child = isWin
        ? spawn(`start "" "${String(url).replace(/"/g, '')}"`, { shell: true, windowsHide: true, detached: true, stdio: 'ignore' })
        : spawn(cmd, args, { windowsHide: true, detached: true, stdio: 'ignore' });
      child.on('error', reject);
      child.unref();
      setTimeout(() => resolve(true), 50);
    } catch (e) { reject(e); }
  });
}

class ControlService {
  constructor(opts = {}) {
    this.sync = opts.syncService || null;
    this.controlDir = opts.controlDir || '';
    this.stateFile = path.join(this.controlDir, 'state.json');
    this.logFile = path.join(this.controlDir, 'activity.log');
    this.incognito = opts.incognito || (() => false);
    this.clock = opts.clock || (() => Date.now());
    this.askApproval = opts.askApproval || (async () => false);
    this.approveActor = opts.approveActor || os.userInfo().username || 'Corbin';
    this.laptopName = opts.laptopName || os.hostname() || 'Windows laptop';
    this.version = opts.version || '';
    this.timeoutMs = Number(opts.timeoutMs) || ControlRules.COMMAND_TIMEOUT_MS;
    this.maxOutput = Number(opts.maxOutput) || ControlRules.MAX_OUTPUT;
    this.tickMs = Number(opts.tickMs) || ControlRules.POLL_MS;
    this.heartbeatMs = Number(opts.heartbeatMs) || this.tickMs;
    this.logLimit = Number(opts.logLimit) || ControlRules.LOG_LIMIT;
    this.execCommand = opts.execCommand || null;
    this.listFolder = opts.listFolder || defaultListFolder;
    this.readFile = opts.readFile || ((p) => fs.readFileSync(p, 'utf8'));
    this.writeFile = opts.writeFile || ((p, content) => {
      fs.writeFileSync(p, String(content), 'utf8');
      const st = fs.statSync(p);
      return st.size;
    });
    this.openApp = opts.openApp || defaultOpenApp;
    this.openUrl = opts.openUrl || defaultOpenUrl;
    this.closeApprovals = opts.closeApprovals || null;
    this.onChange = opts.onChange || null;
    this._state = null;
    this._tickBusy = false;
    this._runningOrder = null;
    this._runningPromise = null;
    this._runningChild = null;
    this._stopRequested = false;
  }

  isAbliterated() { return !!this.incognito(); }

  loadState() {
    if (this._state) return this._state;
    let o = {};
    try { o = JSON.parse(fs.readFileSync(this.stateFile, 'utf8')); } catch (e) { o = {}; }
    this._state = {
      enabled: !!o.enabled,
      stopped: !!o.stopped,
      lastStopAt: num(o.lastStopAt),
      enabledAt: num(o.enabledAt),
      lastAction: String(o.lastAction || ''),
      lastResult: String(o.lastResult || ''),
      lastAt: num(o.lastAt),
      lastSeen: num(o.lastSeen),
      handled: Array.isArray(o.handled) ? o.handled.map(String).slice(-500) : [],
    };
    return this._state;
  }

  saveState() {
    if (this.isAbliterated()) return;
    if (!this.controlDir) return;
    fs.mkdirSync(this.controlDir, { recursive: true });
    const tmp = this.stateFile + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify(this._state || {}), 'utf8');
    fs.renameSync(tmp, this.stateFile);
  }

  statusLine(st) {
    if (this.isAbliterated()) return ControlRules.ABLITERATED_LINE;
    if (!st.enabled) return ControlRules.OFF_LINE;
    if (st.stopped) return ControlRules.STOPPED_LINE;
    return ControlRules.ON_LINE;
  }

  /** UI state for the laptop app. In Abliterated it reads no file. */
  uiState() {
    if (this.isAbliterated()) {
      return {
        abliterated: true, enabled: false, stopped: false, laptopName: this.laptopName,
        lastAction: '', lastResult: '', lastAt: 0, entries: [], logFile: this.logFile, stateFile: this.stateFile,
        line: ControlRules.ABLITERATED_LINE, canControl: false,
      };
    }
    const st = this.loadState();
    return {
      abliterated: false, enabled: !!st.enabled, stopped: !!st.stopped, laptopName: this.laptopName,
      lastAction: st.lastAction, lastResult: st.lastResult, lastAt: st.lastAt,
      entries: readActivity(this.logFile, this.logLimit), logFile: this.logFile, stateFile: this.stateFile,
      line: this.statusLine(st), canControl: true,
    };
  }

  _deviceId() {
    if (this.sync && this.sync.deviceId) return String(this.sync.deviceId);
    return 'laptop';
  }

  async _writeTaskRecord(rec) {
    const doWrite = (store) => {
      const records = new Map(store.read('tasks').map((r) => [r.id, r]));
      records.set(rec.id, rec);
      store.write('tasks', [...records.values()]);
    };
    if (this.sync && typeof this.sync.applyLocal === 'function') await this.sync.applyLocal(doWrite);
    else if (this.sync && this.sync.store) doWrite(this.sync.store);
  }

  _taskRecords() {
    try { return this.sync && this.sync.store ? this.sync.store.read('tasks') : []; } catch (e) { return []; }
  }

  async _writeStatus() {
    if (this.isAbliterated()) return;
    const st = this.loadState();
    const now = this.clock();
    st.lastSeen = now;
    this.saveState();
    const id = ControlRules.STATUS_PREFIX + this._deviceId();
    const existing = this._taskRecords().find((r) => r.id === id);
    const updatedAt = Math.max(now, existing ? num(existing.updatedAt) + 1 : 1);
    await this._writeTaskRecord({
      id,
      updatedAt,
      deleted: false,
      data: {
        control: 'status', laptopName: this.laptopName, enabled: !!st.enabled, stopped: !!st.stopped,
        lastAction: st.lastAction, lastResult: st.lastResult, lastAt: st.lastAt, lastSeen: now,
        appVersion: this.version,
      },
    });
  }

  async _push() {
    if (this.isAbliterated()) return { skipped: true };
    if (!this.sync || typeof this.sync.syncNow !== 'function') return { ok: true };
    try { return await this.sync.syncNow(); } catch (e) { return { ok: false, error: e && e.message ? e.message : 'Sync failed.' }; }
  }

  _changed() {
    if (this.onChange) { try { this.onChange(); } catch (e) { /* ignore */ } }
  }

  async _log(entry) {
    if (this.isAbliterated()) return;
    try { appendActivity(this.logFile, entry, this.logLimit); } catch (e) { /* keep control usable */ }
  }

  _killRunning() {
    this._stopRequested = true;
    const child = this._runningChild;
    this._runningChild = null;
    if (child && typeof child.kill === 'function') { try { child.kill(); } catch (e) { /* ignore */ } }
  }

  /** Called by the main process before entering Abliterated. Kills work; writes nothing. */
  onAbliterated() {
    this._stopRequested = true;
    this._killRunning();
    if (this.closeApprovals) { try { this.closeApprovals(); } catch (e) { /* ignore */ } }
  }

  /** Laptop switch: "Let Rook control this laptop". Default off. */
  async setEnabled(on) {
    if (this.isAbliterated()) return { ok: false, skipped: true, error: ControlRules.ABLITERATED_LINE };
    if (!this.sync || !this.sync.signedIn || !this.sync.signedIn()) return { ok: false, error: 'Sign in to GitHub first.' };
    const st = this.loadState();
    const now = this.clock();
    const want = !!on;
    if (want && !st.enabled) {
      // Pull first, then ignore every order that already exists when the switch goes on.
      // This avoids running an order that was sent while control was off, and avoids clock skew.
      await this._push();
      if (this.isAbliterated()) return { ok: false, skipped: true, error: ControlRules.ABLITERATED_LINE };
      const tasks = this._taskRecords();
      const handled = new Set(st.handled);
      let maxStop = st.lastStopAt;
      for (const r of tasks) {
        if (r.id.startsWith(ControlRules.STOP_PREFIX) && !r.deleted) {
          maxStop = Math.max(maxStop, num(r.data && r.data.stopAt) || num(r.updatedAt));
        }
        if (r.id.startsWith(ControlRules.ORDER_PREFIX) && !r.deleted) {
          const o = orderFromRecord(r);
          handled.add(o.orderId);
        }
      }
      st.enabled = true;
      st.stopped = false;
      st.enabledAt = now;
      st.lastStopAt = maxStop;
      st.handled = [...handled].slice(-500);
      st.lastAction = 'Control switch';
      st.lastResult = 'ON. Waiting for orders.';
      st.lastAt = now;
    } else if (!want && st.enabled) {
      st.enabled = false;
      st.stopped = false;
      st.lastAction = 'Control switch';
      st.lastResult = 'OFF. Phone orders do nothing.';
      st.lastAt = now;
      this._state = st;
      this.saveState();
      this._stopRequested = true;
      this._killRunning();
      if (this.closeApprovals) { try { this.closeApprovals(); } catch (e) { /* ignore */ } }
      await this._writeStatus();
      await this._push();
      this._changed();
      return { ok: true, enabled: false, stopped: false, line: this.statusLine(st) };
    } else {
      st.lastAction = 'Control switch';
      st.lastResult = want ? 'ON. Waiting for orders.' : 'OFF. Phone orders do nothing.';
      st.lastAt = now;
    }
    this._state = st;
    this.saveState();
    await this._writeStatus();
    await this._push();
    this._changed();
    return { ok: true, enabled: !!st.enabled, stopped: !!st.stopped, line: this.statusLine(st) };
  }

  /** Red Stop button (laptop) or Stop sent from the phone. Refuses new orders until switch off/on. */
  async stop(reason = 'Stopped on the laptop.') {
    if (this.isAbliterated()) {
      this._killRunning();
      if (this.closeApprovals) { try { this.closeApprovals(); } catch (e) { /* ignore */ } }
      return { ok: true, skipped: true, error: ControlRules.ABLITERATED_LINE };
    }
    const st = this.loadState();
    const now = this.clock();
    const wasRunning = !!this._runningChild;
    st.stopped = true;
    st.lastAction = 'Stop';
    st.lastResult = reason + ' Turn the switch off and on again on the laptop.';
    st.lastAt = now;
    this._state = st;
    this.saveState();
    this._killRunning();
    if (this.closeApprovals) { try { this.closeApprovals(); } catch (e) { /* ignore */ } }
    await this._log({
      at: now, asked: 'Stop', ran: wasRunning ? 'Stopped the running command.' : 'Nothing was running.',
      result: st.lastResult, approvedBy: 'Stop button', orderId: '',
    });
    await this._writeStatus();
    await this._push();
    this._changed();
    return { ok: true, stopped: true, line: this.statusLine(st) };
  }

  _finishOrder(order, outcome, approvedBy) {
    return (async () => {
      if (this.isAbliterated()) return;
      const st = this.loadState();
      const now = this.clock();
      const rec = this._taskRecords().find((r) => r.id === order.recordId);
      const updatedAt = Math.max(now, rec ? num(rec.updatedAt) + 1 : 1);
      const data = {
        ...(rec && rec.data ? rec.data : order.raw || {}),
        control: 'order', orderId: order.orderId, action: order.action, status: outcome.status,
        result: outcome.result, output: capText(outcome.output || '', this.maxOutput),
        approvedBy, ran: outcome.ran || '', finishedAt: now,
      };
      await this._writeTaskRecord({ id: order.recordId, updatedAt, deleted: false, data });
      const asked = describeOrder(order).asked;
      const logResult = outcome.output
        ? outcome.result + '\n' + capText(outcome.output, Math.min(this.maxOutput, 2000))
        : outcome.result;
      await this._log({ at: now, asked, ran: outcome.ran || '', result: logResult, approvedBy, orderId: order.orderId, status: outcome.status });
      st.handled = [...new Set([...(st.handled || []), order.orderId])].slice(-500);
      st.lastAction = asked;
      st.lastResult = outcome.result;
      st.lastAt = now;
      this._state = st;
      this.saveState();
      await this._writeStatus();
      await this._push();
      this._changed();
    })();
  }

  async _execute(order) {
    if (this.isAbliterated()) return { status: 'stopped', result: 'Stopped.', output: '', ran: 'Nothing' };
    const action = order.action;
    try {
      if (action === 'list_folder') {
        if (!order.path.trim()) return { status: 'failed', result: 'No folder path was sent.', output: '', ran: 'Nothing' };
        const entries = await this.listFolder(order.path);
        const text = Array.isArray(entries) ? entries.join('\n') : String(entries || '');
        const count = Array.isArray(entries) ? entries.length : text.split('\n').filter(Boolean).length;
        return { status: 'done', result: `Listed ${count} item${count === 1 ? '' : 's'} in ${order.path}.`, output: capText(text, this.maxOutput), ran: `Listed ${order.path}` };
      }
      if (action === 'read_file') {
        if (!order.path.trim()) return { status: 'failed', result: 'No file path was sent.', output: '', ran: 'Nothing' };
        const text = await this.readFile(order.path);
        const s = String(text == null ? '' : text);
        return { status: 'done', result: `Read ${order.path} (${s.length} characters).`, output: capText(s, this.maxOutput), ran: `Read ${order.path}` };
      }
      if (action === 'write_file') {
        if (!order.path.trim()) return { status: 'failed', result: 'No file path was sent.', output: '', ran: 'Nothing' };
        const bytes = await this.writeFile(order.path, order.content);
        return { status: 'done', result: `Wrote ${bytes} bytes to ${order.path}.`, output: '', ran: `Wrote ${order.path}` };
      }
      if (action === 'run_command') {
        if (!order.command.trim()) return { status: 'failed', result: 'No command was sent.', output: '', ran: 'Nothing' };
        const run = this.execCommand || ((cmd, o) => runShellCommand(cmd, o));
        const r = await run(order.command, {
          timeoutMs: this.timeoutMs, maxOutput: this.maxOutput,
          register: (handle) => { this._runningChild = handle; },
        });
        if (this.isAbliterated()) return { status: 'stopped', result: 'Stopped.', output: '', ran: 'Nothing' };
        const status = r.status || (r.code === 0 ? 'done' : 'failed');
        let result;
        if (status === 'done') result = 'Command finished with exit code 0.';
        else if (status === 'timeout') result = `Command timed out after ${this.timeoutMs} ms and was stopped.`;
        else if (status === 'stopped') result = 'Command stopped.';
        else result = `Command failed with exit code ${r.code == null ? 'unknown' : r.code}.`;
        return { status, result, output: capText(r.output || '', this.maxOutput), ran: `Ran command: ${order.command}` };
      }
      if (action === 'open_app') {
        if (!order.app.trim()) return { status: 'failed', result: 'No app was sent.', output: '', ran: 'Nothing' };
        await this.openApp(order.app);
        return { status: 'done', result: `Opened app: ${order.app}.`, output: '', ran: `Opened app: ${order.app}` };
      }
      if (action === 'open_url') {
        if (!/^https?:\/\//i.test(order.url.trim())) return { status: 'failed', result: 'Only http and https URLs can be opened.', output: '', ran: 'Nothing' };
        await this.openUrl(order.url);
        return { status: 'done', result: `Opened URL: ${order.url}.`, output: '', ran: `Opened URL: ${order.url}` };
      }
      return { status: 'denied', result: 'Action not allowed. Nothing ran.', output: '', ran: 'Nothing' };
    } catch (e) {
      if (this.isAbliterated()) return { status: 'stopped', result: 'Stopped.', output: '', ran: 'Nothing' };
      const msg = e && e.message ? e.message : 'The action failed.';
      return { status: 'failed', result: msg, output: '', ran: 'Nothing' };
    }
  }

  async _runOrder(order) {
    try {
      if (this.isAbliterated()) return;
      const st0 = this.loadState();
      if (!st0.enabled) return;
      if (!ControlRules.ACTIONS.includes(order.action)) {
        await this._finishOrder(order, { status: 'denied', result: 'Action not allowed. Nothing ran.', output: '', ran: 'Nothing' }, 'Not approved');
        return;
      }
      if (st0.stopped) {
        await this._finishOrder(order, { status: 'stopped', result: ControlRules.STOPPED_ORDER_LINE, output: '', ran: 'Nothing' }, 'Not approved');
        return;
      }
      const details = describeOrder(order);
      let approved = false;
      try { approved = !!(await this.askApproval(order, details)); } catch (e) { approved = false; }
      if (this.isAbliterated()) return;
      const st1 = this.loadState();
      if (!st1.enabled) return;
      if (st1.stopped) {
        await this._finishOrder(order, { status: 'stopped', result: ControlRules.STOPPED_ORDER_LINE, output: '', ran: 'Nothing' }, 'Not approved');
        return;
      }
      if (!approved) {
        await this._finishOrder(order, { status: 'denied', result: 'Denied on the laptop. Nothing ran.', output: '', ran: 'Nothing' }, 'Denied on laptop');
        return;
      }
      this._stopRequested = false;
      if (this.isAbliterated()) return;
      const out = await this._execute(order);
      if (this.isAbliterated()) return;
      const approvedBy = `Approved by ${this.approveActor} on laptop`;
      await this._finishOrder(order, out, approvedBy);
    } finally {
      this._runningOrder = null;
      this._runningPromise = null;
      this._runningChild = null;
      this._stopRequested = false;
      if (!this.isAbliterated()) {
        try { setTimeout(() => { this.tick().catch(() => {}); }, 0); if (setTimeout.unref) { /* timer may already be cleared */ } } catch (e) { /* ignore */ }
      }
    }
  }

  _startNextOrder() {
    if (this._runningOrder || this.isAbliterated()) return false;
    const st = this.loadState();
    if (!st.enabled) return false;
    const handled = new Set(st.handled || []);
    const orders = this._taskRecords()
      .filter((r) => r.id.startsWith(ControlRules.ORDER_PREFIX) && !r.deleted)
      .map(orderFromRecord)
      .sort((a, b) => a.createdAt - b.createdAt || (a.orderId < b.orderId ? -1 : a.orderId > b.orderId ? 1 : 0));
    for (const order of orders) {
      if (handled.has(order.orderId)) continue;
      this._runningOrder = order.orderId;
      this._runningPromise = this._runOrder(order).catch(() => {});
      return true;
    }
    return false;
  }

  /** One poll: pull the store, handle Stop, start at most one pending order, heartbeat status. */
  async tick() {
    if (this.isAbliterated()) return { ok: true, skipped: true, abliterated: true, error: ControlRules.ABLITERATED_LINE };
    if (this._tickBusy) return { ok: true, busy: true };
    this._tickBusy = true;
    try {
      if (this.isAbliterated()) return { ok: true, skipped: true, abliterated: true };
      if (!this.sync || !this.sync.signedIn || !this.sync.signedIn()) return { ok: false, skipped: true, error: 'Not signed in to GitHub. Chats stay on this laptop.' };
      const pull = await this._push();
      if (this.isAbliterated()) return { ok: true, skipped: true, abliterated: true };
      if (pull && pull.skipped) return { ok: false, skipped: true, error: pull.error || 'Sync is off.' };
      if (pull && pull.ok === false) return { ok: false, error: pull.error || 'Sync failed.' };
      const st = this.loadState();
      const now = this.clock();
      let handledStop = false;
      if (st.enabled) {
        const stops = this._taskRecords().filter((r) => r.id.startsWith(ControlRules.STOP_PREFIX) && !r.deleted);
        let newestStop = 0;
        for (const r of stops) newestStop = Math.max(newestStop, num(r.data && r.data.stopAt) || num(r.updatedAt));
        if (newestStop > st.lastStopAt) {
          st.lastStopAt = newestStop;
          this._state = st;
          this.saveState();
          handledStop = true;
          await this.stop('Stopped from the phone.');
          if (this.isAbliterated()) return { ok: true, skipped: true, abliterated: true };
        }
      }
      const st2 = this.loadState();
      if (st2.enabled && !handledStop) this._startNextOrder();
      const since = now - (st2.lastSeen || 0);
      if (since >= this.heartbeatMs || !st2.lastSeen) {
        if (this.isAbliterated()) return { ok: true, skipped: true, abliterated: true };
        await this._writeStatus();
        await this._push();
        this._changed();
      }
      return { ok: true, enabled: !!st2.enabled, stopped: !!st2.stopped, running: this._runningOrder || '' };
    } catch (e) {
      if (this.isAbliterated()) return { ok: true, skipped: true, abliterated: true };
      return { ok: false, error: e && e.message ? e.message : 'Control tick failed.' };
    } finally {
      this._tickBusy = false;
    }
  }

  /** Shut down the timer work and stop a running command when the app quits. */
  shutdown() {
    this._stopRequested = true;
    this._killRunning();
    if (this.closeApprovals) { try { this.closeApprovals(); } catch (e) { /* ignore */ } }
  }
}

module.exports = {
  ControlRules, ControlService, describeOrder, orderFromRecord, statusFromRecord,
  capText, runShellCommand,
};
