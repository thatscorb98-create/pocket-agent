'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { tmpDirs } = require('./helpers');
const Lrw = require('../src/lib/lrw');
const LrwTools = require('../src/lib/lrw-tools');
const Tools = require('../src/lib/tools');
const Files = require('../src/lib/files');

function makeRes(status, data) {
  const text = typeof data === 'string' ? data : JSON.stringify(data);
  return { ok: status >= 200 && status < 300, status, text: async () => text, json: async () => JSON.parse(text), headers: { get: () => '' } };
}

test('piece 28 default workflow: 9 typed nodes, 8 links, waiting states, daily trigger, legacy workflow kept', () => {
  const ws = Lrw.defaultWorkspace();
  assert.equal(Array.isArray(ws.workflows), true);
  assert.equal(ws.workflows.length, 1);
  const wf = ws.workflows[0];
  assert.equal(wf.id, 'money-loop');
  assert.equal(wf.name, 'First money loop');
  assert.equal(wf.trigger.type, 'daily');
  assert.equal(wf.trigger.time, '09:00');
  assert.equal(wf.nodes.length, 9);
  assert.equal(wf.links.length, 8);
  assert.equal(wf.nodes.find((n) => n.id === 'study').type, 'ask_model');
  assert.equal(wf.nodes.find((n) => n.id === 'search').type, 'search_web');
  assert.equal(wf.nodes.find((n) => n.id === 'approval').type, 'wait_yes');
  assert.equal(wf.nodes.find((n) => n.id === 'payment').type, 'payment_link');
  assert.equal(wf.nodes.every((n) => n.status === 'waiting'), true);
  assert.equal(wf.links[0].from, 'study');
  assert.equal(wf.links[0].to, 'pick');
  assert.equal(ws.workflow.nodes.length, 9);
  assert.equal(ws.workflow.links.length, 8);
  assert.equal(Lrw.triggerLine(wf), 'Daily at 09:00');
  assert.equal(Lrw.triggerLine({ type: 'hours', hours: 3 }), 'Every 3 hours');
  assert.equal(Lrw.triggerLine({ type: 'open' }), 'On open');
  assert.equal(Lrw.triggerLine({ type: 'manual' }), 'Manual');
});

test('old piece 27 workspace migrates its legacy workflow into workflows and maps blocked to waiting', () => {
  const old = Lrw.defaultWorkspace();
  delete old.workflows;
  old.workflow = {
    id: 'money-loop', name: 'First money loop',
    nodes: [
      { id: 'study', label: 'Study what LRW sells', status: 'pending', detail: '' },
      { id: 'approval', label: 'Wait for Corbin', status: 'blocked', detail: 'Waiting for your yes' },
      { id: 'payment', label: 'Collect payment', status: 'pending', detail: '' },
    ],
    links: [{ from: 'study', to: 'approval' }, { from: 'approval', to: 'payment' }],
  };
  const ws = Lrw.normalize(old);
  const wf = ws.workflows.find((w) => w.id === 'money-loop');
  assert.equal(wf.nodes.length, 3);
  assert.equal(wf.nodes[0].label, 'Study what LRW sells');
  assert.equal(wf.nodes[1].status, 'waiting');
  assert.equal(wf.nodes[1].detail, 'Waiting for your yes');
  assert.equal(wf.links.length, 2);
  assert.equal(ws.workflow.nodes[1].status, 'blocked');
});

