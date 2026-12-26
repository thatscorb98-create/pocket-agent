'use strict';
// Rook desktop main process: owns the window, the model calls, memory, files and tools.
// Plain JavaScript, no build step. Works on Windows 10 and 11 x64.

const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');
const { app, BrowserWindow, ipcMain, dialog, shell, clipboard, Notification, net, Tray, Menu, nativeImage } = require('electron');

const keysLib = require('../lib/keys');
const Endpoints = require('../lib/endpoints');
const Models = require('../lib/models');
const Agent = require('../lib/agent');
const Prompt = require('../lib/prompt');
const Memory = require('../lib/memory');
const Files = require('../lib/files');
const Readers = require('../lib/readers');
const Viewer = require('../lib/viewer');
const Tools = require('../lib/tools');
const GitHub = require('../lib/github');
const { SyncService } = require('../lib/sync-service');
const { SyncRules } = require('../lib/sync');
const Control = require('../lib/control');
const Delegation = require('../lib/delegation');
const Skills = require('../lib/skills');
const LocalModel = require('../lib/local-model');
const Updates = require('../lib/updates');
const WhatsNew = require('../lib/whats-new');
const Fallback = require('../lib/fallback');
const Timers = require('../lib/timers');
const Triggers = require('../lib/triggers');
const Lrw = require('../lib/lrw');
const LrwTools = require('../lib/lrw-tools');
const Dashboard = require('../lib/dashboard');
const Pages = require('../lib/pages');
const OwnEmail = require('../lib/own-email');
const Library = require('../lib/library');
const { LocationRules, PageRules } = Pages;

const VERSION = require('../../package.json').version;
const NORMAL = 'NORMAL';
const ABLITERATED = 'ABLITERATED';

let win = null;
let tray = null;
let isQuitting = false;
let mode = NORMAL;
let busy = false;
let abort = null;
const keys = keysLib.loadKeys();

function appDataDir() {
  // %APPDATA%/Rook on Windows (Electron appData is %APPDATA%).
  return path.join(app.getPath('appData'), 'Rook');
}
function docsDir() {
  return path.join(app.getPath('documents'), 'Rook');
}

const store = new Memory.MemoryFile(appDataDir());
const files = new Files.FileStore({
  docsDir: docsDir(),
  tempDir: path.join(appDataDir(), 'incognito_files'),
  incognito: () => mode === ABLITERATED,
});
const memory = new Memory.MemoryService(store, { incognito: () => mode === ABLITERATED });
const auth = new GitHub.GitHubAuth(path.join(appDataDir(), 'github.json'));
const localModel = new LocalModel.LocalModelStore(path.join(appDataDir(), 'local-model.json'));
const locationFile = path.join(appDataDir(), 'location.json');
const pageStore = new Pages.PageStore(path.join(appDataDir(), 'pages.json'));
function loadLocation() {
  try {
    const j = JSON.parse(fs.readFileSync(locationFile, 'utf8'));
    return { city: LocationRules.cleanCity(j && j.city) };
  } catch (e) { return { city: '' }; }
}
function saveLocation(city) {
  const clean = LocationRules.cleanCity(city);
  try {
    fs.mkdirSync(path.dirname(locationFile), { recursive: true });
    fs.writeFileSync(locationFile, JSON.stringify({ city: clean }), 'utf8');
  } catch (e) { /* a setting write failure never breaks the chat */ }
  return clean;
}

// Timers / reminders (piece 25). Saved in memory.json, fire only while Normal mode is on.
const timerService = new Timers.TimerService({
  store,
  incognito: () => mode === ABLITERATED,
  notify: ({ title, body }) => {
    try {
      if (!Notification.isSupported()) return;
      const n = new Notification({ title, body });
      n.on('click', () => {
        if (win && !win.isDestroyed()) { win.show(); win.focus(); }
      });
      n.show();
    } catch (e) { /* a notification failure must not break timers */ }
  },
});

// Update state lives in memory; Skip is remembered until a newer version appears.
const skippedFile = path.join(appDataDir(), 'update-skip.json');
let skippedVersion = Updates.readSkipped(skippedFile);
let pendingUpdate = false;
let updating = false;
let update = { available: false, version: '', size: 0, name: '', downloadUrl: '', phase: 'idle', received: 0, total: 0, error: '' };
// Auto update check throttle (piece 26): 10 minutes since last check, or 30 s away.
let lastUpdateCheckAt = 0;
let leftAt = 0;
let pendingUpdateEmit = false;

// "What's new" card after an update (piece 26). Notes are bundled, so it works offline.
const whatsNewFile = path.join(appDataDir(), 'whats-new.json');
let whatsNew = { show: false, version: VERSION, title: `What's new in Rook ${VERSION}`, notes: [] };
function initWhatsNew() {
  const seen = WhatsNew.readSeen(whatsNewFile);
  const card = WhatsNew.card(seen, VERSION, 'NORMAL');
  whatsNew = { show: card.show, version: card.version, title: card.title, notes: card.notes };
  // Record the version now so the card is one-time even if Rook is closed first.
  if (seen !== VERSION) WhatsNew.writeSeen(whatsNewFile, VERSION);
}
function publicWhatsNew() {
  if (mode === ABLITERATED) return { show: false, version: VERSION, title: '', notes: [] };
  return { show: !!whatsNew.show, version: whatsNew.version, title: whatsNew.title, notes: whatsNew.notes || [] };
}

// Chat history kept in memory for the open window. Normal is also saved to memory.json.
// Abliterated keeps nothing on disk and is wiped when you leave the mode or close the app.
const sessions = { [NORMAL]: [], [ABLITERATED]: [] };

function loadNormalSession() {
  const saved = memory.recentMessages(40);
  sessions[NORMAL] = saved.map((m) => ({ role: m.role, content: m.content, at: m.createdAt, attachments: [] }));
}
loadNormalSession();

// Shared memory sync (v0.2.0). Abliterated never pulls, pushes or writes sync files.
let lrwWorkspace = null;
let ownEmail = null;
const syncService = new SyncService({
  memoryFile: store,
  syncDir: path.join(appDataDir(), 'sync'),
  auth,
  key: keysLib.loadSyncKey() || SyncRules.FALLBACK_KEY,
  apiBase: process.env.ROOK_GITHUB_API_BASE || 'https://api.github.com',
  incognito: () => mode === ABLITERATED,
  onPulled: () => {
    if (mode !== NORMAL) return;
    loadNormalSession();
    if (lrwWorkspace && lrwWorkspace.pullFromSync()) sendEvent({ type: 'lrwUpdated' });
    if (ownEmail) {
      try {
        ownEmail.acceptSyncedRecord(syncService.ownEmailRecord()).catch(() => {});
      } catch (e) { /* ignore */ }
    }
    sendEvent({ type: 'sync', chat: displayItems(), handoffs: syncService.delegationRecords(), sync: syncService.status() });
  },
  onStatus: () => {
    if (mode !== NORMAL) return;
    sendEvent({ type: 'syncStatus', sync: syncService.status() });
  },
});

// Local Reach Workshop workspace (piece 27): separate memory file + shared sync record.
lrwWorkspace = new Lrw.LrwWorkspace({
  dir: path.join(appDataDir(), 'lrw'),
  files,
  syncService,
  incognito: () => mode === ABLITERATED,
});

// Piece 33: Rook's own AgentMail address. Abliterated never creates or uses an inbox.
ownEmail = new OwnEmail.OwnEmailService({
  key: keys.agentmail,
  filePath: path.join(appDataDir(), 'email.json'),
  incognito: () => mode === ABLITERATED,
  syncService,
});

