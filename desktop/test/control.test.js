'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { tmpDirs } = require('./helpers');
const { SyncStore, SyncRules } = require('../src/lib/sync');
const { readActivity, writeActivity, appendActivity, LOG_LIMIT } = require('../src/lib/control-log');
const { ControlService, ControlRules, describeOrder, orderFromRecord, statusFromRecord, capText } = require('../src/lib/control');

function hashDir(dir) {
  if (!fs.existsSync(dir)) return [];
  return fs.readdirSync(dir).sort().map((name) => {
    const f = path.join(dir, name);
    if (!fs.statSync(f).isFile()) return null;
    return name + ' ' + crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex');
  }).filter(Boolean);
}

function sleep(ms) { return new Promise((r) => setTimeout(r, ms)); }

async function waitFor(fn, ms = 3000) {
  const start = Date.now();
  while (Date.now() - start < ms) {
    if (fn()) return true;
    await sleep(10);
  }
  return false;
}

function makeHarness(t, opts = {}) {
  const store = new SyncStore(path.join(t.userData, 'sync'));
  const controlDir = path.join(t.userData, 'control');
  const state = { now: opts.nowStart || 100000, inc: false };
  const sync = {
    deviceId: 'dlaptop01',
    store,
    signedIn: () => true,
    syncNow: async () => ({ ok: true }),
    applyLocal: async (fn) => fn(store),
  };
  const service = new ControlService({
    syncService: sync,
    controlDir,
    incognito: () => state.inc,
    clock: () => state.now,
    askApproval: opts.askApproval || (async () => true),
    approveActor: 'Corbin',
    laptopName: 'TEST-LAPTOP',
    heartbeatMs: 1,
    logLimit: opts.logLimit || LOG_LIMIT,
    ...opts,
  });
  return { store, controlDir, sync, service, state };
}

function putOrder(store, order) {
  const id = ControlRules.ORDER_PREFIX + order.orderId;
  const rec = {
    id, updatedAt: order.createdAt, deleted: false,
    data: {
      control: 'order', orderId: order.orderId, action: order.action, status: 'pending',
      createdAt: order.createdAt, requestedBy: 'phone', ...order,
    },
  };
  const records = new Map(store.read('tasks').map((r) => [r.id, r]));
  records.set(id, rec);
  store.write('tasks', [...records.values()]);
  return id;
}

function taskRecord(store, id) {
  return store.read('tasks').find((r) => r.id === id);
}

// Run a JS file instead of inline `node -e` text so the same command works through Windows cmd.exe.
function nodeScript(t, name, content) {
  const script = path.join(t.userData, name);
  fs.writeFileSync(script, content, 'utf8');
  return `"${process.execPath}" "${script}"`;
}

async function settle(service, ms = 3000) {
  await waitFor(() => !service._runningPromise && !service._runningOrder, ms);
  await sleep(15);
}

test('activity log writer and reader: last 200 lines, fields kept, damaged lines skipped', () => {
  const t = tmpDirs();
  try {
    const file = path.join(t.userData, 'control', 'activity.log');
    for (let i = 0; i < 205; i++) {
      appendActivity(file, { at: 1000 + i, asked: `ask ${i}`, ran: `ran ${i}`, result: `result ${i}`, approvedBy: 'Corbin' });
    }
    const got = readActivity(file);
    assert.equal(got.length, LOG_LIMIT);
    assert.equal(got[0].asked, 'ask 5');
    assert.equal(got[grepLast(got)].approvedBy, 'Corbin');
    assert.equal(got[got.length - 1].asked, 'ask 204');
    assert.equal(got[0].at, 1005);
    // Reader skips a damaged line without losing the rest.
    fs.appendFileSync(file, 'not json\n', 'utf8');
    assert.equal(readActivity(file).length, LOG_LIMIT);
    // Reader honors a smaller limit.
    assert.deepEqual(readActivity(file, 2).map((e) => e.asked), ['ask 203', 'ask 204']);
    // Missing file is empty, never throws.
    assert.deepEqual(readActivity(path.join(t.userData, 'nope.log')), []);
    // writeActivity trims.
    writeActivity(file, got.slice(-3), 2);
    assert.deepEqual(readActivity(file).map((e) => e.asked), ['ask 203', 'ask 204']);
  } finally { t.cleanup(); }
});

function grepLast(list) { return list.length - 1; }

