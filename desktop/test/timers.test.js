'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { tmpDirs } = require('./helpers');
const M = require('../src/lib/memory');
const Files = require('../src/lib/files');
const Readers = require('../src/lib/readers');
const Tools = require('../src/lib/tools');
const Prompt = require('../src/lib/prompt');
const Timers = require('../src/lib/timers');
const { TimerRules, TimerService } = Timers;

// Fixed local "now": Friday 25 December 2026, 10:00 local.
const NOW = new Date(2026, 11, 25, 10, 0, 0, 0).getTime();

function fakeScheduler() {
  let seq = 1;
  const jobs = new Map();
  return {
    jobs,
    setTimer(fn, ms) {
      const id = seq++;
      jobs.set(id, { fn, ms });
      return id;
    },
    clearTimer(h) { jobs.delete(h); },
    fireEarliest() {
      let best = null;
      for (const [id, j] of jobs) {
        if (!best || j.ms < best.j.ms) best = { id, j };
      }
      if (!best) return false;
      jobs.delete(best.id);
      best.j.fn();
      return true;
    },
    count() { return jobs.size; },
  };
}

function makeService(t, opts = {}) {
  const store = opts.store || new M.MemoryFile(t.userData);
  const sched = opts.sched || fakeScheduler();
  const notifications = opts.notifications || [];
  let clockNow = opts.now != null ? opts.now : NOW;
  let incognito = !!opts.incognito;
  const service = new TimerService({
    store,
    incognito: () => incognito,
    clock: () => clockNow,
    setTimer: sched.setTimer,
    clearTimer: sched.clearTimer,
    notify: (n) => notifications.push(n),
  });
  return {
    service, store, sched, notifications,
    setNow: (v) => { clockNow = v; },
    setIncognito: (v) => { incognito = v; },
  };
}

test('parse one-shot phrases: in N minutes, at time, today, tomorrow, exact date', () => {
  let r = TimerRules.parseWhen('in 20 minutes', NOW);
  assert.equal(r.ok, true);
  assert.equal(r.kind, 'once');
  assert.equal(r.fireAt, NOW + 20 * 60000);
  assert.equal(r.nextFireAt, r.fireAt);

  r = TimerRules.parseWhen('at 3pm', NOW);
  assert.equal(r.ok, true);
  assert.equal(r.kind, 'once');
  assert.equal(new Date(r.fireAt).getHours(), 15);
  assert.equal(new Date(r.fireAt).getDate(), 25);

  // 3pm already passed at 16:00 -> next occurrence is tomorrow.
  const late = new Date(2026, 11, 25, 16, 0, 0, 0).getTime();
  r = TimerRules.parseWhen('at 3pm', late);
  assert.equal(r.ok, true);
  assert.equal(new Date(r.fireAt).getDate(), 26);
  assert.equal(new Date(r.fireAt).getHours(), 15);

  r = TimerRules.parseWhen('today 15:30', NOW);
  assert.equal(r.ok, true);
  assert.equal(new Date(r.fireAt).getHours(), 15);
  assert.equal(new Date(r.fireAt).getMinutes(), 30);

  r = TimerRules.parseWhen('tomorrow at 8am', NOW);
  assert.equal(r.ok, true);
  assert.equal(new Date(r.fireAt).getDate(), 26);
  assert.equal(new Date(r.fireAt).getHours(), 8);

  r = TimerRules.parseWhen('2026-12-26 15:30', NOW);
  assert.equal(r.ok, true);
  assert.equal(r.whenText, '2026-12-26 15:30');
  assert.equal(new Date(r.fireAt).getDate(), 26);
});

test('parse rejects past times and bad times with one plain line', () => {
  const late = new Date(2026, 11, 25, 16, 0, 0, 0).getTime();
  let r = TimerRules.parseWhen('today 15:30', late);
  assert.equal(r.ok, false);
  assert.match(r.error, /already passed/);

  r = TimerRules.parseWhen('2026-12-24 15:30', NOW);
  assert.equal(r.ok, false);
  assert.match(r.error, /already passed/);

  r = TimerRules.parseWhen('at 25:99', NOW);
  assert.equal(r.ok, false);

  r = TimerRules.parseWhen('', NOW);
  assert.equal(r.ok, false);

  r = TimerRules.parseWhen('soon-ish', NOW);
  assert.equal(r.ok, false);
  assert.match(r.error, /could not read that time/);
});