// Piece 30: GitHub and webhook triggers. Abliterated never reads or writes them.
const GITHUB_API_BASE = process.env.ROOK_GITHUB_API_BASE || 'https://api.github.com';
const triggerService = new Triggers.TriggerService({
  filePath: path.join(appDataDir(), 'triggers.json'),
  isAbliterated: () => mode === ABLITERATED,
  workflows: () => Lrw.listWorkflows(lrwWorkspace.load()),
  fetchGithubEvents: async (owner, repo) => {
    const token = auth.token();
    if (!token) return { ok: false, error: 'GitHub is not connected. Sign in with GitHub in Settings first.' };
    try {
      const res = await fetch(`${GITHUB_API_BASE}/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/events?per_page=30`, {
        headers: { Authorization: 'Bearer ' + token, Accept: 'application/vnd.github+json', 'User-Agent': 'Rook-Desktop/0.14.0' },
        signal: AbortSignal.timeout(20000),
      });
      const body = await res.json().catch(() => null);
      if (!res.ok) return { ok: false, error: `GitHub error ${res.status}: ${(body && body.message) || 'request failed'}` };
      return { ok: true, events: Array.isArray(body) ? body : [] };
    } catch (e) { return { ok: false, error: 'GitHub is unreachable: ' + (e && e.message ? e.message : 'network error') }; }
  },
  fetchWebhookMessages: async (token, since) => {
    try {
      const res = await fetch(`${Triggers.NTFY_BASE}/${encodeURIComponent(token)}/json?poll=1&since=${encodeURIComponent(String(since))}`, { signal: AbortSignal.timeout(20000) });
      if (!res.ok) return { ok: false, error: 'Webhook relay returned HTTP ' + res.status };
      const text = await res.text();
      const messages = [];
      for (const line of text.split(/\r?\n/)) {
        if (!line.trim()) continue;
        try { messages.push(JSON.parse(line)); } catch (e) { /* skip bad line */ }
      }
      return { ok: true, messages };
    } catch (e) { return { ok: false, error: 'Webhook relay is unreachable: ' + (e && e.message ? e.message : 'network error') }; }
  },
  runInstruction: async (instruction, eventText) => {
    if (mode !== NORMAL) return { ok: false, error: Triggers.ABL_REFUSAL };
    if (busy || updating) return { ok: false, busy: true, error: 'Rook is busy with another task.' };
    const prompt = `Trigger instruction:\n${instruction}\n\nEvent details:\n${eventText}`;
    const r = await runTurn(prompt, [], false, {});
    return { ok: !!(r && r.ok !== false), text: (r && (r.text || r.error)) || 'Finished.', error: r && r.error };
  },
  runWorkflow: async (workflowId, eventText) => {
    if (mode !== NORMAL) return { ok: false, error: Triggers.ABL_REFUSAL };
    if (busy || updating) return { ok: false, busy: true, error: 'Rook is busy with another task.' };
    const ws = lrwWorkspace.load();
    const wf = Lrw.listWorkflows(ws).find((x) => x.id === workflowId);
    if (!wf) return { ok: false, error: 'That workflow no longer exists.' };
    let r;
    if (workflowId === 'money-loop') r = await runLrwTurn('trigger');
    else r = await runCustomWorkflow(workflowId);
    return { ok: !!(r && r.ok !== false), text: (r && (r.summary || r.text || r.error)) || 'Finished.', error: r && r.error };
  },
  onChange: (st) => {
    if (mode === NORMAL) sendEvent({ type: 'triggersUpdated', triggers: st });
  },
});

// Laptop control (v0.3.0). OFF by default; Abliterated blocks every step.
// One approval window at a time, with the exact command or full path.
const approvalWindows = new Map();

function closeApprovals() {
  for (const item of [...approvalWindows.values()]) {
    try { item.finish(false); } catch (e) { /* ignore */ }
  }
  approvalWindows.clear();
}

function askApproval(order, details) {
  if (mode === ABLITERATED) return Promise.resolve(false);
  return new Promise((resolve) => {
    const w = new BrowserWindow({
      parent: win && !win.isDestroyed() ? win : undefined,
      modal: !!(win && !win.isDestroyed()),
      width: 640,
      height: 520,
      minWidth: 480,
      minHeight: 380,
      resizable: false,
      minimizable: false,
      maximizable: false,
      alwaysOnTop: true,
      autoHideMenuBar: true,
      backgroundColor: '#05070C',
      title: 'Rook approval',
      webPreferences: {
        preload: path.join(__dirname, 'approval-preload.js'),
        contextIsolation: true,
        nodeIntegration: false,
        sandbox: false,
      },
    });
    w.setMenuBarVisibility(false);
    const key = w.webContents.id;
    let done = false;
    const finish = (answer) => {
      if (done) return;
      done = true;
      approvalWindows.delete(key);
      try { if (!w.isDestroyed()) w.close(); } catch (e) { /* ignore */ }
      resolve(answer === true);
    };
    approvalWindows.set(key, { win: w, details, finish });
    w.on('closed', () => {
      if (!done) { done = true; approvalWindows.delete(key); resolve(false); }
    });
    w.loadFile(path.join(__dirname, '..', 'renderer', 'approval.html'));
    w.once('ready-to-show', () => { try { w.show(); w.focus(); } catch (e) { /* ignore */ } });
  });
}

const controlService = new Control.ControlService({
  syncService,
  controlDir: path.join(appDataDir(), 'control'),
  incognito: () => mode === ABLITERATED,
  askApproval,
  approveActor: (() => { try { return os.userInfo().username || 'Corbin'; } catch (e) { return 'Corbin'; } })(),
  laptopName: os.hostname() || 'Windows laptop',
  version: VERSION,
  openUrl: async (url) => { await shell.openExternal(url); },
  closeApprovals: () => closeApprovals(),
  onChange: () => {
    if (mode !== NORMAL) return;
    sendEvent({ type: 'control', control: controlService.uiState() });
  },
});

function sendEvent(ev) {
  if (win && !win.isDestroyed()) win.webContents.send('rook:event', ev);
}

function publicUpdate() {
  return {
    available: !!update.available,
    version: update.version || '',
    size: update.size || 0,
    phase: update.phase || 'idle',
    received: update.received || 0,
    total: update.total || update.size || 0,
    error: update.error || '',
    scheduled: !!pendingUpdate,
    skippedVersion,
  };
}

function emitUpdate() {
  sendEvent({ type: 'update', update: publicUpdate() });
}

function emitUpdateQuietWhileBusy() {
  // Never put an update card in front of a running turn: show it when the turn ends.
  if (busy && update.available) { pendingUpdateEmit = true; return; }
  emitUpdate();
}

async function checkForUpdate() {
  if (updating) return { ok: true, update: publicUpdate() };
  if (mode === ABLITERATED) return { ok: true, update: publicUpdate() };
  const r = await Updates.checkForUpdate(VERSION);
  if (r.error) {
    update = { ...update, phase: 'check-error', error: r.error };
    if (!busy) emitUpdate();
    return { ok: false, error: r.error, update: publicUpdate() };
  }
  if (!r.available) {
    update = { available: false, version: '', size: 0, name: '', downloadUrl: '', phase: 'idle', received: 0, total: 0, error: '' };
    emitUpdateQuietWhileBusy();
    return { ok: true, upToDate: true, update: publicUpdate() };
  }
  if (skippedVersion && Updates.compareVersions(r.version, skippedVersion) <= 0) {
    update = { available: false, version: r.version, size: r.size, name: r.name, downloadUrl: r.downloadUrl, phase: 'skipped', received: 0, total: 0, error: '' };
    emitUpdateQuietWhileBusy();
    return { ok: true, skipped: true, update: publicUpdate() };
  }
  update = {
    available: true,
    version: r.version,
    size: r.size,
    name: r.name,
    downloadUrl: r.downloadUrl,
    phase: 'available',
    received: 0,
    total: r.size,
    error: '',
  };
  emitUpdateQuietWhileBusy();
  return { ok: true, update: publicUpdate() };
}

/** Automatic check on ready, focus, activate and second-instance, throttled and quiet. */
function maybeCheckForUpdate(reason) {
  if (mode === ABLITERATED) return;
  const okay = Updates.shouldCheck({
    lastCheckAt: lastUpdateCheckAt, leftAt, now: Date.now(), busy, updating, mode,
  });
  if (!okay) return;
  lastUpdateCheckAt = Date.now();
  checkForUpdate().catch(() => {});
}

function schedulePendingUpdate() {
  if (!pendingUpdate || busy || updating) return;
  pendingUpdate = false;
  setTimeout(() => { startUpdate(); }, 250);
}

async function startUpdate() {
  if (updating) return { ok: false, error: 'Rook is already updating.', update: publicUpdate() };
  if (!update.available || !update.downloadUrl) return { ok: false, error: 'No update is ready.', update: publicUpdate() };
  if (busy) {
    pendingUpdate = true;
    update = { ...update, phase: 'waiting', error: '' };
    emitUpdate();
    return { ok: true, scheduled: true, message: 'A job is running. Rook will update when the job finishes.', update: publicUpdate() };
  }
  updating = true;
  pendingUpdate = false;
  update = { ...update, phase: 'downloading', received: 0, total: update.size, error: '' };
  emitUpdate();
  const dir = path.join(appDataDir(), 'updates');
  const setupPath = path.join(dir, update.name || `Rook-Setup-${update.version}.exe`);
  const result = await Updates.downloadUpdate({
    url: update.downloadUrl,
    dest: setupPath,
    onProgress: (received, total) => {
      update.received = received;
      if (total) update.total = total;
      emitUpdate();
    },
  });
  if (!result.ok) {
    updating = false;
    update = { ...update, phase: 'error', error: result.error };
    emitUpdate();
    return { ok: false, error: result.error, update: publicUpdate() };
  }
  update = { ...update, phase: 'installing', received: result.bytes, total: result.bytes, error: '' };
  emitUpdate();
  let started;
  try {
    started = Updates.runInstaller({ setupPath: result.path, exePath: process.execPath });
  } catch (e) {
    started = { ok: false, error: 'Could not start the installer: ' + Updates.describeError(e) };
  }
  if (!started.ok) {
    updating = false;
    update = { ...update, phase: 'error', error: started.error };
    emitUpdate();
    return { ok: false, error: started.error, update: publicUpdate() };
  }
  setTimeout(() => { try { app.quit(); } catch (e) { /* ignore */ } }, 400);
  return { ok: true, installing: true, update: publicUpdate() };
}

function displayItems() {
  return sessions[mode].map((m) => ({ role: m.role, content: m.content, at: m.at || null }));
}