test('approval card has exact command or full path, approve runs and posts result and log', async () => {
  const t = tmpDirs();
  try {
    const folder = path.join(t.userData, 'folder');
    fs.mkdirSync(folder);
    fs.writeFileSync(path.join(folder, 'alpha.txt'), 'hello');
    fs.mkdirSync(path.join(folder, 'sub'));
    const calls = [];
    const h = makeHarness(t, {
      askApproval: async (order, details) => { calls.push(details); return true; },
    });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const id = putOrder(h.store, { orderId: 'o1', action: 'list_folder', path: folder, createdAt: h.state.now });
    await h.service.tick();
    await settle(h.service);
    assert.equal(calls.length, 1);
    assert.equal(calls[0].detail, folder, 'approval shows the full folder path');
    const rec = taskRecord(h.store, id);
    assert.equal(rec.data.status, 'done');
    assert.equal(rec.data.output.includes('alpha.txt'), true);
    assert.equal(rec.data.output.includes('sub/'), true);
    assert.match(rec.data.approvedBy, /Approved by Corbin on laptop/);
    const log = readActivity(h.service.logFile);
    assert.equal(log.length, 1);
    assert.deepEqual(Object.keys(log[0]).filter((k) => ['at', 'asked', 'ran', 'result', 'approvedBy'].includes(k)).length, 5);
    assert.equal(log[0].asked, `List folder: ${folder}`);
    assert.match(log[0].ran, /Listed/);
    assert.match(log[0].result, /Listed 2 items/);
    assert.equal(log[0].approvedBy, 'Approved by Corbin on laptop');
  } finally { t.cleanup(); }
});

test('run_command approval shows exact command; write_file shows full path; read_file and open actions work', async () => {
  const t = tmpDirs();
  try {
    const target = path.join(t.userData, 'made.txt');
    const seen = [];
    const appCalls = [];
    const urlCalls = [];
    const h = makeHarness(t, {
      askApproval: async (order, details) => { seen.push(details); return true; },
      openApp: async (a) => { appCalls.push(a); },
      openUrl: async (u) => { urlCalls.push(u); },
    });
    await h.service.setEnabled(true);
    let now = h.state.now + 10;
    const o1 = putOrder(h.store, { orderId: 'c1', action: 'run_command', command: 'echo exact-command-123', createdAt: now });
    now += 10; h.state.now = now;
    const o2 = putOrder(h.store, { orderId: 'w1', action: 'write_file', path: target, content: 'laptop file text', createdAt: now });
    now += 10; h.state.now = now;
    const o3 = putOrder(h.store, { orderId: 'r1', action: 'read_file', path: target, createdAt: now });
    now += 10; h.state.now = now;
    const o4 = putOrder(h.store, { orderId: 'a1', action: 'open_app', app: 'notepad.exe', createdAt: now });
    now += 10; h.state.now = now;
    const o5 = putOrder(h.store, { orderId: 'u1', action: 'open_url', url: 'https://example.com/page', createdAt: now });
    await h.service.tick();
    await waitFor(() => taskRecord(h.store, o5) && taskRecord(h.store, o5).data.status === 'done', 5000);
    await settle(h.service);
    assert.equal(seen.find((d) => d.action === 'run_command').detail, 'echo exact-command-123');
    assert.equal(seen.find((d) => d.action === 'write_file').detail, target);
    assert.equal(seen.find((d) => d.action === 'read_file').detail, target);
    assert.equal(fs.readFileSync(target, 'utf8'), 'laptop file text');
    assert.equal(taskRecord(h.store, o1).data.status, 'done');
    assert.match(taskRecord(h.store, o1).data.output, /exact-command-123/);
    assert.equal(taskRecord(h.store, o2).data.status, 'done');
    assert.match(taskRecord(h.store, o3).data.output, /laptop file text/);
    assert.deepEqual(appCalls, ['notepad.exe']);
    assert.deepEqual(urlCalls, ['https://example.com/page']);
    assert.equal(readActivity(h.service.logFile).length, 5);
  } finally { t.cleanup(); }
});

test('deny runs nothing, posts denied back, and is never retried silently', async () => {
  const t = tmpDirs();
  try {
    let asked = 0;
    let ran = 0;
    const h = makeHarness(t, {
      askApproval: async () => { asked++; return false; },
      execCommand: async () => { ran++; return { status: 'done', code: 0, output: 'bad' }; },
    });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const id = putOrder(h.store, { orderId: 'deny1', action: 'run_command', command: 'echo should-not-run', createdAt: h.state.now });
    await h.service.tick();
    await settle(h.service);
    const rec = taskRecord(h.store, id);
    assert.equal(rec.data.status, 'denied');
    assert.equal(rec.data.result, 'Denied on the laptop. Nothing ran.');
    assert.equal(rec.data.ran, 'Nothing');
    assert.equal(rec.data.approvedBy, 'Denied on laptop');
    assert.equal(ran, 0, 'denied command never ran');
    assert.equal(asked, 1);
    // Another tick must not ask again for the same denied order.
    h.state.now += 10;
    await h.service.tick();
    await settle(h.service);
    assert.equal(asked, 1, 'denied order is not retried');
    assert.equal(ran, 0);
    const log = readActivity(h.service.logFile);
    assert.equal(log.length, 1);
    assert.equal(log[0].result, 'Denied on the laptop. Nothing ran.');
    assert.equal(log[0].ran, 'Nothing');
  } finally { t.cleanup(); }
});