test('parse repeating phrases: daily, weekdays, weekly, every N minutes (min 15)', () => {
  let r = TimerRules.parseWhen('every day at 08:00', NOW);
  assert.equal(r.ok, true);
  assert.equal(r.kind, 'daily');
  assert.equal(new Date(r.nextFireAt).getDate(), 26);
  assert.equal(new Date(r.nextFireAt).getHours(), 8);

  r = TimerRules.parseWhen('daily at 9am', NOW);
  assert.equal(r.kind, 'daily');
  assert.equal(r.hour, 9);

  r = TimerRules.parseWhen('weekdays at 8am', NOW);
  assert.equal(r.kind, 'weekdays');
  // Friday 10:00 -> Monday 08:00 (weekend skipped).
  assert.equal(new Date(r.nextFireAt).getDay(), 1);
  assert.equal(r.whenText, 'weekdays at 08:00');

  r = TimerRules.parseWhen('weekly on monday at 9:00', NOW);
  assert.equal(r.kind, 'weekly');
  assert.equal(r.dayOfWeek, 1);
  assert.equal(new Date(r.nextFireAt).getDay(), 1);
  assert.equal(r.nextFireAt > NOW, true);

  r = TimerRules.parseWhen('every monday at 9am', NOW);
  assert.equal(r.kind, 'weekly');
  assert.equal(r.dayOfWeek, 1);

  r = TimerRules.parseWhen('every 30 minutes', NOW);
  assert.equal(r.ok, true);
  assert.equal(r.kind, 'minutes');
  assert.equal(r.intervalMinutes, 30);
  assert.equal(r.nextFireAt, NOW + 30 * 60000);

  r = TimerRules.parseWhen('every 10 minutes', NOW);
  assert.equal(r.ok, false);
  assert.match(r.error, /shortest repeat is every 15 minutes/);
});

test('nextFire maths for daily, weekdays, weekly and minutes', () => {
  const fridayNoon = new Date(2026, 11, 25, 12, 0, 0, 0).getTime();
  // Just after 08:00 -> tomorrow 08:00.
  let next = TimerRules.nextFire({ kind: 'daily', hour: 8, minute: 0 }, fridayNoon);
  assert.equal(new Date(next).getDate(), 26);
  assert.equal(new Date(next).getHours(), 8);

  // Weekdays at 08:00 from Friday noon -> Monday.
  next = TimerRules.nextFire({ kind: 'weekdays', hour: 8, minute: 0 }, new Date(2026, 11, 25, 12, 0, 0, 0).getTime());
  assert.equal(new Date(next).getDay(), 1);
  assert.equal(new Date(next).getDate(), 28);

  // Weekly Monday 09:00 from Friday -> Monday 28th.
  next = TimerRules.nextFire({ kind: 'weekly', dayOfWeek: 1, hour: 9, minute: 0 }, fridayNoon);
  assert.equal(new Date(next).getDay(), 1);
  assert.equal(new Date(next).getDate(), 28);
  assert.equal(new Date(next).getHours(), 9);

  // Minutes repeats from now.
  next = TimerRules.nextFire({ kind: 'minutes', intervalMinutes: 20 }, fridayNoon);
  assert.equal(next, fridayNoon + 20 * 60000);

  // One-shot keeps its fireAt.
  assert.equal(TimerRules.nextFire({ kind: 'once', fireAt: NOW }, fridayNoon), NOW);
});