function state() {
  const localEp = localModel.endpoint();
  const st = keysLib.statusLines(keys, localEp);
  return {
    mode,
    version: VERSION,
    busy,
    chat: displayItems(),
    handoffs: mode === ABLITERATED ? [] : syncService.delegationRecords(),
    keys: st,
    localModel: localModel.info(),
    update: publicUpdate(),
    whatsNew: publicWhatsNew(),
    sync: syncService.status(),
    email: ownEmail ? ownEmail.getInfo() : { ok: true, off: mode === ABLITERATED, address: '', line: mode === ABLITERATED ? OwnEmail.ABL_OFF : '' },
    control: controlService.uiState(),
    paths: { memory: path.join(appDataDir(), 'memory.json'), rookFolder: docsDir(), incognitoFolder: path.join(appDataDir(), 'incognito_files'), syncFolder: path.join(appDataDir(), 'sync'), controlFolder: path.join(appDataDir(), 'control') },
  };
}

function systemFor(text, hasImages, lrw = false, locationBlock = '') {
  let base = mode === ABLITERATED ? Prompt.abliteratedSystem() : (lrw ? Prompt.lrwSystem(lrwWorkspace ? Lrw.summaryText(lrwWorkspace.load()) : '') : Prompt.normalSystem(memory.promptBlock(text)));
  if (hasImages) base += '\n\nA picture is attached to this message. Look only at that picture and answer from what is really visible: name what is there, read text, and describe what it looks like. If it is blurry or unclear, say so plainly. If the model refuses, say it refused. Never invent details that are not in the picture.';
  if (locationBlock) base += '\n\n' + locationBlock;
  return base;
}

function endpointsFor(hasImages) {
  if (hasImages) {
    const vision = Endpoints.forAttachments(keysLib.normalEndpoints(keys), true);
    if (vision.length) return vision;
  }
  const all = keysLib.endpointsForMode(mode, keys, localModel.endpoint());
  return Endpoints.forAttachments(all, hasImages);
}

function activeBots() {
  const db = store.load();
  return Array.isArray(db.bots) && db.bots.length ? db.bots : [{ id: 1, name: 'Rook', job: 'Primary bot.', archived: false }];
}

function makeDelegationOps(session, bot, depth, lineage, parentId) {
  return {
    delegate: (args) => session.delegate({
      ...args,
      callerBotId: Number(bot.id),
      callerName: String(bot.name || 'Rook'),
      depth,
      lineage,
      parentId: args.parentId || parentId || '',
    }),
    join: (args) => session.join(args),
  };
}

/** Runs one handed-out piece in the target bot's own chat with its own memory and tools. */
async function runDelegatedPiece(session, piece, depth, lineage, signal, parentId) {
  if (mode === ABLITERATED) throw new Error('Abliterated mode never runs handed-out pieces.');
  const db = store.load();
  const bot = (Array.isArray(db.bots) ? db.bots : []).find((b) => Number(b.id) === Number(piece.targetBotId));
  if (!bot || bot.archived) throw new Error(`Bot ${piece.targetName || piece.targetBotId} is no longer active.`);
  const targetMemory = new Memory.MemoryService(store, {
    incognito: () => mode === ABLITERATED,
    botId: Number(bot.id),
  });
  if (mode === ABLITERATED) throw new Error('Abliterated mode never runs handed-out pieces.');
  const taskMessage = Delegation.DelegationRules.contextMessage(piece.callerName, piece.task, piece.text, piece.files);
  const prior = targetMemory.recentMessages(20)
    .filter((m) => m.role === 'user' || m.role === 'assistant')
    .map((m) => ({ role: m.role, content: m.content, attachments: [] }));
  targetMemory.saveMessage('user', taskMessage);
  const history = [...prior, { role: 'user', content: taskMessage, attachments: [] }];
  const targetRunner = new Tools.ToolRunner({
    memory: targetMemory,
    files,
    readers: Readers,
    ownEmail,
    delegation: makeDelegationOps(session, { id: Number(bot.id), name: bot.name }, depth, lineage, parentId),
  });
  const eps = endpointsFor(false);
  if (!eps.length) throw new Error('No model key is available for a handed-out piece.');
  const out = await Agent.run({
    endpoints: eps,
    system: Prompt.delegatedSystem(bot, targetMemory.promptBlock(piece.task), piece.callerName, depth),
    history,
    tools: targetRunner,
    maxSteps: 8,
    chatImpl: Models.chat,
    signal,
        onStepStart: (label, info) => { if (mode === NORMAL) sendEvent({ type: 'botStep', botId: Number(bot.id), state: 'running', label, thinking: (info && info.thinking) || '' }); },
    onStepEnd: (label, ok, snippet, file, info) => { if (mode === NORMAL) sendEvent({ type: 'botStep', botId: Number(bot.id), state: ok ? 'done' : 'failed', label, text: (info && info.resultLine) || '' }); },
  });
  if (mode === ABLITERATED) throw new Error('Abliterated mode never stores handed-out pieces.');
  const result = String(out || '').trim();
  targetMemory.saveMessage('assistant', result);
  syncService.requestSync();
  return result;
}

