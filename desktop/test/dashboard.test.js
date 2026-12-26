'use strict';
const test = require('node:test');
const assert = require('node:assert');
const Lrw = require('../src/lib/lrw');
const Dash = require('../src/lib/dashboard');

const ts = (y, m, d, h = 10, min = 0) => Date.UTC(y, m - 1, d, h, min, 0);

function sampleWorkspace() {
  const ws = Lrw.defaultWorkspace(ts(2026, 12, 26));
  ws.leads = [
    { id: 'lead-1', name: "Michael's Bakery", address: 'Cleveland, OH', url: 'https://example.com/a', gap: 'no website', niche: 'bakery', service: 'Website', source: 'Tavily web search' },
    { id: 'lead-2', name: 'Cake Royale', url: 'https://example.com/b', gap: 'no site', niche: 'bakery', service: 'Website', source: 'Tavily web search' },
    { id: 'lead-3', name: 'Memphis Bakery', url: 'https://example.com/c', gap: 'no site', niche: 'bakery', service: 'Website', source: 'Tavily web search' },
  ];
  ws.demos = [{ id: 'demo-1', lead: "Michael's Bakery", file: 'lrw-demo-michael-s-bakery.html', title: "Michael's Bakery — Website", service: 'Website', madeAt: ts(2026, 12, 26) }];
  ws.drafts = [{ id: 'draft-1', lead: "Michael's Bakery", to: '', subject: 'A simple website', text: 'Hello', status: 'pending', contactRoute: '+1 216-351-7530', contactType: 'phone' }];
  ws.runs = [
    { at: ts(2026, 11, 26, 9, 50), trigger: 'auto', auto: true, summary: 'November run. Nothing was sent.', leads: 3, demos: 1, drafts: 1, durationMs: 12000, status: 'done' },
    { at: ts(2026, 12, 26, 10, 59), trigger: 'manual', summary: 'December run. Nothing was sent.', leads: 3, demos: 1, drafts: 1, durationMs: 28000, status: 'done' },
  ];
  return ws;
}

test('empty workspace dashboard shows real zeros and dashes with reasons', () => {
  const ws = Lrw.defaultWorkspace(ts(2026, 12, 26));
  const d = Dash.computeDashboard(ws, ts(2026, 12, 26));
  assert.equal(d.money.earnedCents, 0);
  assert.equal(d.money.pendingCents, 0);
  assert.equal(d.money.thisMonthCents, 0);
  assert.equal(d.money.lastMonthCents, 0);
  assert.equal(d.money.avgPerDealCents, null);
  assert.equal(d.money.avgPerDealReason, 'No closed deals yet.');
  assert.equal(d.money.note, 'No Stripe payments yet. $0.00 is real.');
  assert.equal(d.funnel.leads, 0);
  assert.equal(d.funnel.demos, 0);
  assert.equal(d.funnel.drafts, 0);
  assert.equal(d.funnel.sent, 0);
  assert.equal(d.funnel.replies, null);
  assert.equal(d.funnel.deals, null);
  assert.match(d.funnel.repliesReason, /AgentMail replies/);
  assert.match(d.funnel.dealsReason, /Closed deals/);
  assert.equal(d.funnel.conversions[0].pct, null);
  assert.equal(d.funnel.conversions[0].reason, 'No leads yet.');
  assert.equal(d.runs.total, 0);
  assert.equal(d.runs.avgMs, null);
  assert.equal(d.runs.avgReason, 'No saved run length yet.');
  assert.equal(d.work.topNiche, null);
  assert.equal(d.work.topSource, null);
  assert.equal(d.work.waitingYes, 0);
  assert.equal(d.chart.months.length, 0);
  assert.equal(d.chart.reason, 'No runs or Stripe payments yet.');
  assert.equal(d.chart.zeroReal, true);
});

