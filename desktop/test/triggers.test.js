'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const T = require('../src/lib/triggers');
const { TriggerRules, TriggerStore, TriggerService } = T;

function tmpFile() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rook-triggers-'));
  return path.join(dir, 'triggers.json');
}

function service(extra = {}) {
  const file = extra.file || tmpFile();
  const s = new TriggerService({ filePath: file, ...extra });
  return s;
}

const workflows = [{ id: 'money-loop', name: 'First money loop' }, { id: 'wf-2', name: 'Morning check' }];

test('validation: github repo, event, push branch and targets', () => {
  assert.match(TriggerRules.validate({ kind: 'github', repo: '', event: 'issue_opened', targetType: 'instruction', instruction: 'Do it' }, workflows), /Pick a repository/);
  assert.match(TriggerRules.validate({ kind: 'github', repo: 'thatscorb98-create/pocket-agent', event: 'nope', targetType: 'instruction', instruction: 'Do it' }, workflows), /Pick an event/);
  assert.equal(TriggerRules.validate({ kind: 'github', repo: 'thatscorb98-create/pocket-agent', event: 'push', branch: 'main', targetType: 'instruction', instruction: 'Do it' }, workflows), null);
  assert.match(TriggerRules.validate({ kind: 'github', repo: 'thatscorb98-create/pocket-agent', event: 'push', branch: 'bad branch', targetType: 'instruction', instruction: 'Do it' }, workflows), /Branch names/);
  assert.match(TriggerRules.validate({ kind: 'github', repo: 'thatscorb98-create/pocket-agent', event: 'issue_opened', targetType: 'instruction', instruction: '  ' }, workflows), /Write what Rook should do/);
  assert.match(TriggerRules.validate({ kind: 'github', repo: 'thatscorb98-create/pocket-agent', event: 'issue_opened', targetType: 'workflow', workflowId: 'missing' }, workflows), /no longer exists/);
  assert.equal(TriggerRules.validate({ kind: 'github', repo: 'thatscorb98-create/pocket-agent', event: 'pr_opened', targetType: 'workflow', workflowId: 'money-loop' }, workflows), null);
  assert.equal(TriggerRules.validate({ kind: 'webhook', targetType: 'instruction', instruction: 'Do it' }, workflows), null);
  assert.match(TriggerRules.validate({ kind: 'webhook', targetType: 'instruction', instruction: '' }, workflows), /Write what Rook should do/);
  assert.equal(TriggerRules.splitRepo('https://github.com/a/b.git').repo, 'b');
});

test('github classification: issue opened, PR opened, push branch match and mismatch', () => {
  const issueT = { kind: 'github', owner: 'a', repo: 'b', repoFull: 'a/b', event: 'issue_opened' };
  const issueEv = {
    id: '1', type: 'IssuesEvent', created_at: '2026-12-26T12:00:00Z', actor: { login: 'corbin' },
    payload: { action: 'opened', issue: { number: 7, title: 'Fix the roof', html_url: 'https://github.com/a/b/issues/7' } },
  };
  const m = TriggerRules.classifyEvent(issueEv, issueT);
  assert.equal(m.summary, 'Issue #7 opened: Fix the roof');
  assert.equal(m.at, Date.parse('2026-12-26T12:00:00Z'));
  assert.match(m.text, /Repository: a\/b/);
  assert.equal(TriggerRules.classifyEvent({ ...issueEv, payload: { ...issueEv.payload, action: 'closed' } }, issueT), null);
  assert.equal(TriggerRules.classifyEvent({ ...issueEv, type: 'PushEvent' }, issueT), null);

  const prT = { kind: 'github', owner: 'a', repo: 'b', repoFull: 'a/b', event: 'pr_opened' };
  const prEv = {
    id: '2', type: 'PullRequestEvent', created_at: '2026-12-26T12:01:00Z', actor: { login: 'corbin' },
    payload: { action: 'opened', pull_request: { number: 3, title: 'Add docs', html_url: 'https://github.com/a/b/pull/3' } },
  };
  assert.equal(TriggerRules.classifyEvent(prEv, prT).summary, 'Pull request #3 opened: Add docs');
  assert.equal(TriggerRules.classifyEvent({ ...prEv, payload: { ...prEv.payload, action: 'reopened' } }, prT), null);

  const pushT = { kind: 'github', owner: 'a', repo: 'b', repoFull: 'a/b', event: 'push', branch: 'main' };
  const pushEv = {
    id: '3', type: 'PushEvent', created_at: '2026-12-26T12:02:00Z', actor: { login: 'corbin' },
    payload: { ref: 'refs/heads/main', head: 'abc123', pusher: { name: 'corbin' }, commits: [{ message: 'Piece 30\nmore', url: 'https://github.com/a/b/commit/abc123' }] },
  };
  const pm = TriggerRules.classifyEvent(pushEv, pushT);
  assert.equal(pm.summary, 'Commit on main: Piece 30');
  assert.match(pm.text, /commit on main/i);
  assert.equal(TriggerRules.classifyEvent(pushEv, { ...pushT, branch: 'dev' }), null);
  assert.equal(TriggerRules.classifyEvent({ ...pushEv, payload: { ...pushEv.payload, ref: 'refs/heads/dev' } }, pushT), null);
});