test('builder add, remove, reorder, turn off and save survives restart; legacy LRW follows edits', async () => {
  const t = tmpDirs();
  const dir = path.join(t.userData, 'lrw');
  const store = new Lrw.LrwWorkspace({ dir });
  let wf;
  await store.update((w) => {
    wf = w.workflows.find((x) => x.id === 'money-loop');
    Lrw.addNode(wf, 'search_web', 'Search again');
    const waitNode = Lrw.addNode(wf, 'wait_yes', 'Wait for approval');
    assert.equal(wf.nodes.length, 11);
    assert.equal(wf.links.length, 10);
    assert.equal(Lrw.removeNode(wf, 'payment'), true);
    assert.equal(wf.nodes.length, 10);
    Lrw.rebuildChain(wf);
    assert.equal(Lrw.moveNode(wf, waitNode.id, -1), true);
    const idx = wf.nodes.findIndex((n) => n.label === 'Wait for approval');
    assert.equal(wf.nodes[idx - 1].id, 'approval');
    assert.equal(Lrw.toggleNode(wf, 'draft', false), true);
    assert.equal(wf.nodes.find((n) => n.id === 'draft').enabled, false);
    Lrw.updateWorkflow(w, 'money-loop', wf);
  });
  const saved = new Lrw.LrwWorkspace({ dir }).load();
  const wf2 = saved.workflows.find((w) => w.id === 'money-loop');
  assert.equal(wf2.nodes.length, 10);
  assert.equal(wf2.nodes.find((n) => n.id === 'draft').enabled, false);
  assert.equal(wf2.nodes.some((n) => n.label === 'Wait for approval'), true);
  assert.equal(saved.workflow.nodes.length, 10);
  // Custom workflow add / update / delete.
  let custom;
  await store.update((w) => { custom = Lrw.addWorkflow(w, Lrw.makeWorkflow('calls', 'Call list', { type: 'hours', hours: 2 })); });
  const mid = await store.update((w) => Lrw.updateWorkflow(w, 'calls', { name: 'Call list 2' }));
  assert.equal(mid.workflows.find((w) => w.id === 'calls').name, 'Call list 2');
  assert.equal(Lrw.listWorkflows(mid).some((w) => w.id === 'calls'), true);
  const afterDel = await store.update((w) => { Lrw.deleteWorkflow(w, 'calls'); });
  assert.equal(Lrw.listWorkflows(afterDel).some((w) => w.id === 'calls'), false);
  assert.equal(Lrw.deleteWorkflow(afterDel, 'money-loop'), false);
  // Abliterated never writes.
  const off = new Lrw.LrwWorkspace({ dir, incognito: () => true });
  assert.equal(off.load(), null);
  assert.equal(await off.save(saved), null);
  assert.equal(await off.recordWorkflowRun('money-loop', 'x'), null);
  t.cleanup();
});

test('layout in reading order has no overlap for 9 and 20 nodes at narrow and wide widths', () => {
  const ws = Lrw.defaultWorkspace();
  const nodes = ws.workflows[0].nodes;
  for (const width of [390, 700, 840]) {
    const layout = Lrw.layoutNodes(nodes, width);
    assert.equal(layout.positions.size, 9);
    assert.equal(layout.cols >= 2, true);
    const rects = [...layout.positions.values()];
    for (const r of rects) {
      assert.equal(r.x >= 0 && r.y >= 0, true);
      assert.equal(r.x + r.w <= width + 0.01, true);
      assert.equal(r.w > 80 && r.h > 40, true);
    }
    for (let i = 0; i < rects.length; i++) for (let j = i + 1; j < rects.length; j++) {
      const a = rects[i], b = rects[j];
      const overlap = a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
      assert.equal(overlap, false, `overlap at width ${width}`);
    }
    // Reading order: row-major (left to right, then next row).
    assert.equal(rects[1].row, 0);
    assert.equal(rects[1].col, 1);
    assert.equal(rects[layout.cols].row, 1);
    assert.equal(rects[layout.cols].col, 0);
  }
  const twenty = Array.from({ length: 20 }, (_, i) => ({ id: 'n' + i, label: 'Step ' + (i + 1) }));
  const layout20 = Lrw.layoutNodes(twenty, 840);
  assert.equal(layout20.positions.size, 20);
  assert.equal(layout20.cols, 3);
  assert.equal(layout20.height > 500, true);
  const rects20 = [...layout20.positions.values()];
  for (let i = 0; i < rects20.length; i++) for (let j = i + 1; j < rects20.length; j++) {
    const a = rects20[i], b = rects20[j];
    const overlap = a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
    assert.equal(overlap, false, `20 node overlap ${i},${j}`);
  }
});

test('node live states, tool mapping and wait_yes detail update both workflows and legacy workflow', () => {
  const ws = Lrw.defaultWorkspace();
  const wf = ws.workflows[0];
  assert.equal(Lrw.setWorkflowNode(ws, 'money-loop', 'search', 'running', 'Searching now', null, 2), true);
  assert.equal(wf.nodes.find((n) => n.id === 'search').status, 'running');
  Lrw.setWorkflowNode(ws, 'money-loop', 'search', 'done', 'Found 6 results', 1200);
  assert.equal(wf.nodes.find((n) => n.id === 'search').detail, 'Found 6 results');
  assert.equal(wf.nodes.find((n) => n.id === 'search').lastMs, 1200);
  Lrw.setWorkflowNode(ws, 'money-loop', 'show_demo', 'failed');
  Lrw.setWorkflowNode(ws, 'money-loop', 'payment', 'skipped');
  assert.equal(wf.nodes.find((n) => n.id === 'show_demo').status, 'failed');
  assert.equal(wf.nodes.find((n) => n.id === 'payment').status, 'skipped');
  assert.equal(Lrw.mapToolToNode('web_search'), 'search');
  assert.equal(Lrw.mapToolToNode('lrw_save_draft'), 'draft');
  assert.equal(Lrw.mapToolToNode('stripe_payment_link'), 'payment');
  assert.equal(Lrw.mapToolToNode('unknown'), '');
  // Legacy markNode used by piece 27 tools updates the mesh too; blocked maps to waiting.
  Lrw.markNode(ws, 'approval', 'blocked', 'Waiting for Corbin');
  const meshApproval = wf.nodes.find((n) => n.id === 'approval');
  assert.equal(meshApproval.status, 'waiting');
  assert.equal(meshApproval.detail, 'Waiting for your yes');
  assert.equal(ws.workflow.nodes.find((n) => n.id === 'approval').status, 'blocked');
  assert.equal(Lrw.meshStatus('pending'), 'waiting');
  assert.equal(Lrw.meshStatus('done'), 'done');
});