test('real 3 leads, 1 demo, 1 draft and two real run months give the same numbers as phone', () => {
  const ws = sampleWorkspace();
  const now = ts(2026, 12, 26, 12, 0);
  const d = Dash.computeDashboard(ws, now);
  assert.equal(d.funnel.leads, 3);
  assert.equal(d.funnel.demos, 1);
  assert.equal(d.funnel.drafts, 1);
  assert.equal(d.funnel.sent, 0);
  assert.equal(d.funnel.conversions[0].pct, 33);
  assert.equal(d.funnel.conversions[1].pct, 100);
  assert.equal(d.funnel.conversions[2].pct, 0);
  assert.equal(d.funnel.conversions[3].pct, null);
  assert.equal(d.runs.done, 2);
  assert.equal(d.runs.failed, 0);
  assert.equal(d.runs.auto, 1);
  assert.equal(d.runs.manual, 1);
  assert.equal(d.runs.avgMs, 20000);
  assert.equal(d.runs.avgReason, 'From 2 runs.');
  assert.equal(d.runs.lastResult, 'December run. Nothing was sent.');
  assert.equal(d.work.topNiche.label, 'bakery');
  assert.equal(d.work.topNiche.count, 3);
  assert.equal(d.work.topSource.label, 'Tavily web search');
  assert.equal(d.work.waitingYes, 1);
  assert.equal(d.money.earnedCents, 0);
  assert.equal(d.money.thisMonthCents, 0);
  assert.equal(d.money.lastMonthCents, 0);
  assert.equal(d.chart.months.length, 2);
  assert.equal(d.chart.months[0].key, '2026-11');
  assert.equal(d.chart.months[0].label, 'Nov 2026');
  assert.equal(d.chart.months[0].earnedCents, 0);
  assert.equal(d.chart.months[0].runs, 1);
  assert.equal(d.chart.months[1].key, '2026-12');
  assert.equal(d.chart.months[1].runs, 1);
  assert.equal(d.chart.zeroReal, true);

  const leads = Dash.dashboardDetail(ws, 'leads', d);
  assert.equal(leads.items.length, 3);
  assert.equal(leads.items[0].url, 'https://example.com/a');
  assert.equal(Dash.dashboardDetail(ws, 'demos', d).items.length, 1);
  const drafts = Dash.dashboardDetail(ws, 'drafts', d);
  assert.equal(drafts.items.length, 1);
  assert.match(drafts.items[0].body, /\+1 216-351-7530/);
  assert.equal(Dash.dashboardDetail(ws, 'month:2026-11', d).items.length, 2);
  assert.match(Dash.dashboardDetail(ws, 'replies', d).emptyReason, /AgentMail replies/);
});

test('confirmed money without dates shows dashes and never invents a monthly amount', () => {
  const ws = Lrw.defaultWorkspace(ts(2026, 12, 26));
  ws.money.earnedCents = 34900;
  ws.money.pendingCents = 34900;
  ws.runs = [{ at: ts(2026, 12, 26), trigger: 'manual', summary: 'Ran.', status: 'done' }];
  const d = Dash.computeDashboard(ws, ts(2026, 12, 26));
  assert.equal(d.money.earnedCents, 34900);
  assert.equal(d.money.thisMonthCents, null);
  assert.equal(d.money.lastMonthCents, null);
  assert.equal(d.money.thisMonthReason, 'No payment dates are stored yet.');
  assert.equal(d.money.avgPerDealCents, null);
  assert.equal(d.money.avgPerDealReason, 'No closed deal count is stored yet.');
  assert.equal(d.chart.months[0].earnedCents, null);
  assert.equal(d.chart.reason, 'Monthly money breakdown is not stored yet.');
  assert.equal(d.chart.zeroReal, false);
  assert.equal(Dash.dashboardDetail(ws, 'earned', d).items[0].title, '$349.00');
});

test('failed runs and partial run lengths are counted from stored fields', () => {
  const ws = Lrw.defaultWorkspace(ts(2026, 12, 26));
  ws.runs = [
    { at: ts(2026, 12, 26, 9, 0), trigger: 'manual', summary: 'Run failed: model call failed', durationMs: 4000 },
    { at: ts(2026, 12, 26, 9, 5), trigger: 'auto', summary: 'Old run.', status: 'done' },
    { at: ts(2026, 12, 26, 9, 10), trigger: 'manual', summary: 'Stopped by Corbin.', status: 'failed', durationMs: 6000 },
  ];
  const d = Dash.computeDashboard(ws, ts(2026, 12, 26));
  assert.equal(d.runs.total, 3);
  assert.equal(d.runs.done, 1);
  assert.equal(d.runs.failed, 2);
  assert.equal(d.runs.auto, 1);
  assert.equal(d.runs.manual, 2);
  assert.equal(d.runs.avgMs, 5000);
  assert.equal(d.runs.avgReason, 'From 2 of 3 runs with a saved length.');
  const failed = Dash.dashboardDetail(ws, 'runs_failed', d);
  assert.equal(failed.items.length, 2);
  assert.equal(failed.items[1].title, 'Run · manual · Dec 26, 2026 09:00');
  assert.equal(Dash.dashboardDetail(ws, 'last_run', d).items.length, 1);
});

test('recordRun stores real length and status fields for the dashboard', async () => {
  const ws = Lrw.defaultWorkspace(ts(2026, 12, 26));
  const fakeStore = { off: () => false, load: () => ws, async update(fn) { fn(ws); return ws; }, clock: () => ts(2026, 12, 26) };
  const proto = Lrw.LrwWorkspace.prototype;
  const p = proto.recordRun.call(fakeStore, { trigger: 'manual', summary: 'Done.', durationMs: 9000, status: 'done' });
  const after = await p;
  const run = after.runs[after.runs.length - 1];
  assert.equal(run.durationMs, 9000);
  assert.equal(run.status, 'done');
  const normalized = Lrw.normalize(after);
  assert.equal(normalized.runs[normalized.runs.length - 1].durationMs, 9000);
  assert.equal(normalized.runs[normalized.runs.length - 1].status, 'done');
});