test('github poll: first poll baselines without firing, new event fires once, errors do not fire', async () => {
  const fired = [];
  let events = [{ id: '100', type: 'IssuesEvent', created_at: '2026-12-26T11:00:00Z', actor: { login: 'x' }, payload: { action: 'opened', issue: { number: 1, title: 'Old', html_url: 'u1' } } }];
  let fail = false;
  const s = service({
    fetchGithubEvents: async () => fail ? { ok: false, error: 'GitHub error 500' } : { ok: true, events },
    runInstruction: async (instruction, text) => { fired.push({ instruction, text }); return { ok: true, text: 'done: ' + instruction }; },
    clock: () => 1798288000000,
  });
  assert.equal(s.saveTrigger({ kind: 'github', repo: 'a/b', event: 'issue_opened', targetType: 'instruction', instruction: 'Tell me the issue title', workflows }).ok, true);
  await s.poll();
  assert.equal(fired.length, 0);
  assert.equal(s.state().events.length, 0);
  assert.equal(s.state().triggers[0].cursor, '100');

  events = [
    { id: '101', type: 'IssuesEvent', created_at: '2026-12-26T12:05:00Z', actor: { login: 'corbin' }, payload: { action: 'opened', issue: { number: 2, title: 'New issue', html_url: 'u2' } } },
    { id: '100', type: 'IssuesEvent', created_at: '2026-12-26T11:00:00Z', actor: { login: 'x' }, payload: { action: 'opened', issue: { number: 1, title: 'Old', html_url: 'u1' } } },
  ];
  const r = await s.poll();
  assert.equal(r.ok, true);
  assert.equal(fired.length, 1);
  assert.match(fired[0].text, /New issue/);
  assert.equal(s.state().events.length, 1);
  assert.equal(s.state().events[0].triggerName, 'Issue opened in a/b');
  assert.equal(s.state().events[0].ok, true);
  assert.equal(s.state().events[0].result, 'done: Tell me the issue title');
  assert.equal(s.state().events[0].at, 1798288000000);
  assert.equal(s.state().triggers[0].cursor, '101');

  await s.poll();
  assert.equal(fired.length, 1, 'same event must not fire twice');

  fail = true;
  const bad = await s.poll();
  assert.equal(bad.ok, false);
  assert.match(bad.errors[0], /GitHub error 500/);
  assert.equal(fired.length, 1);
});

test('github poll: non-matching new events advance cursor without firing, busy keeps event for retry', async () => {
  const fired = [];
  let busy = true;
  const events = [
    { id: '201', type: 'IssuesEvent', created_at: '2026-12-26T12:10:00Z', actor: { login: 'c' }, payload: { action: 'opened', issue: { number: 5, title: 'Match', html_url: 'u' } } },
    { id: '200', type: 'IssuesEvent', created_at: '2026-12-26T11:00:00Z', actor: { login: 'c' }, payload: { action: 'opened', issue: { number: 4, title: 'Baseline', html_url: 'u' } } },
  ];
  const s = service({
    fetchGithubEvents: async () => ({ ok: true, events }),
    runInstruction: async () => busy ? { ok: false, busy: true } : (fired.push('x'), { ok: true, text: 'ran' }),
  });
  s.saveTrigger({ kind: 'github', repo: 'a/b', event: 'pr_opened', targetType: 'instruction', instruction: 'Check the PR', workflows });
  // Baseline uses the latest event id 201; switch to issue trigger below to test matching.
  await s.poll();
  const s2 = service({
    fetchGithubEvents: async () => ({ ok: true, events }),
    runInstruction: async () => busy ? { ok: false, busy: true } : (fired.push('x'), { ok: true, text: 'ran' }),
  });
  s2.saveTrigger({ kind: 'github', repo: 'a/b', event: 'issue_opened', targetType: 'instruction', instruction: 'Check the issue', workflows });
  s2.store.load().triggers[0].cursor = '200';
  s2.store.load().triggers[0].cursorAt = Date.parse('2026-12-26T11:00:00Z');
  await s2.poll();
  assert.equal(fired.length, 0);
  assert.equal(s2.state().triggers[0].cursor, '200', 'cursor must not move while busy');
  busy = false;
  await s2.poll();
  assert.equal(fired.length, 1);
  assert.equal(s2.state().triggers[0].cursor, '201');
});