test('add saves a timer and confirms what and when in plain words', () => {
  const t = tmpDirs();
  try {
    const { service, store, sched } = makeService(t);
    const r = service.add('in 20 minutes', 'check the oven');
    assert.equal(r.ok, true);
    assert.match(r.message, /Set timer #1: check the oven/);
    assert.match(r.message, /in 20 minutes/);
    assert.match(r.message, /2026-12-25 10:20/);
    assert.equal(store.timers().length, 1);
    assert.equal(store.timers()[0].text, 'check the oven');
    assert.equal(store.timers()[0].nextFireAt, NOW + 20 * 60000);
    assert.equal(sched.count(), 1);

    const raw = JSON.parse(fs.readFileSync(path.join(t.userData, 'memory.json'), 'utf8'));
    assert.equal(raw.timers.length, 1);
    assert.equal(raw.timers[0].text, 'check the oven');
  } finally { t.cleanup(); }
});

test('one-shot fires once, notifies, then is done', () => {
  const t = tmpDirs();
  try {
    const { service, sched, notifications, store } = makeService(t);
    service.add('in 5 minutes', 'call the lawyer');
    assert.equal(sched.count(), 1);
    assert.equal(sched.fireEarliest(), true);
    assert.equal(notifications.length, 1);
    assert.equal(notifications[0].title, 'Rook timer');
    assert.equal(notifications[0].body, 'call the lawyer');
    const saved = store.timers()[0];
    assert.equal(saved.enabled, false);
    assert.equal(saved.nextFireAt, 0);
    assert.equal(saved.lastFiredAt, NOW);
    // No new timeout is armed and nothing else fires.
    assert.equal(sched.count(), 0);
    assert.equal(sched.fireEarliest(), false);
    assert.equal(notifications.length, 1);
  } finally { t.cleanup(); }
});

test('repeating timer reschedules after firing', () => {
  const t = tmpDirs();
  try {
    const env = makeService(t);
    const { service, sched, notifications, store } = env;
    const r = service.add('every 30 minutes', 'stretch');
    assert.equal(r.ok, true);
    assert.equal(r.timer.whenText, 'every 30 minutes');
    assert.equal(sched.fireEarliest(), true);
    assert.equal(notifications.length, 1);
    let saved = store.timers()[0];
    assert.equal(saved.enabled, true);
    assert.equal(saved.nextFireAt, NOW + 30 * 60000);
    assert.equal(sched.count(), 1);

    env.setNow(NOW + 30 * 60000);
    assert.equal(sched.fireEarliest(), true);
    assert.equal(notifications.length, 2);
    saved = store.timers()[0];
    assert.equal(saved.nextFireAt, NOW + 60 * 60000);
    assert.equal(sched.count(), 1);
  } finally { t.cleanup(); }
});

test('pause, resume, delete and test now work; test now does not consume a one-shot', () => {
  const t = tmpDirs();
  try {
    const { service, sched, notifications, store } = makeService(t);
    const a = service.add('in 10 minutes', 'first');
    const b = service.add('in 20 minutes', 'second');
    assert.equal(sched.count(), 2);

    let r = service.pause(a.timer.id);
    assert.equal(r.ok, true);
    assert.equal(store.timer(a.timer.id).enabled, false);
    assert.equal(sched.count(), 1);

    r = service.resume(a.timer.id);
    assert.equal(r.ok, true);
    assert.equal(store.timer(a.timer.id).enabled, true);
    assert.equal(sched.count(), 2);

    r = service.testNow(b.timer.id);
    assert.equal(r.ok, true);
    assert.equal(notifications.length, 1);
    assert.equal(notifications[0].body, 'second');
    assert.equal(store.timer(b.timer.id).enabled, true);
    assert.equal(store.timer(b.timer.id).nextFireAt, NOW + 20 * 60000);

    r = service.cancel(b.timer.id);
    assert.equal(r.ok, true);
    assert.equal(store.timers().length, 1);
    assert.equal(sched.count(), 1);

    r = service.cancel(999);
    assert.equal(r.ok, false);

    const lines = service.listText();
    assert.match(lines, /#1: first/);
    assert.doesNotMatch(lines, /second/);
  } finally { t.cleanup(); }
});

test('a restarted service re-arms saved timers from memory.json', () => {
  const t = tmpDirs();
  try {
    const first = makeService(t);
    first.service.add('in 15 minutes', 'survives restart');
    assert.equal(first.sched.count(), 1);

    // New app process: new store object reading the same folder, new scheduler.
    const second = makeService(t);
    assert.equal(second.service.list().length, 1);
    second.service.start();
    assert.equal(second.sched.count(), 1);
    assert.equal(second.sched.fireEarliest(), true);
    assert.equal(second.notifications.length, 1);
    assert.equal(second.notifications[0].body, 'survives restart');
  } finally { t.cleanup(); }
});

test('Abliterated refuses new timers, reads nothing and leaves the store untouched', () => {
  const t = tmpDirs();
  try {
    // One normal timer saved first.
    const normal = makeService(t);
    normal.service.add('in 10 minutes', 'normal reminder');
    const before = fs.readFileSync(path.join(t.userData, 'memory.json'), 'utf8');

    const abl = makeService(t, { store: normal.store, incognito: true });
    const r = abl.service.add('in 5 minutes', 'secret reminder');
    assert.equal(r.ok, false);
    assert.equal(r.message, 'Not saved: Abliterated mode never sets timers.');
    assert.equal(abl.service.list().length, 0);
    assert.match(abl.service.listText(), /timers are off/);
    assert.equal(abl.service.cancel(1).ok, false);
    assert.equal(abl.service.pause(1).ok, false);
    assert.equal(abl.service.testNow(1).ok, false);
    assert.equal(abl.notifications.length, 0);
    assert.equal(abl.sched.count(), 0);
    assert.equal(abl.store.timers().length, 1);
    assert.equal(fs.readFileSync(path.join(t.userData, 'memory.json'), 'utf8'), before);
  } finally { t.cleanup(); }
});

test('in Abliterated mode a due timer does not notify; leaving it re-arms and fires', () => {
  const t = tmpDirs();
  try {
    const env = makeService(t);
    env.service.add('in 5 minutes', 'normal reminder');
    env.setNow(NOW + 5 * 60000);
    // Switch to Abliterated before the timer is due: timers are disarmed.
    env.setIncognito(true);
    env.service.onModeChange(false);
    assert.equal(env.sched.count(), 0);
    assert.equal(env.notifications.length, 0);
    // Leaving Abliterated: due timer is armed with zero delay and fires once.
    env.setIncognito(false);
    env.service.onModeChange(true);
    assert.equal(env.sched.count(), 1);
    assert.equal(env.sched.fireEarliest(), true);
    assert.equal(env.notifications.length, 1);
    assert.equal(env.notifications[0].body, 'normal reminder');
  } finally { t.cleanup(); }
});

test('desktop tools set_timer, list_timers and cancel_timer route through the timer service', async () => {
  const t = tmpDirs();
  try {
    const env = makeService(t);
    const store = env.store;
    const memory = new M.MemoryService(store);
    const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp, incognito: () => false });
    const runner = new Tools.ToolRunner({ memory, files, readers: Readers, timers: env.service });

    let r = await runner.run({ name: 'set_timer', args: { when: 'at 3pm', what: 'call the lawyer' } });
    assert.equal(r.ok, true);
    assert.match(r.text, /Set timer #1: call the lawyer/);
    assert.match(r.text, /at 15:00/);

    r = await runner.run({ name: 'list_timers', args: {} });
    assert.equal(r.ok, true);
    assert.match(r.text, /#1: call the lawyer/);
    assert.match(r.text, /next 2026-12-25 15:00/);

    r = await runner.run({ name: 'set_timer', args: { when: 'every 10 minutes', what: 'too fast' } });
    assert.equal(r.ok, false);
    assert.match(r.text, /shortest repeat is every 15 minutes/);

    r = await runner.run({ name: 'cancel_timer', args: { id: 1 } });
    assert.equal(r.ok, true);
    assert.match(r.text, /Deleted timer #1/);

    r = await runner.run({ name: 'list_timers', args: {} });
    assert.match(r.text, /No timers saved/);

    r = await runner.run({ name: 'cancel_timer', args: { id: 'abc' } });
    assert.equal(r.ok, false);

    // Abliterated tool calls refuse and save nothing.
    const ablEnv = makeService(t, { store, incognito: true });
    const ablRunner = new Tools.ToolRunner({ memory: new M.MemoryService(store, { incognito: () => true }), files, readers: Readers, timers: ablEnv.service });
    r = await ablRunner.run({ name: 'set_timer', args: { when: 'in 5 minutes', what: 'secret' } });
    assert.equal(r.ok, false);
    assert.equal(r.text, 'Not saved: Abliterated mode never sets timers.');
    r = await ablRunner.run({ name: 'list_timers', args: {} });
    assert.equal(r.ok, false);
    assert.equal(store.timers().length, 0);
  } finally { t.cleanup(); }
});

test('prompts document timer tools in Normal and turn timers off in Abliterated', () => {
  const n = Prompt.normalSystem('');
  assert.match(n, /set_timer: \{"when": "at 3pm", "what": "call the lawyer"\}/);
  assert.match(n, /list_timers/);
  assert.match(n, /cancel_timer/);
  assert.match(n, /Always confirm in plain words what you set and exactly when it will fire/);
  const a = Prompt.abliteratedSystem();
  assert.match(a, /Abliterated timer rule: timers are off/);
  assert.match(a, /Never call set_timer, list_timers or cancel_timer/);
});