test('default switch is OFF: order does nothing and shows off; old order stays dead after switching on', async () => {
  const t = tmpDirs();
  try {
    const folder = path.join(t.userData, 'folder');
    fs.mkdirSync(folder);
    fs.writeFileSync(path.join(folder, 'one.txt'), '1');
    const asked = [];
    const h = makeHarness(t, { askApproval: async (o, d) => { asked.push(d); return true; } });
    assert.equal(h.service.uiState().enabled, false, 'control is OFF by default');
    assert.match(h.service.uiState().line, /OFF/);
    h.state.now += 10;
    const oldId = putOrder(h.store, { orderId: 'off1', action: 'list_folder', path: folder, createdAt: h.state.now });
    await h.service.tick();
    await settle(h.service);
    assert.equal(asked.length, 0, 'off shows no approval card');
    assert.equal(taskRecord(h.store, oldId).data.status, 'pending', 'off leaves the order untouched');
    assert.equal(fs.existsSync(h.service.logFile), false, 'off does not log an action');
    const status = h.store.read('tasks').find((r) => r.id.startsWith(ControlRules.STATUS_PREFIX));
    assert.equal(status.data.enabled, false, 'phone can see the switch is off');
    assert.equal(status.data.laptopName, 'TEST-LAPTOP');
    // Turning the switch on later must not run an order that was sent while off.
    h.state.now += 100;
    await h.service.setEnabled(true);
    await h.service.tick();
    await settle(h.service);
    assert.equal(asked.length, 0, 'order from while-off is skipped after enabling');
    assert.equal(taskRecord(h.store, oldId).data.status, 'pending');
    // A new order after enabling works.
    h.state.now += 10;
    const newId = putOrder(h.store, { orderId: 'on1', action: 'list_folder', path: folder, createdAt: h.state.now });
    await h.service.tick();
    await settle(h.service);
    assert.equal(asked.length, 1);
    assert.equal(taskRecord(h.store, newId).data.status, 'done');
  } finally { t.cleanup(); }
});

test('unsupported actions are refused before approval; only the six allowed actions run', async () => {
  const t = tmpDirs();
  try {
    let asked = 0;
    const h = makeHarness(t, { askApproval: async () => { asked++; return true; } });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const id = putOrder(h.store, { orderId: 'bad1', action: 'registry_write', path: 'HKLM\\Software', createdAt: h.state.now });
    await h.service.tick();
    await settle(h.service);
    assert.equal(asked, 0, 'not allowed action never reaches approval');
    const rec = taskRecord(h.store, id);
    assert.equal(rec.data.status, 'denied');
    assert.match(rec.data.result, /not allowed/i);
    assert.deepEqual(ControlRules.ACTIONS, ['list_folder', 'read_file', 'write_file', 'run_command', 'open_app', 'open_url']);
  } finally { t.cleanup(); }
});

test('commands run one at a time', async () => {
  const t = tmpDirs();
  try {
    let active = 0;
    let maxActive = 0;
    const ran = [];
    const h = makeHarness(t, {
      askApproval: async () => true,
      execCommand: async (cmd) => {
        active++;
        maxActive = Math.max(maxActive, active);
        ran.push(cmd);
        await sleep(80);
        active--;
        return { status: 'done', code: 0, output: 'ok ' + cmd };
      },
    });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const a = putOrder(h.store, { orderId: 'q1', action: 'run_command', command: 'first', createdAt: h.state.now });
    h.state.now += 1;
    const b = putOrder(h.store, { orderId: 'q2', action: 'run_command', command: 'second', createdAt: h.state.now });
    await h.service.tick();
    await waitFor(() => taskRecord(h.store, b).data.status === 'done', 4000);
    await settle(h.service);
    assert.equal(maxActive, 1, 'never two commands at once');
    assert.deepEqual(ran, ['first', 'second']);
    assert.equal(taskRecord(h.store, a).data.status, 'done');
    assert.equal(taskRecord(h.store, b).data.status, 'done');
  } finally { t.cleanup(); }
});