async function runTurn(text, attachments, retry, opts = {}) {
  if (busy) return { ok: false, busy: true, error: 'Wait for the current task to finish first.' };
  const lrwMode = !!opts.lrwTrigger;
  const lrwStartedAt = Date.now();
  if (lrwMode && mode !== NORMAL) return { ok: false, error: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.' };
  const modelText = String(text || '').trim();
  const shownText = modelText;
  if (!modelText && (!attachments || attachments.length === 0)) return { ok: true };
  const activeMode = mode;
  const isNormal = activeMode === NORMAL;
  if (!retry && !lrwMode) sendEvent({ type: 'user', text: String(text || ''), attachments: (attachments || []).map((a) => a.name) });
  if (lrwMode && opts.notice) sendEvent({ type: 'lrwNotice', text: opts.notice });
  const eps = endpointsFor((attachments || []).some((a) => a.base64));
  if (eps.length === 0) {
    const msg = (attachments || []).some((a) => a.base64)
      ? 'I could not read that image: no model on this computer can take images. Check the Gemini key in this build.'
      : activeMode === ABLITERATED
        ? 'Abliterated mode needs its built-in Kitani key. This build has no Kitani key.'
        : 'This build has no built-in model key, so Normal mode cannot answer. Rebuild with the repo secrets set.';
    sessions[activeMode].push({ role: 'assistant', content: msg, error: true });
    sendEvent({ type: 'error', text: msg });
    return { ok: true };
  }

  const historySnapshot = sessions[activeMode]
    .filter((m) => !m.error && m.role)
    .map((m) => ({ role: m.role, content: m.content, attachments: m.attachments || [] }));
  historySnapshot.push({ role: 'user', content: modelText, attachments: attachments || [] });
  if (!retry) {
    sessions[activeMode].push({ role: 'user', content: String(text || ''), at: Date.now(), attachments: attachments || [] });
  }

  busy = true;
  abort = new AbortController();
  const taskId = isNormal ? memory.startTask(shownText || 'Read the attached file') : null;
  if (isNormal) memory.saveMessage('user', shownText || 'Read the attached file');

  let delegationSession = null;
  if (isNormal) {
    delegationSession = new Delegation.DelegationSession({
      bots: () => activeBots(),
      runPiece: (piece, depth, lineage, signal) => runDelegatedPiece(delegationSession, piece, depth, lineage, signal, piece.pieceId),
      publish: async (record) => {
        if (mode !== NORMAL) return;
        await syncService.upsertDelegation(record);
      },
      onChange: (record) => {
        if (mode !== NORMAL) return;
        sendEvent({ type: 'handoff', handoff: Delegation.DelegationRules.parseRecord(record) });
      },
      isNormal: () => activeMode === NORMAL && mode === NORMAL,
      isIncognito: () => mode === ABLITERATED,
    });
  }
  const locNeeded = LocationRules.needsLocation(modelText || shownText);
  const locCity = loadLocation().city || '';
  const locBlock = locNeeded ? (locCity ? LocationRules.contextLine(locCity) : LocationRules.unknownContextLine()) : '';
  const runner = new Tools.ToolRunner({
    memory,
    files,
    readers: Readers,
    timers: timerService,
    locationQuery: (q) => (locNeeded && locCity ? LocationRules.applyToQuery(q, locCity) : q),
    delegation: delegationSession ? makeDelegationOps(delegationSession, { id: 1, name: 'Rook' }, 0, [1], '') : null,
    lrw: lrwMode ? lrwWorkspace : null,
    keys,
    ownEmail,
    approve: (details) => askApproval(details && details.action, details),
    onFileMade: (file) => sendEvent({ type: 'file', name: path.basename(file), path: file }),
    openDemo: async (file, demo) => {
      const err = await shell.openPath(file);
      return err ? `Could not open demo page: ${err}` : `Demo page for ${demo && demo.lead ? demo.lead : ''} opened in the browser.`;
    },
    openFile: async (file) => {
      const err = await shell.openPath(file);
      return err ? `Could not open ${path.basename(file)}: ${err}` : `Opened ${path.basename(file)} with the default Windows app.`;
    },
  });

  const turnSteps = [];
  let modelOffer = false;
  try {
    let finalText = await Agent.run({
      endpoints: eps,
      system: systemFor(modelText, (attachments || []).some((a) => a.base64), lrwMode, locBlock),
      history: historySnapshot,
      tools: runner,
      maxSteps: lrwMode ? 24 : 12,
      chatImpl: Models.chat,
      signal: abort.signal,
      onOfferSkill: (v) => { modelOffer = v === true; },
      onDelta: (t) => sendEvent({ type: 'delta', text: t }),
      onStepStart: (label, info) => {
        if (isNormal) memory.touchTask(taskId, Memory.TASK_STATUS.WORKING, label);
        sendEvent({
          type: 'step', label, state: 'running',
          thinking: (info && info.thinking) || '', raw: (info && info.raw) || '',
        });
      },
      onStepEnd: (label, ok, snippet, file, info) => {
        turnSteps.push({ label, ok: !!ok });
        if (isNormal) memory.touchTask(taskId, Memory.TASK_STATUS.WORKING, label);
        sendEvent({
          type: 'step', label, state: ok ? 'done' : 'failed',
          text: (info && info.resultLine) || '',
          thinking: (info && info.thinking) || '',
          raw: (info && info.raw) || '',
          rawResult: (info && info.rawResult) || String(snippet || '').slice(0, 300),
        });
      },
      onModelSwitch: (line) => {
        // One plain step line: why the model changed. No raw error text.
        sendEvent({ type: 'step', label: line, state: 'running', thinking: '', raw: '', modelSwitch: true });
        sendEvent({ type: 'step', label: line, state: 'done', text: '', thinking: '', raw: '', modelSwitch: true });
      },
    });
    if (locNeeded) finalText = LocationRules.ensureLocationLine(finalText, locCity, true);
    const offer = Skills.shouldOfferSkill({
      isNormal,
      isError: false,
      text: finalText,
      offerSkill: modelOffer,
      turnSteps,
    });
    const meta = { job: shownText || modelText, steps: turnSteps.map((s) => s.label) };
    if (mode === activeMode) {
      sessions[activeMode].push({ role: 'assistant', content: finalText, at: Date.now(), offerSkill: offer });
      sendEvent({ type: 'final', text: finalText, offer, meta });
    }
    if (isNormal) {
      memory.saveMessage('assistant', finalText);
      memory.finishTask(taskId, Memory.TASK_STATUS.DONE, 'Answered.');
    }
    if (lrwMode) {
      try { const low = String(finalText || '').toLowerCase(); const failedRun = low.includes('stopped early') || low.startsWith('run failed') || low.includes('could not run'); await lrwWorkspace.recordRun({ trigger: opts.lrwTrigger, summary: finalText, durationMs: Date.now() - lrwStartedAt, status: failedRun ? 'failed' : 'done' }); } catch (e) { /* workspace file is best effort here */ }
      if (isNormal) sendEvent({ type: 'lrwUpdated' });
    }
    return { ok: true, text: finalText };
  } catch (e) {
    if (e && e.name === 'AbortError') {
      if (isNormal) memory.finishTask(taskId, Memory.TASK_STATUS.FAILED, 'Cancelled.');
      if (lrwMode && isNormal) { try { await lrwWorkspace.recordRun({ trigger: opts.lrwTrigger, summary: 'Stopped by Corbin.', durationMs: Date.now() - lrwStartedAt, status: 'failed' }); } catch (e2) {} }
      sendEvent({ type: 'error', text: 'Stopped.' });
      return { ok: false, error: 'Stopped by Corbin.' };
    }
    const err = (e && Fallback.isPlainFinal(e))
      ? String(e.message)
      : 'Model call failed: ' + (e && e.message ? e.message : 'unknown error');
    if (isNormal) memory.finishTask(taskId, Memory.TASK_STATUS.FAILED, err);
    if (lrwMode && isNormal) { try { await lrwWorkspace.recordRun({ trigger: opts.lrwTrigger, summary: 'Run failed: ' + err, durationMs: Date.now() - lrwStartedAt, status: 'failed' }); } catch (e2) {} sendEvent({ type: 'lrwUpdated' }); }
    if (mode === activeMode) {
      const list = sessions[activeMode];
      const last = list[list.length - 1];
      if (last && last.role === 'user' && last.content === String(text || '')) list.pop();
      sendEvent({ type: 'error', text: err });
    }
    return { ok: false, error: err };
  } finally {
    if (delegationSession) { try { await delegationSession.shutdown(); } catch (e) { /* ignore */ } }
    busy = false;
    abort = null;
    sendEvent({ type: 'done' });
    // Show an update that was found during the turn now that the turn is over.
    if (pendingUpdateEmit && !updating && mode === NORMAL) {
      pendingUpdateEmit = false;
      emitUpdate();
    }
    // Push after each finished Normal turn, the same as the phone.
    if (isNormal) syncService.requestSync();
    schedulePendingUpdate();
  }
}

function lrwNetworkOnline() {
  try { return typeof net.isOnline === 'function' ? net.isOnline() : true; } catch (e) { return true; }
}

/** Starts one LRW run through the same step list as any other turn. */
async function runLrwTurn(trigger) {
  if (mode !== NORMAL) return { ok: false, error: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.' };
  if (busy || updating) return { ok: false, error: 'Wait for the current task to finish first.' };
  const ws = lrwWorkspace.load();
  const notice = trigger === 'auto' ? Lrw.autoStartLine(ws) : 'Local Reach Workshop run started.';
  return runTurn('Run the Local Reach Workshop money loop now.', [], false, { lrwTrigger: trigger || 'manual', notice });
}

/** Schedule check: due, Normal, idle and online only. Never on a cold start without network. */
function maybeAutoStartLrw() {
  if (mode !== NORMAL || busy || updating || abort) return false;
  if (!lrwNetworkOnline()) return false;
  const ws = lrwWorkspace.load();
  if (!Lrw.isDue(ws)) return false;
  runLrwTurn('auto').catch(() => {});
  return true;
}

/** Runs a custom workflow's plain steps where a real tool exists. No send or charge without approval. */
async function runCustomWorkflow(id) {
  const ws0 = lrwWorkspace.load();
  const wf0 = Lrw.listWorkflows(ws0).find((x) => x.id === id);
  if (!wf0) return { ok: false, error: 'That workflow was not found.' };
  const started = Date.now();
  const runner = new Tools.ToolRunner({
    memory, files, readers: Readers, keys, lrw: lrwWorkspace, ownEmail,
    approve: (details) => askApproval(details && details.action, details),
    openDemo: async (file, demo) => { const err = await shell.openPath(file); return err ? `Could not open demo: ${err}` : `Demo for ${demo && demo.lead ? demo.lead : ''} opened.`; },
  });
  const results = [];
  await lrwWorkspace.update((w) => { for (const n of w.workflows.find((x) => x.id === id).nodes) { if (n.enabled) { n.status = 'waiting'; n.detail = ''; } } });
  sendEvent({ type: 'lrwUpdated' });
  let stopped = false;
  for (const node of wf0.nodes) {
    if (!node.enabled) {
      await lrwWorkspace.update((w) => { Lrw.setWorkflowNode(w, id, node.id, 'skipped', 'Step is off'); });
      sendEvent({ type: 'lrwUpdated' });
      continue;
    }
    const t0 = Date.now();
    await lrwWorkspace.update((w) => { Lrw.setWorkflowNode(w, id, node.id, 'running', 'Running now'); });
    sendEvent({ type: 'lrwUpdated' });
    let status = 'done';
    let detail = '';
    try {
      if (node.type === 'search_web') {
        const r = await LrwTools.run(runner, 'web_search', { query: node.instruction || node.label, max_results: 5 });
        status = r && r.ok ? 'done' : 'failed';
        detail = r ? String(r.text).split('\n').filter(Boolean)[0].slice(0, 160) : 'No result';
      } else if (node.type === 'open_demo') {
        const r = await LrwTools.run(runner, 'lrw_open_demo', {});
        status = r && r.ok ? 'done' : 'failed';
        detail = r ? String(r.text).slice(0, 160) : 'No demo';
      } else if (node.type === 'wait_yes') {
        status = 'waiting';
        detail = 'Waiting for your yes';
        stopped = true;
      } else if (node.type === 'payment_link') {
        const m = String(node.instruction || '').match(/\$?\s*(\d+(?:\.\d{1,2})?)/);
        const amount = m ? m[1] : '349';
        const r = await LrwTools.run(runner, 'stripe_payment_link', { amount, description: node.instruction || node.label });
        status = r && r.ok ? 'done' : 'failed';
        detail = r ? String(r.text).slice(0, 160) : 'No result';
      } else if (node.type === 'mail_draft') {
        status = 'skipped';
        detail = 'Run this step in a Local Reach Workshop run';
      } else {
        status = 'skipped';
        detail = 'Run this step in chat';
      }
    } catch (err) {
      status = 'failed';
      detail = Keys.maskSecrets(err && err.message ? err.message : 'step failed', keys).slice(0, 160);
    }
    results.push(`${node.label}: ${status}${detail ? ' — ' + detail : ''}`);
    await lrwWorkspace.update((w) => { Lrw.setWorkflowNode(w, id, node.id, status, detail, Date.now() - t0); });
    sendEvent({ type: 'lrwUpdated' });
    if (stopped) break;
  }
  const summary = results.join(' | ').slice(0, 390) || 'Finished.';
  await lrwWorkspace.recordWorkflowRun(id, summary, Date.now() - started);
  sendEvent({ type: 'lrwUpdated' });
  return { ok: true, summary };
}

function registerIpc() {
  ipcMain.handle('rook:init', () => state());

  ipcMain.handle('rook:setMode', (e, { mode: wanted }) => {
    const next = wanted === ABLITERATED ? ABLITERATED : NORMAL;
    if (next === mode) return { ok: true, ...state() };
    if (busy) return { ok: false, error: 'Wait for the current task to finish first.' };
    const leaving = mode === ABLITERATED;
    const hadTemp = leaving && files.hasTempFiles();
    if (next === ABLITERATED) {
      // Abliterated never controls the laptop: close any approval card and stop a running order.
      mode = next;
      closeApprovals();
      controlService.onAbliterated();
      files.wipeTemp();
      whatsNew = { ...whatsNew, show: false };
      update = { ...update, available: false, phase: update.phase === 'skipped' ? 'skipped' : 'idle' };
    } else {
      mode = next;
    }
    if (leaving) {
      sessions[ABLITERATED] = [];
      files.wipeTemp();
    }
    // Abliterated never fires or arms timers; leaving it re-arms and fires anything due.
    timerService.onModeChange(next === NORMAL);
    if (next === NORMAL) {
      maybeCheckForUpdate('mode');
      if (ownEmail) ownEmail.ensureInbox().catch(() => {});
    }
    return { ok: true, wipedTemp: hadTemp && next === NORMAL, ...state() };
  });

  ipcMain.handle('rook:send', async (e, { text, attachments, retry }) => {
    if (updating) return { ok: false, error: 'Rook is updating. Wait for it to finish first.' };
    if (busy) return { ok: false, error: 'Wait for the current task to finish first.' };
    if (retry) {
      // Remove the last assistant answer (and the step rows the UI drops) before running again.
      const list = sessions[mode];
      for (let i = list.length - 1; i >= 0; i--) {
        if (list[i].role === 'assistant') { list.splice(i, 1); break; }
      }
    } else {
      if (retry) {
        // The last user turn stays in history; only the old answer was removed above.
      }
    }
    return runTurn(text, attachments || [], !!retry);
  });

  ipcMain.handle('rook:stop', () => {
    if (abort) { try { abort.abort(); } catch (e) { /* ignore */ } }
    return { ok: true };
  });

  ipcMain.handle('rook:memory', () => {
    const inc = mode === ABLITERATED;
    const db = store.load();
    const facts = memory.facts().map((f) => ({ id: f.id, text: f.text, learnedAt: f.learnedAt, source: f.source }));
    const tasks = memory.openTasks().map((t) => ({ id: t.id, text: t.text, status: t.status, done: t.done, updatedAt: t.updatedAt }));
    const bots = inc ? [] : (db.bots || []).map((b) => ({ id: b.id, name: b.name, job: b.job, color: b.color, archived: !!b.archived, createdAt: b.createdAt }));
    const skills = inc ? [] : (db.skills || []).map((x) => ({ id: x.id, botId: x.botId, name: x.name, whenToUse: x.whenToUse, steps: x.steps, updatedAt: x.updatedAt }));
    const chats = syncService.chatsSummary();
    const handoffs = inc ? [] : syncService.delegationRecords();
    const listedFiles = files.newestFirst().map((f) => ({ name: path.basename(f), path: f, bytes: fs.statSync(f).size, createdAt: fs.statSync(f).mtimeMs }));
    const fileRecords = inc ? [] : (Array.isArray(db.files) ? db.files : []);
    return { facts, tasks, bots, skills, chats, handoffs, files: listedFiles, fileRecords, path: path.join(appDataDir(), 'memory.json'), syncFolder: path.join(appDataDir(), 'sync'), incognito: inc };
  });

  ipcMain.handle('rook:library', () => {
    if (mode === ABLITERATED) return { ok: true, incognito: true, items: [], bots: [] };
    const db = store.load();
    const bots = (db.bots || []).map((b) => ({ id: b.id, name: b.name, color: b.color, archived: !!b.archived }));
    return { ok: true, incognito: false, items: syncService.libraryItems(), bots };
  });
  ipcMain.handle('rook:libraryPin', async (e, { id, pinned } = {}) => syncService.libraryPin(id, !!pinned));
  ipcMain.handle('rook:libraryRename', async (e, { id, title } = {}) => syncService.libraryRename(id, title));
  ipcMain.handle('rook:libraryDelete', async (e, { id } = {}) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Library is off in Abliterated mode.' };
    return syncService.libraryDelete(id);
  });

  ipcMain.handle('rook:botChat', (e, { botId }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Bot chats are off in Abliterated mode.' };
    const bot = activeBots().find((b) => Number(b.id) === Number(botId));
    if (!bot) return { ok: false, error: 'That bot is not in the bot list yet. Sync with the phone first.' };
    const botMemory = new Memory.MemoryService(store, { incognito: () => false, botId: Number(bot.id) });
    const messages = botMemory.recentMessages(100).map((m) => ({ id: m.id, role: m.role, content: m.content, createdAt: m.createdAt }));
    const handoffs = syncService.delegationRecords().filter((h) => Number(h.callerBotId) === Number(bot.id) || Number(h.targetBotId) === Number(bot.id));
    return { ok: true, bot: { id: Number(bot.id), name: bot.name || 'Bot', job: bot.job || '' }, messages, handoffs };
  });

  ipcMain.handle('rook:saveSkill', (e, { name, steps, whenToUse }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Skills are off in Abliterated mode. Nothing is saved.' };
    const r = memory.saveSkill(name, steps, { whenToUse: whenToUse || '' });
    if (!r.ok) return { ok: false, error: r.message.replace(/^Error: /, '') };
    syncService.requestSync();
    return { ok: true, skill: r.skill, message: r.message };
  });

  ipcMain.handle('rook:deleteFact', (e, { id }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Memory is off in Abliterated mode.' };
    const ok = memory.deleteFact(Number(id));
    if (ok) syncService.requestSync();
    return { ok };
  });

  ipcMain.handle('rook:syncNow', async () => {
    await syncService.syncNow();
    return { ok: true, sync: syncService.status() };
  });

  ipcMain.handle('rook:controlSet', async (e, { enabled }) => {
    if (mode === ABLITERATED) return { ok: false, error: Control.ControlRules.ABLITERATED_LINE, control: controlService.uiState() };
    const r = await controlService.setEnabled(!!enabled);
    return { ...r, control: controlService.uiState() };
  });

  ipcMain.handle('rook:controlStop', async () => {
    if (mode === ABLITERATED) return { ok: false, error: Control.ControlRules.ABLITERATED_LINE, control: controlService.uiState() };
    const r = await controlService.stop('Stopped on the laptop.');
    return { ...r, control: controlService.uiState() };
  });

  ipcMain.handle('rook:githubSignIn', async () => {
    if (mode === ABLITERATED) return { ok: false, error: 'Sync is off in Abliterated mode.' };
    if (syncService.signedIn()) {
      await syncService.pull();
      return { ok: true, login: syncService.login(), sync: syncService.status() };
    }
    const flow = new GitHub.GitHubDeviceFlow();
    const result = await GitHub.signInWithDeviceFlow({
      flow,
      auth,
      apiBase: process.env.ROOK_GITHUB_API_BASE || 'https://api.github.com',
      openUrl: async (url) => { await shell.openExternal(url); },
      onCode: (code) => sendEvent({ type: 'githubCode', userCode: code.userCode, verificationUri: code.verificationUri }),
    });
    if (result.ok) {
      await syncService.pull();
      sendEvent({ type: 'sync', chat: mode === NORMAL ? displayItems() : [], handoffs: mode === NORMAL ? syncService.delegationRecords() : [], sync: syncService.status() });
    }
    return { ...result, sync: syncService.status() };
  });

  ipcMain.handle('rook:settings', () => ({ ...state(), memoryPath: path.join(appDataDir(), 'memory.json') }));

  ipcMain.handle('rook:updateCheck', async () => checkForUpdate());

  ipcMain.handle('rook:whatsNewClose', () => {
    whatsNew = { ...whatsNew, show: false };
    return { ok: true, whatsNew: publicWhatsNew() };
  });

  ipcMain.handle('rook:updateStart', async () => startUpdate());

  ipcMain.handle('rook:updateSkip', () => {
    if (update.version) {
      skippedVersion = update.version;
      Updates.writeSkipped(skippedFile, skippedVersion);
      update = { ...update, available: false, phase: 'skipped' };
      emitUpdate();
    }
    return { ok: true, update: publicUpdate() };
  });

  ipcMain.handle('rook:localModelTest', async (e, { baseUrl, model }) => {
    if (busy || updating) return { ok: false, error: 'Wait for the current task to finish first.' };
    const b = String(baseUrl == null ? '' : baseUrl).trim();
    const m = String(model == null ? '' : model).trim();
    const ep = Endpoints.local(b, m);
    if (!ep) {
      const error = (!b || !m)
        ? 'Fill in the base URL and model name first.'
        : 'Base URL must start with http:// or https://.';
      localModel.setResult({ baseUrl: b, model: m, ok: false, error });
      return { ok: false, error, localModel: localModel.info() };
    }
    busy = true;
    try {
      const reply = await Models.chat(
        ep,
        'You are a connection check. Reply with the single word OK.',
        [{ role: 'user', content: 'Reply with the single word OK.' }],
        { signal: AbortSignal.timeout(30000), nonStream: true }
      );
      const text = String(reply).trim();
      localModel.setResult({ baseUrl: b, model: m, ok: true, reply: text });
      return { ok: true, reply: text, model: `${ep.displayName} (${ep.model})`, localModel: localModel.info() };
    } catch (err) {
      const error = err && err.message ? err.message : 'The local model call failed.';
      localModel.setResult({ baseUrl: b, model: m, ok: false, error });
      return { ok: false, error, localModel: localModel.info() };
    } finally {
      busy = false;
      schedulePendingUpdate();
    }
  });

  ipcMain.handle('rook:checkConnection', async () => {
    if (busy || updating) return { ok: false, error: 'Wait for the current task to finish first.' };
    const eps = endpointsFor(false);
    if (eps.length === 0) return { ok: false, error: 'No model is set for this mode in this build.' };
    const ep = eps[0];
    busy = true;
    try {
      const reply = await Models.chat(ep, 'You are a connection check. Reply with the single word OK.', [{ role: 'user', content: 'Connection check. Reply with the single word OK.' }], { signal: AbortSignal.timeout(45000) });
      return { ok: true, reply: String(reply).trim(), model: `${ep.displayName} (${ep.model})`, mode };
    } catch (e) {
      return { ok: false, error: e && e.message ? e.message : 'The model call failed.' };
    } finally {
      busy = false;
      schedulePendingUpdate();
    }
  });

  ipcMain.handle('rook:openFile', async (e, { path: filePath }) => {
    if (!filePath || !files.isInside(filePath) || !fs.existsSync(filePath)) return { ok: false, error: 'That file is not in Rook\'s folder.' };
    const err = await shell.openPath(filePath);
    return err ? { ok: false, error: err } : { ok: true };
  });

  ipcMain.handle('rook:fileView', async (e, { path: filePath }) => {
    if (!filePath || !files.isInside(filePath) || !fs.existsSync(filePath) || !fs.statSync(filePath).isFile()) return { ok: false, error: 'That file is not in Rook\'s folder.' };
    return Viewer.viewFile(filePath);
  });

  ipcMain.handle('rook:fileDataUrl', async (e, { path: filePath }) => {
    if (!filePath || !files.isInside(filePath) || !fs.existsSync(filePath) || !fs.statSync(filePath).isFile()) return { ok: false, error: 'That file is not in Rook\'s folder.' };
    const name = path.basename(filePath);
    const ext = path.extname(name).slice(1).toLowerCase();
    if (!['png', 'jpg', 'jpeg', 'webp', 'gif'].includes(ext)) return { ok: false, error: 'That file is not a picture.' };
    if (fs.statSync(filePath).size > 8 * 1024 * 1024) return { ok: false, error: 'That picture is too large to preview.' };
    try {
      const b64 = fs.readFileSync(filePath).toString('base64');
      return { ok: true, dataUrl: `data:${Files.mimeFor(name)};base64,${b64}` };
    } catch (err) {
      return { ok: false, error: 'Could not read that picture.' };
    }
  });

  ipcMain.handle('rook:pickAttachments', async () => {
    const res = await dialog.showOpenDialog(win, {
      title: 'Attach files for Rook',
      properties: ['openFile', 'multiSelections'],
      filters: [
        { name: 'Readable files', extensions: ['txt', 'md', 'csv', 'tsv', 'json', 'log', 'xlsx', 'pdf', 'docx', 'png', 'jpg', 'jpeg', 'webp', 'gif'] },
        { name: 'All files', extensions: ['*'] },
      ],
    });
    if (res.canceled || !res.filePaths.length) return { ok: true, attachments: [], errors: [] };
    const attachments = [];
    const errors = [];
    for (const p of res.filePaths.slice(0, 6)) {
      const r = await Readers.attachmentForChat(p);
      if (r.error) errors.push(r.error);
      else if (r.attachment) {
        attachments.push(r.attachment);
        if (r.kind === 'IMAGE') {
          try {
            const saved = files.saveSharedBytes(path.basename(p), fs.readFileSync(p));
            if (saved.ok) {
              sendEvent({ type: 'file', name: path.basename(saved.file), path: saved.file });
              if (mode === NORMAL) {
                const db = store.load();
                if (!Array.isArray(db.files)) db.files = [];
                if (!db.files.some((f) => f.name === path.basename(saved.file))) {
                  db.files.push({ name: path.basename(saved.file), botId: 1, createdAt: Date.now() });
                  store.save();
                  syncService.requestSync();
                }
              }
            }
          } catch (e) { /* still send the picture */ }
        }
      }
    }
    return { ok: true, attachments, errors };
  });

  ipcMain.handle('rook:openUrl', async (e, { url }) => {
    const raw = String(url || '').trim();
    if (!/^https?:\/\//i.test(raw)) return { ok: false, error: 'Only http and https links can open.' };
    try { await shell.openExternal(raw); return { ok: true }; } catch (err) { return { ok: false, error: 'Could not open the link.' }; }
  });

  ipcMain.handle('rook:copy', (e, { text }) => {
    clipboard.writeText(String(text || ''));
    return { ok: true };
  });

  ipcMain.handle('rook:timers', () => {
    if (mode === ABLITERATED) return { incognito: true, timers: [] };
    return { incognito: false, timers: timerService.uiList() };
  });

  ipcMain.handle('rook:timerToggle', (e, { id }) => {
    const idNum = Number(id);
    if (!Number.isFinite(idNum)) return { ok: false, error: 'That timer is not valid.' };
    const t = store.timer(idNum);
    if (!t) return { ok: false, error: 'That timer no longer exists.' };
    const r = t.enabled ? timerService.pause(idNum) : timerService.resume(idNum);
    return { ok: !!r.ok, message: r.message, error: r.ok ? '' : r.message, timers: mode === ABLITERATED ? [] : timerService.uiList() };
  });

  ipcMain.handle('rook:timerDelete', (e, { id }) => {
    const r = timerService.cancel(Number(id));
    return { ok: !!r.ok, message: r.message, error: r.ok ? '' : r.message, timers: mode === ABLITERATED ? [] : timerService.uiList() };
  });

  ipcMain.handle('rook:timerTest', (e, { id }) => {
    const r = timerService.testNow(Number(id));
    return { ok: !!r.ok, message: r.message, error: r.ok ? '' : r.message };
  });

  ipcMain.handle('rook:lrwGet', () => {
    if (mode === ABLITERATED) return { ok: true, off: true, line: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.' };
    const ws = lrwWorkspace.load();
    return { ok: true, off: false, workspace: ws, money: Lrw.moneyView(ws), summary: Lrw.summaryText(ws), file: lrwWorkspace.filePath };
  });

  ipcMain.handle('rook:lrwDashboard', () => {
    if (mode === ABLITERATED) return { ok: true, off: true, line: 'Abliterated mode: the Local Reach Workshop dashboard is off. Nothing is read or written.' };
    const ws = lrwWorkspace.load();
    return { ok: true, off: false, workspace: ws, dashboard: Dashboard.computeDashboard(ws) };
  });

  ipcMain.handle('rook:dashboardDetail', (e, { key }) => {
    if (mode === ABLITERATED) return { ok: false, off: true, error: 'Abliterated mode: the Local Reach Workshop dashboard is off. Nothing is read or written.' };
    const ws = lrwWorkspace.load();
    return { ok: true, detail: Dashboard.dashboardDetail(ws, String(key || ''), Dashboard.computeDashboard(ws)) };
  });

  ipcMain.handle('rook:lrwSetSchedule', async (e, { time }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.' };
    const r = await lrwWorkspace.setScheduleTime(time);
    if (r.ok) sendEvent({ type: 'lrwUpdated' });
    return r;
  });

  ipcMain.handle('rook:lrwRunNow', async () => {
    if (mode === ABLITERATED) return { ok: false, error: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.' };
    return runLrwTurn('manual');
  });

  ipcMain.handle('rook:lrwApproveSend', async (e, { id }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Abliterated mode: Mail is off. Nothing is sent or saved.' };
    if (busy || updating) return { ok: false, error: 'Wait for the current task to finish first.' };
    const ws = lrwWorkspace.load();
    const draft = (ws.drafts || []).find((d) => d.id === id);
    if (!draft) return { ok: false, error: 'That draft was not found.' };
    let fromAddress = String(draft.from || '').trim();
    if (!fromAddress && ownEmail) {
      const inbox = await ownEmail.ensureInbox();
      if (inbox.ok) fromAddress = inbox.address;
    }
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(String(draft.to || ''))) {
      const route = draft.contactRoute ? `Real contact route (${draft.contactType || 'contact'}): ${draft.contactRoute}` : 'No real contact route was found in the listing.';
      const details = {
        title: 'Approve draft for contact', action: 'lrw_contact',
        asked: `Draft for ${draft.lead || 'the lead'}: ${draft.subject || '(no subject)'}`,
        detail: `From: ${fromAddress || '(no address yet)'}\nTo: no email yet\nSubject: ${draft.subject || ''}\n\n${draft.text || ''}\n\n${route}\n\nThis email goes out as Corbin, from Rook's own address.`,
        extra: 'Nothing is sent automatically. Approve marks this draft ready for you to call or use the real contact route. Deny leaves it pending.',
      };
      const yes = await askApproval(details.asked, details);
      if (!yes) return { ok: false, error: 'Denied. Nothing was sent.' };
      await lrwWorkspace.update((w) => {
        const d = w.drafts.find((x) => x.id === id);
        if (d) d.status = 'ready_to_contact';
        Lrw.setWorkflowNode(w, 'money-loop', 'approval', 'done', draft.contactRoute ? `Approved contact route: ${draft.contactRoute}` : 'Approved by Corbin');
      });
      sendEvent({ type: 'lrwUpdated' });
      return { ok: true, message: `Approved. Nothing was sent. ${route}` };
    }
    const runner = new Tools.ToolRunner({
      memory, files, readers: Readers, keys, lrw: lrwWorkspace, ownEmail,
      approve: (details) => askApproval(details && details.action, details),
    });
    const r = await LrwTools.run(runner, 'mail_send', { to: draft.to, subject: draft.subject, text: draft.text });
    if (r && r.ok) {
      await lrwWorkspace.update((w) => { const d = w.drafts.find((x) => x.id === id); if (d && !d.from && fromAddress) d.from = fromAddress; });
      sendEvent({ type: 'lrwUpdated' });
    }
    if (r && r.ok) {
      await lrwWorkspace.update((w) => {
        const d = w.drafts.find((x) => x.id === id);
        if (d) d.status = 'sent';
      });
      sendEvent({ type: 'lrwUpdated' });
    }
    return { ok: !!(r && r.ok), message: r ? r.text : 'Nothing was sent.', error: r && !r.ok ? r.text : '' };
  });

  ipcMain.handle('rook:lrwOpenDemo', async (e, { file }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.' };
    const target = file && path.isAbsolute(String(file)) ? String(file) : path.join(docsDir(), path.basename(String(file || '')));
    if (!file || !files.isInside(target) || !fs.existsSync(target)) return { ok: false, error: 'That demo page was not found in Rook\'s folder.' };
    const err = await shell.openPath(target);
    return err ? { ok: false, error: err } : { ok: true };
  });

  ipcMain.handle('rook:workflowsGet', () => {
    if (mode === ABLITERATED) return { ok: true, off: true, line: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.', workflows: [] };
    const ws = lrwWorkspace.load();
    return { ok: true, off: false, workflows: Lrw.listWorkflows(ws), legacy: ws.workflow };
  });

  ipcMain.handle('rook:workflowSave', async (e, { workflow }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Abliterated mode: Workflows are off. Nothing is saved.' };
    if (!workflow || typeof workflow !== 'object') return { ok: false, error: 'No workflow given.' };
    const ws = lrwWorkspace.load();
    const id = String(workflow.id || '');
    const exists = (ws.workflows || []).some((x) => x.id === id) || (!id && false);
    let saved;
    await lrwWorkspace.update((w) => {
      saved = exists ? Lrw.updateWorkflow(w, id, workflow) : Lrw.addWorkflow(w, { ...workflow, id: workflow.id || undefined });
      if (!exists && !id) saved = w.workflows[w.workflows.length - 1];
      if (saved && saved.id === 'money-loop') Lrw.syncLegacyWorkflow(w, saved);
    });
    sendEvent({ type: 'lrwUpdated' });
    return { ok: true, workflow: saved, workflows: Lrw.listWorkflows(lrwWorkspace.load()) };
  });

  ipcMain.handle('rook:workflowDelete', async (e, { id }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Abliterated mode: Workflows are off. Nothing is saved.' };
    let ok = false;
    await lrwWorkspace.update((w) => { ok = Lrw.deleteWorkflow(w, id); });
    if (ok) sendEvent({ type: 'lrwUpdated' });
    return { ok, error: ok ? '' : 'That workflow cannot be deleted.' };
  });

  ipcMain.handle('rook:workflowToggle', async (e, { id, enabled }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Abliterated mode: Workflows are off. Nothing is saved.' };
    let wf = null;
    await lrwWorkspace.update((w) => { wf = Lrw.updateWorkflow(w, id, { enabled: enabled !== false }); });
    if (wf) sendEvent({ type: 'lrwUpdated' });
    return { ok: !!wf, workflow: wf, error: wf ? '' : 'That workflow was not found.' };
  });

  ipcMain.handle('rook:workflowRun', async (e, { id }) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.' };
    if (busy || updating) return { ok: false, error: 'Wait for the current task to finish first.' };
    const ws = lrwWorkspace.load();
    const wf = Lrw.listWorkflows(ws).find((x) => x.id === id);
    if (!wf) return { ok: false, error: 'That workflow was not found.' };
    if (!wf.enabled) return { ok: false, error: 'Turn this workflow on first.' };
    if (id === 'money-loop') return runLrwTurn('manual');
    return runCustomWorkflow(id);
  });

  ipcMain.handle('rook:locationGet', () => ({ ok: true, city: loadLocation().city || '' }));
  ipcMain.handle('rook:locationSet', (e, { city } = {}) => ({ ok: true, city: saveLocation(city) }));
  ipcMain.handle('rook:pagesList', () => (mode === ABLITERATED ? { ok: true, pages: [] } : { ok: true, pages: pageStore.all() }));
  ipcMain.handle('rook:pagesRemove', async (e, { id } = {}) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Share is off in Abliterated mode.' };
    const page = pageStore.all().find((p) => p.id === id);
    if (!page) return { ok: false, error: 'That page is not in the saved list.' };
    const service = new Pages.PagesService({ token: auth.token(), base: process.env.ROOK_GITHUB_API_BASE || 'https://api.github.com' });
    const out = await Pages.removePage(page, service);
    if (out.error) { pageStore.upsert(out); return { ok: false, error: out.error, page: out }; }
    pageStore.remove(page.id);
    return { ok: true, removed: true, page: out };
  });
  ipcMain.handle('rook:pagesShare', async (e, { text } = {}) => {
    if (mode === ABLITERATED) return { ok: false, error: 'Share is off in Abliterated mode. No page is made or published.' };
    const clean = String(text || '').trim();
    if (!clean) return { ok: false, error: 'There is nothing to share.' };
    const draft = Pages.makeDraft(clean, Date.now(), keys);
    pageStore.upsert(draft);
    const service = new Pages.PagesService({ token: auth.token(), base: process.env.ROOK_GITHUB_API_BASE || 'https://api.github.com' });
    const out = await Pages.publishDraft(draft, service, Date.now(), keys);
    pageStore.upsert(out);
    if (!out.published) return { ok: false, error: out.error || 'Could not publish the page. The content is saved on this laptop.', page: out };
    try {
      await syncService.recordLibraryItem({ botId: 1, kind: 'page', title: Library.titleFromText(clean), ref: out.url, preview: out.url, createdAt: Date.now() });
    } catch (e) { /* library record is best effort; the page itself is saved */ }
    const opts = {
      type: 'info',
      title: 'Page published',
      message: 'Public link:\n' + out.url + '\n\nAnyone with this link can open the page.',
      detail: 'The link is shown only here to you. A saved copy is in %APPDATA%/Rook/pages.json.',
      buttons: ['Copy link', 'Remove page', 'Close'],
      defaultId: 0,
      cancelId: 2,
      noLink: true,
    };
    let choice;
    try { choice = win && !win.isDestroyed() ? await dialog.showMessageBox(win, opts) : await dialog.showMessageBox(opts); }
    catch (err) { return { ok: true, page: out }; }
    if (choice.response === 0) {
      clipboard.writeText(out.url);
      return { ok: true, page: out, copied: true };
    }
    if (choice.response === 1) {
      const removed = await Pages.removePage(out, service);
      if (removed.error) { pageStore.upsert(removed); return { ok: false, error: removed.error, page: removed }; }
      pageStore.remove(out.id);
      return { ok: true, removed: true, page: removed };
    }
    return { ok: true, page: out };
  });

  ipcMain.handle('rook:emailGet', async () => {
    if (mode === ABLITERATED) return { ok: true, off: true, address: '', line: OwnEmail.ABL_OFF };
    if (!ownEmail) return { ok: true, off: false, address: '', line: OwnEmail.UNAVAILABLE };
    let info = ownEmail.getInfo();
    if (!info.address) {
      const out = await ownEmail.ensureInbox();
      info = ownEmail.getInfo();
      if (!out.ok) info.line = OwnEmail.UNAVAILABLE;
    }
    return info;
  });

  ipcMain.handle('rook:appSettingsGet', () => {
    let startWithWindows = false;
    try { if (process.platform === 'win32') startWithWindows = !!app.getLoginItemSettings().openAtLogin; } catch (e) { startWithWindows = false; }
    return { ok: true, platform: process.platform, startWithWindows, trayActive: !!tray, version: VERSION };
  });

  ipcMain.handle('rook:startWithWindowsSet', (e, { enabled }) => {
    if (process.platform !== 'win32') return { ok: false, error: 'Start with Windows is only available on Windows.' };
    try {
      app.setLoginItemSettings({ openAtLogin: !!enabled, args: ['--hidden'] });
      return { ok: true, startWithWindows: !!app.getLoginItemSettings().openAtLogin };
    } catch (err) {
      return { ok: false, error: 'Could not change the start with Windows setting.' };
    }
  });

  // Piece 30: trigger setup, private webhook link and event checks.
  ipcMain.handle('rook:triggersList', () => {
    if (mode === ABLITERATED) return { ok: true, ...triggerService.state() };
    const ws = lrwWorkspace.load();
    return { ...triggerService.state(), workflows: Lrw.listWorkflows(ws), githubSignedIn: auth.signedIn() };
  });
  ipcMain.handle('rook:triggersSave', (e, { trigger }) => {
    if (mode === ABLITERATED) return { ok: false, error: Triggers.ABL_REFUSAL };
    const ws = lrwWorkspace.load();
    return triggerService.saveTrigger({ ...(trigger || {}), workflows: Lrw.listWorkflows(ws) });
  });
  ipcMain.handle('rook:triggersDelete', (e, { id }) => triggerService.deleteTrigger(String(id || '')));
  ipcMain.handle('rook:triggersToggle', (e, { id, enabled }) => triggerService.setEnabled(String(id || ''), !!enabled));
  ipcMain.handle('rook:triggersWebhookCreate', (e, payload) => {
    if (mode === ABLITERATED) return { ok: false, error: Triggers.ABL_REFUSAL };
    const ws = lrwWorkspace.load();
    const p = payload && typeof payload === 'object' ? { ...payload, workflows: Lrw.listWorkflows(ws) } : payload;
    return triggerService.createWebhook(p);
  });
  ipcMain.handle('rook:triggersWebhookRotate', () => triggerService.rotateWebhook());
  ipcMain.handle('rook:triggersWebhookOff', () => triggerService.webhookOff());
  ipcMain.handle('rook:triggersPollNow', async () => {
    if (mode === ABLITERATED) return { ok: false, error: Triggers.ABL_REFUSAL, ...triggerService.state() };
    return triggerService.poll();
  });
  ipcMain.handle('rook:triggersGithubRepos', async () => {
    if (mode === ABLITERATED) return { ok: false, error: Triggers.ABL_REFUSAL, repos: [] };
    const token = auth.token();
    if (!token) return { ok: false, error: 'GitHub is not connected. Sign in with GitHub in Settings first.', repos: [] };
    try {
      const res = await fetch(`${GITHUB_API_BASE}/user/repos?sort=updated&per_page=50`, {
        headers: { Authorization: 'Bearer ' + token, Accept: 'application/vnd.github+json', 'User-Agent': 'Rook-Desktop/0.14.0' },
        signal: AbortSignal.timeout(20000),
      });
      const body = await res.json().catch(() => null);
      if (!res.ok) return { ok: false, error: `GitHub error ${res.status}: ${(body && body.message) || 'request failed'}`, repos: [] };
      const repos = (Array.isArray(body) ? body : []).map((r) => ({ fullName: String(r.full_name || ''), private: !!r.private, defaultBranch: String(r.default_branch || 'main') })).filter((r) => r.fullName);
      return { ok: true, repos };
    } catch (e) { return { ok: false, error: 'GitHub is unreachable: ' + (e && e.message ? e.message : 'network error'), repos: [] }; }
  });

  ipcMain.handle('rookApproval:get', (e) => {
    const item = approvalWindows.get(e.sender.id);
    return item ? item.details : null;
  });

  ipcMain.on('rookApproval:answer', (e, approve) => {
    const item = approvalWindows.get(e.sender.id);
    if (item) item.finish(approve === true);
  });
}

let syncTimer = null;
let controlTimer = null;
let lrwTimer = null;
let triggersTimer = null;
let triggersStarting = false;
function startTriggersTimer() {
  if (triggersTimer) return;
  const tick = () => {
    if (mode !== NORMAL || triggersStarting) return;
    triggersStarting = true;
    triggerService.poll().catch(() => {}).finally(() => { triggersStarting = false; });
  };
  triggersTimer = setInterval(tick, Triggers.GITHUB_POLL_MS);
  if (triggersTimer.unref) triggersTimer.unref();
  setTimeout(tick, 2000);
}
function stopTriggersTimer() {
  if (triggersTimer) { clearInterval(triggersTimer); triggersTimer = null; }
}
function startControlTimer() {
  if (controlTimer) return;
  // Control tick checks Abliterated and signed-in first, and does nothing when the switch is off.
  const tick = () => { controlService.tick().catch(() => {}); };
  controlTimer = setInterval(tick, Control.ControlRules.POLL_MS);
  if (controlTimer.unref) controlTimer.unref();
  setTimeout(tick, 500);
}
function stopControlTimer() {
  if (controlTimer) { clearInterval(controlTimer); controlTimer = null; }
}

function startSyncTimer() {
  if (syncTimer) return;
  syncTimer = setInterval(() => {
    if (win && !win.isDestroyed() && win.isFocused()) syncService.pull();
  }, SyncRules.INTERVAL_MS);
  if (syncTimer.unref) syncTimer.unref();
}
function stopSyncTimer() {
  if (syncTimer) { clearInterval(syncTimer); syncTimer = null; }
}

function startLrwTimer() {
  if (lrwTimer) return;
  lrwTimer = setInterval(() => {
    maybeAutoStartLrw();
  }, 60000);
  if (lrwTimer.unref) lrwTimer.unref();
  setTimeout(() => { maybeAutoStartLrw(); }, 1500);
}

function createWindow() {
  win = new BrowserWindow({
    width: 1040,
    height: 860,
    minWidth: 430,
    minHeight: 620,
    title: 'Rook',
    backgroundColor: '#05070C',
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
    },
  });
  win.setMenuBarVisibility(false);
  win.loadFile(path.join(__dirname, '..', 'renderer', 'index.html'));
  win.on('close', (e) => {
    if (!isQuitting && tray) { e.preventDefault(); win.hide(); }
  });
  // Pull on open and on a short interval while the window is in front.
  win.on('focus', () => {
    leftAt = 0;
    syncService.pull();
    maybeAutoStartLrw();
    startSyncTimer();
    maybeCheckForUpdate('focus');
  });
  win.on('blur', () => { stopSyncTimer(); leftAt = Date.now(); });
  win.on('closed', () => { stopSyncTimer(); leftAt = Date.now(); win = null; });
  if (process.argv.includes('--hidden')) { try { win.hide(); } catch (e) { /* ignore */ } }
  syncService.pull();
  startControlTimer();
}

function createTray() {
  if (tray) return;
  try {
    let icon = nativeImage.createEmpty();
    try {
      const p = path.join(__dirname, '..', 'renderer', 'tray.png');
      if (fs.existsSync(p)) icon = nativeImage.createFromPath(p);
    } catch (e) { /* empty icon fallback */ }
    tray = new Tray(icon);
    tray.setToolTip('Rook');
    tray.setContextMenu(Menu.buildFromTemplate([
      { label: 'Open Rook', click: () => { if (win && !win.isDestroyed()) { win.show(); win.focus(); } else createWindow(); } },
      { label: 'Run Local Reach Workshop now', click: () => { runLrwTurn('manual').catch(() => {}); } },
      { type: 'separator' },
      { label: 'Quit Rook', click: () => { isQuitting = true; app.quit(); } },
    ]));
    tray.on('click', () => { if (win && !win.isDestroyed()) { win.show(); win.focus(); } else createWindow(); });
  } catch (e) { tray = null; }
}

app.setName('Rook');
if (process.platform === 'win32') app.setAppUserModelId('com.corbin.rook.desktop');

// One Rook window: a second launch or shortcut focuses the open window and checks updates (throttled).
const gotSingleLock = app.requestSingleInstanceLock();
if (!gotSingleLock) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (win && !win.isDestroyed()) {
      if (win.isMinimized()) win.restore();
      win.show();
      win.focus();
    } else if (app.isReady()) {
      createWindow();
    }
    maybeCheckForUpdate('second-instance');
  });
}