test('no-email lead draft carries only a real contact route (phone or form URL), never invented', async () => {
  const t = tmpDirs();
  const fetchImpl = async (url) => {
    if (String(url).endsWith('/v0/inboxes')) return makeRes(200, { inboxes: [{ inbox_id: 'rook@agentmail.to', email: 'rook@agentmail.to', client_id: 'rook-own-inbox-v1' }] });
    throw new Error('no other network call expected');
  };
  const files = new Files.FileStore({ docsDir: t.docs, tempDir: t.temp, incognito: () => false });
  const memory = { isIncognito: () => false, remember: () => ({ ok: false }), recallText: () => '' };
  const lrw = new Lrw.LrwWorkspace({ dir: path.join(t.userData, 'lrw'), files });
  const runner = new Tools.ToolRunner({ memory, files, readers: {}, keys: { agentmail: '', tavily: '', stripeRestricted: '' }, lrw, fetchImpl, approve: async () => false });
  const lead = await runner.run({ name: 'lrw_save_lead', args: { name: 'Real Shop', address: '1 Main St, Cleveland, OH', url: 'https://realshop.example', phone: '(216) 555-0100', gap: 'no site', contact_form: 'https://realshop.example/contact' } });
  assert.equal(lead.ok, true);
  const msg = 'Hi, I saw Real Shop is a local shop in Cleveland with no site. I build one-page websites for $349 one time. Could we have a short call?\n\nIf you would rather not hear from me, reply stop and I will not write again.';
  const draft = await runner.run({ name: 'lrw_save_draft', args: { lead: 'Real Shop', to: '', subject: 'A simple website for Real Shop', text: msg, contact_route: 'https://realshop.example/contact', contact_type: 'form' } });
  assert.equal(draft.ok, true);
  assert.match(draft.text, /Contact route: https:\/\/realshop\.example\/contact/);
  assert.match(draft.text, /Nothing was sent/);
  const ws = lrw.load();
  assert.equal(ws.drafts.length, 1);
  assert.equal(ws.drafts[0].to, '');
  assert.equal(ws.drafts[0].contactRoute, 'https://realshop.example/contact');
  assert.equal(ws.drafts[0].contactType, 'form');
  assert.equal(ws.leads[0].contactForm, 'https://realshop.example/contact');
  assert.equal(ws.drafts[0].providerDraft, '');
  const approval = ws.workflows[0].nodes.find((n) => n.id === 'approval');
  assert.equal(approval.status, 'waiting');
  assert.match(approval.detail, /Waiting for your yes/);
  assert.match(approval.detail, /realshop\.example\/contact/);
  assert.equal(ws.money.earnedCents, 0);
  t.cleanup();
});

test('auto-start records last automatic run and workflow last result; Abliterated due is not run', async () => {
  const t = tmpDirs();
  const store = new Lrw.LrwWorkspace({ dir: path.join(t.userData, 'lrw'), clock: () => new Date(2026, 11, 26, 9, 5, 0).getTime() });
  const ws = store.load();
  ws.schedule.time = '09:00';
  assert.equal(Lrw.isDue(ws, new Date(2026, 11, 26, 9, 5, 0).getTime()), true);
  await store.recordRun({ trigger: 'auto', summary: 'Found 6 results. Nothing was sent.' });
  const after = store.load();
  assert.equal(after.schedule.lastRunDay, '2026-12-26');
  assert.equal(after.schedule.lastAutoAt > 0, true);
  assert.match(after.schedule.lastAutoResult, /Nothing was sent/);
  const ml = after.workflows.find((w) => w.id === 'money-loop');
  assert.match(ml.lastResult, /Nothing was sent/);
  assert.equal(ml.lastRunAt > 0, true);
  assert.equal(Lrw.isDue(after, new Date(2026, 11, 26, 10, 0, 0).getTime()), false);
  t.cleanup();
});