test('timeout stops a long command and reports timeout', async () => {
  const t = tmpDirs();
  try {
    const h = makeHarness(t, { timeoutMs: 500 });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const slow = nodeScript(t, 'slow-timeout.js', 'setTimeout(function () { console.log("late"); }, 8000);\n');
    const id = putOrder(h.store, { orderId: 'to1', action: 'run_command', command: slow, createdAt: h.state.now });
    const start = Date.now();
    await h.service.tick();
    await waitFor(() => taskRecord(h.store, id).data.status === 'timeout', 5000);
    const elapsed = Date.now() - start;
    assert.equal(taskRecord(h.store, id).data.status, 'timeout');
    assert.match(taskRecord(h.store, id).data.result, /timed out/i);
    assert.ok(elapsed < 2500, `timeout should end the command quickly (took ${elapsed} ms)`);
    const log = readActivity(h.service.logFile);
    assert.match(log[log.length - 1].result, /timed out/i);
  } finally { t.cleanup(); }
});

test('output is capped at the configured length', async () => {
  const t = tmpDirs();
  try {
    const h = makeHarness(t, { maxOutput: 200 });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const big = nodeScript(t, 'big-output.js', 'console.log("x".repeat(20000));\n');
    const id = putOrder(h.store, { orderId: 'cap1', action: 'run_command', command: big, createdAt: h.state.now });
    await h.service.tick();
    await waitFor(() => taskRecord(h.store, id).data.status === 'done', 5000);
    const out = taskRecord(h.store, id).data.output;
    assert.ok(out.length <= 200 + 100, `output capped (length ${out.length})`);
    assert.match(out, /output cut at 200 characters/);
    assert.equal(out.startsWith('x'.repeat(50)), true);
  } finally { t.cleanup(); }
});

test('Stop kills the running command, refuses new orders, and switch off/on clears it', async () => {
  const t = tmpDirs();
  try {
    let asked = 0;
    const h = makeHarness(t, { askApproval: async () => { asked++; return true; } });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const slow1 = nodeScript(t, 'slow-stop.js', 'setTimeout(function () { console.log("late"); }, 8000);\n');
    const runId = putOrder(h.store, { orderId: 'long1', action: 'run_command', command: slow1, createdAt: h.state.now });
    await h.service.tick();
    await waitFor(() => !!h.service._runningChild, 2000);
    assert.ok(h.service._runningChild, 'command started');
    h.state.now += 10;
    await h.service.stop('Stopped on the laptop.');
    await waitFor(() => taskRecord(h.store, runId).data.status === 'stopped', 3000);
    await settle(h.service);
    assert.equal(taskRecord(h.store, runId).data.status, 'stopped');
    assert.match(taskRecord(h.store, runId).data.result, /stopped/i);
    // New orders are refused while stopped, with no approval card and nothing run.
    h.state.now += 10;
    const refused = putOrder(h.store, { orderId: 'afterstop', action: 'run_command', command: 'echo nope', createdAt: h.state.now });
    await h.service.tick();
    await settle(h.service);
    assert.equal(asked, 1, 'only the first long command was approved');
    assert.equal(taskRecord(h.store, refused).data.status, 'stopped');
    assert.equal(taskRecord(h.store, refused).data.ran, 'Nothing');
    assert.match(taskRecord(h.store, refused).data.result, /Turn the switch off and on again/);
    // Switch off then on clears the stop latch.
    h.state.now += 10;
    await h.service.setEnabled(false);
    assert.equal(h.service.uiState().stopped, false);
    h.state.now += 10;
    await h.service.setEnabled(true);
    h.state.now += 10;
    const freshly = putOrder(h.store, { orderId: 'fresh1', action: 'run_command', command: 'echo fresh', createdAt: h.state.now });
    await h.service.tick();
    await waitFor(() => taskRecord(h.store, freshly).data.status === 'done', 3000);
    await settle(h.service);
    assert.equal(taskRecord(h.store, freshly).data.status, 'done');
    assert.match(taskRecord(h.store, freshly).data.output, /fresh/);
  } finally { t.cleanup(); }
});