// Abliterated mode deletes its temp files and history when the app exits. Nothing is saved to memory.
app.on('before-quit', () => {
  isQuitting = true;
  if (lrwTimer) { clearInterval(lrwTimer); lrwTimer = null; }
  stopTriggersTimer();
  syncService.stop();
  stopSyncTimer();
  stopControlTimer();
  timerService.stop();
  try { controlService.shutdown(); } catch (e) { /* ignore */ }
  if (mode === ABLITERATED) {
    try { files.wipeTemp(); } catch (e) { /* ignore */ }
    sessions[ABLITERATED] = [];
  } else {
    try { memory.logSession(); } catch (e) { /* ignore */ }
  }
});

app.whenReady().then(() => {
  if (!gotSingleLock) return;
  registerIpc();
  initWhatsNew();
  createTray();
  createWindow();
  startLrwTimer();
  startTriggersTimer();
  // Re-arm saved timers on every app start so they survive restarts.
  timerService.start();
  // Check for updates on app ready (throttled, never during a turn or a download).
  maybeCheckForUpdate('ready');
  if (mode === NORMAL && ownEmail) ownEmail.ensureInbox().catch(() => {});
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
    if (win && !win.isDestroyed()) { win.show(); win.focus(); }
    maybeCheckForUpdate('activate');
  });
});

app.on('window-all-closed', () => {
  if (tray) return;
  if (process.platform !== 'darwin') app.quit();
});