test('trigger can start any workflow with event text, and delete/toggle work', async () => {
  const calls = [];
  const s = service({
    runWorkflow: async (id, text) => { calls.push({ id, text }); return { ok: true, summary: 'workflow ' + id + ' ran' }; },
    runInstruction: async () => ({ ok: true, text: 'nope' }),
  });
  const saved = s.saveTrigger({ kind: 'webhook', name: 'Night workflow', targetType: 'workflow', workflowId: 'wf-2', workflows });
  assert.equal(saved.ok, true);
  // A webhook trigger alone does not fire without a webhook link.
  const off = s.webhookOff();
  assert.equal(off.ok, true);
  const mk = s.createWebhook({ targetType: 'workflow', workflowId: 'wf-2', name: 'Night workflow', workflows });
  assert.equal(mk.ok, true);
  s.store.load().webhook.lastId = '';
  s.store.load().webhook.lastTime = Math.floor((s.clock() - 1000) / 1000);
  s.fetchWebhookMessages = async (token, since) => ({ ok: true, messages: [{ id: 'm1', event: 'message', time: Math.floor(s.clock() / 1000), message: 'deploy finished on main' }] });
  await s.poll();
  assert.equal(calls.length, 1);
  assert.equal(calls[0].id, 'wf-2');
  assert.match(calls[0].text, /deploy finished on main/);
  assert.equal(s.state().events[0].startedType, 'workflow');
  assert.match(s.state().events[0].started, /wf-2/);
  assert.equal(s.setEnabled(saved.trigger.id, false).ok, true);
  assert.equal(s.state().triggers.find((x) => x.id === saved.trigger.id).enabled, false);
  assert.equal(s.deleteTrigger(saved.trigger.id).ok, true);
  assert.equal(s.deleteTrigger(saved.trigger.id).ok, false);
});

test('webhook: private link and token shown once, rotate makes old token stop, off and on', async () => {
  const s = service({ clock: () => 1798288000000 });
  const first = s.createWebhook({ targetType: 'instruction', instruction: 'Tell me what arrived', workflows });
  assert.equal(first.ok, true);
  assert.match(first.token, /^rook-[0-9a-f]{24}$/);
  assert.equal(first.link, 'https://ntfy.sh/' + first.token);
  const st = s.state();
  assert.equal(st.webhook.link, null, 'link is not shown again');
  assert.equal(st.webhook.token, null);
  assert.equal(st.webhook.hidden, true);
  assert.equal(st.webhook.enabled, true);
  const oldToken = first.token;
  const rot = s.rotateWebhook();
  assert.equal(rot.ok, true);
  assert.notEqual(rot.token, oldToken);
  assert.match(rot.link, /^https:\/\/ntfy\.sh\/rook-[0-9a-f]{24}$/);
  const off = s.webhookOff();
  assert.equal(off.webhook.enabled, false);
  const polled = [];
  s.fetchWebhookMessages = async (token) => { polled.push(token); return { ok: true, messages: [] }; };
  await s.poll();
  assert.equal(polled.length, 0, 'off webhook does not poll');
  const again = s.createWebhook();
  assert.equal(again.ok, true);
  assert.equal(again.token, null, 'link stays hidden when turned back on');
  assert.equal(s.state().webhook.enabled, true);
  await s.poll();
  assert.deepEqual(polled, [rot.token]);
});