test('Stop sent from the phone stops the running command on the next tick', async () => {
  const t = tmpDirs();
  try {
    let asked = 0;
    const h = makeHarness(t, { askApproval: async () => { asked++; return true; } });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const slow2 = nodeScript(t, 'slow-phone-stop.js', 'setTimeout(function () {}, 8000);\n');
    const runId = putOrder(h.store, { orderId: 'long2', action: 'run_command', command: slow2, createdAt: h.state.now });
    await h.service.tick();
    await waitFor(() => !!h.service._runningChild, 2000);
    // The phone writes a stop record into the shared store.
    h.state.now += 10;
    putOrder(h.store, { orderId: 'unused', action: 'run_command', command: 'echo never', createdAt: h.state.now });
    const stopRec = { id: ControlRules.STOP_PREFIX + 'dphone', updatedAt: h.state.now, deleted: false, data: { control: 'stop', stopAt: h.state.now, requestedBy: 'phone' } };
    const records = new Map(h.store.read('tasks').map((r) => [r.id, r]));
    records.set(stopRec.id, stopRec);
    h.store.write('tasks', [...records.values()]);
    await h.service.tick();
    await waitFor(() => taskRecord(h.store, runId).data.status === 'stopped', 3000);
    await settle(h.service);
    assert.equal(taskRecord(h.store, runId).data.status, 'stopped');
    const st = h.store.read('tasks').find((r) => r.id.startsWith(ControlRules.STATUS_PREFIX));
    assert.equal(st.data.stopped, true);
    // The other pending order was not run because Stop blocked new orders.
    const other = h.store.read('tasks').find((r) => r.data && r.data.orderId === 'unused');
    assert.ok(!other || other.data.status === 'stopped' || other.data.status === 'pending');
    assert.equal(asked, 1);
  } finally { t.cleanup(); }
});

test('Abliterated reads, sends, runs and logs nothing: store and log hashes stay the same', async () => {
  const t = tmpDirs();
  try {
    let asked = 0;
    let ran = 0;
    const h = makeHarness(t, {
      askApproval: async () => { asked++; return true; },
      execCommand: async () => { ran++; return { status: 'done', code: 0, output: 'bad' }; },
    });
    await h.service.setEnabled(true);
    h.state.now += 10;
    const beforeId = putOrder(h.store, { orderId: 'pre1', action: 'run_command', command: 'echo before', createdAt: h.state.now });
    await h.service.tick();
    await settle(h.service);
    assert.equal(taskRecord(h.store, beforeId).data.status, 'done');
    // Put a pending order in the store, then enter Abliterated.
    h.state.now += 10;
    putOrder(h.store, { orderId: 'secret1', action: 'run_command', command: 'echo secret', createdAt: h.state.now });
    const storeBefore = hashDir(path.join(t.userData, 'sync'));
    const controlBefore = hashDir(h.controlDir);
    const syncBeforeCalls = { asked, ran };
    h.state.inc = true;
    h.state.now += 100;
    const ui = h.service.uiState();
    assert.equal(ui.abliterated, true);
    assert.equal(ui.enabled, false);
    assert.deepEqual(ui.entries, []);
    assert.match(ui.line, /Abliterated/);
    const t1 = await h.service.tick();
    assert.equal(t1.skipped, true);
    const en = await h.service.setEnabled(true);
    assert.equal(en.skipped, true);
    const st = await h.service.stop('phone');
    assert.equal(st.skipped, true);
    h.service.onAbliterated();
    await sleep(30);
    assert.deepEqual(hashDir(path.join(t.userData, 'sync')), storeBefore, 'sync store files unchanged in Abliterated');
    assert.deepEqual(hashDir(h.controlDir), controlBefore, 'activity log and control state unchanged in Abliterated');
    assert.equal(asked, syncBeforeCalls.asked, 'no approval card in Abliterated');
    assert.equal(ran, syncBeforeCalls.ran, 'nothing ran in Abliterated');
    assert.equal(taskRecord(h.store, ControlRules.ORDER_PREFIX + 'secret1').data.status, 'pending');
  } finally { t.cleanup(); }
});

test('helper rules: capText, describeOrder and status parsing', () => {
  assert.equal(capText('abc', 100), 'abc');
  const cut = capText('x'.repeat(500), 100);
  assert.ok(cut.length > 100 && cut.length < 220);
  assert.match(cut, /output cut at 100 characters/);
  const o = orderFromRecord({ id: 'ctl-order-1', updatedAt: 5, data: { orderId: '1', action: 'run_command', command: 'whoami', createdAt: 5 } });
  assert.equal(describeOrder(o).detail, 'whoami');
  const s = statusFromRecord({ id: 'ctl-status-L', updatedAt: 9, data: { laptopName: 'Corbs-Laptop', enabled: true, stopped: false, lastAction: 'List folder: C:\\', lastResult: 'Listed 3 items.', lastSeen: 9 } });
  assert.equal(s.laptopName, 'Corbs-Laptop');
  assert.equal(s.enabled, true);
  assert.equal(s.lastResult, 'Listed 3 items.');
});