test('webhook poll ignores old or malformed messages and passes posted text into the instruction', async () => {
  let now = 1798288000000;
  const got = [];
  const s = service({
    clock: () => now,
    runInstruction: async (ins, text) => { got.push({ ins, text }); return { ok: true, text: 'Noted.' }; },
  });
  const mk = s.createWebhook({ targetType: 'instruction', instruction: 'Summarize this event', workflows });
  assert.equal(mk.ok, true);
  const createdAtSec = Math.floor(now / 1000);
  s.fetchWebhookMessages = async () => ({
    ok: true,
    messages: [
      { id: 'old', event: 'message', time: createdAtSec - 50, message: 'old message' },
      { id: 'open', event: 'open', time: createdAtSec + 1, message: '' },
      { id: 'empty', event: 'message', time: createdAtSec + 2, message: '   ' },
      { id: 'good', event: 'message', time: createdAtSec + 3, message: 'Server backup failed at 02:00' },
      { id: 'good', event: 'message', time: createdAtSec + 3, message: 'duplicate id' },
    ],
  });
  now = 1798288060000;
  await s.poll();
  assert.equal(got.length, 1);
  assert.equal(got[0].ins, 'Summarize this event');
  assert.match(got[0].text, /Server backup failed at 02:00/);
  assert.equal(s.state().events.length, 1);
  assert.equal(s.state().events[0].at, now);
  assert.match(s.state().events[0].summary, /Webhook: Server backup failed/);
});

test('events history keeps the last 20 newest first with real times', async () => {
  let now = 1700000000000;
  const s = service({ clock: () => now });
  s.createWebhook({ targetType: 'instruction', instruction: 'Note it', workflows });
  s.fetchWebhookMessages = async () => ({ ok: true, messages: [] });
  for (let i = 0; i < 25; i++) {
    now += 1000;
    await s._fire(s.store.load().triggers[0], 'event ' + i, 'text ' + i, {});
  }
  const evs = s.state().events;
  assert.equal(evs.length, 20);
  assert.equal(evs[0].summary, 'event 24');
  assert.equal(evs[0].at, 1700000025000);
  assert.equal(evs[19].summary, 'event 5');
  assert.ok(evs.every((e, i) => i === 0 || e.at <= evs[i - 1].at));
});

test('abliterated: no reads, no writes, no firing and webhook hidden', async () => {
  const file = tmpFile();
  let reads = 0;
  const store = new TriggerStore(file);
  const origLoad = store.load.bind(store);
  store.load = () => { reads++; return origLoad(); };
  let fired = 0;
  const s = new TriggerService({
    store,
    isAbliterated: () => true,
    runInstruction: async () => { fired++; return { ok: true, text: 'x' }; },
  });
  const st = s.state();
  assert.equal(st.incognito, true);
  assert.deepEqual(st.triggers, []);
  assert.equal(st.webhook.link, null);
  assert.equal(st.webhook.enabled, false);
  assert.match(s.createWebhook({ targetType: 'instruction', instruction: 'x' }).error, /Abliterated mode/);
  assert.match(s.saveTrigger({ kind: 'github', repo: 'a/b', event: 'issue_opened', targetType: 'instruction', instruction: 'x' }).error, /Abliterated mode/);
  const p = await s.poll();
  assert.equal(p.ok, false);
  assert.match(p.error, /Abliterated mode/);
  assert.equal(reads, 0);
  assert.equal(firingCount(), 0);
  assert.equal(fs.existsSync(file), false);
  function firingCount() { return fired; }
});

test('persistence: triggers, webhook and events survive a store restart', async () => {
  const file = tmpFile();
  const s1 = service({ file });
  s1.saveTrigger({ kind: 'github', repo: 'a/b', event: 'push', branch: 'main', targetType: 'instruction', instruction: 'Tell me the commit', workflows });
  const mk = s1.createWebhook({ targetType: 'instruction', instruction: 'Echo', workflows });
  assert.equal(mk.ok, true);
  s1.fetchWebhookMessages = async () => ({ ok: true, messages: [] });
  await s1._fire(s1.store.load().triggers[0], 'Webhook: hi', 'hi', {});
  const s2 = service({ file });
  const st = s2.state();
  assert.equal(st.triggers.length, 2);
  assert.equal(st.triggers.find((t) => t.kind === 'github').branch, 'main');
  assert.equal(st.webhook.enabled, true);
  assert.equal(st.webhook.hidden, true);
  assert.equal(st.events.length, 1);
  assert.match(st.events[0].summary, /Webhook: hi/);
});
