'use strict';
// Piece 29: Local Reach Workshop dashboard rules.
// Same inputs and outputs as the phone DashboardRules.reads only saved workspace data.
// Unknown numbers are null with a one-line reason; nothing is estimated.
const Lrw = require('./lrw');

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function monthKey(ts) {
  const dt = new Date(Number(ts) || 0);
  return `${dt.getUTCFullYear()}-${String(dt.getUTCMonth() + 1).padStart(2, '0')}`;
}
function monthLabel(key) {
  const parts = String(key || '').split('-');
  const y = Number(parts[0]) || 0;
  const m = Number(parts[1]) || 0;
  return (y > 0 && m >= 1 && m <= 12) ? `${MONTHS[m - 1]} ${y}` : String(key || '');
}
function lastMonthKey(now) {
  const d = new Date(Number(now) || Date.now());
  const y = d.getUTCFullYear();
  const m = d.getUTCMonth() - 1;
  if (m < 0) return `${y - 1}-12`;
  return `${y}-${String(m + 1).padStart(2, '0')}`;
}
function durationText(ms) {
  const sec = Math.floor(Math.max(0, Number(ms) || 0) / 1000);
  return sec < 60 ? `${sec}s` : `${Math.floor(sec / 60)}m ${String(sec % 60).padStart(2, '0')}s`;
}
function dollars(cents) { return '$' + (Math.max(0, Number(cents) || 0) / 100).toFixed(2); }
function moneyText(cents) { return cents == null ? '—' : dollars(cents); }
function runFailed(r) {
  const st = String((r && r.status) || '').trim().toLowerCase();
  if (st === 'failed' || st === 'stopped' || st === 'error') return true;
  const s = String((r && r.summary) || '').trim().toLowerCase();
  if (!s) return false;
  return s.startsWith('run failed') || s.startsWith('run stopped') || s.startsWith('stopped by corbin') ||
    s.includes('run stopped:') || s.includes('could not run') || s.includes('off. nothing was read or written') ||
    s.includes('status: stopped early') || s.includes('stopped early. no money loop');
}
function runAuto(r) {
  if (r && r.auto) return true;
  const t = String((r && r.trigger) || '').trim().toLowerCase();
  return t === 'auto' || t === 'alarm' || t === 'service';
}
function runDate(r) {
  const at = Number(r && r.at) || 0;
  if (at <= 0) return 'time not saved';
  const dt = new Date(at);
  const p = (n) => String(n).padStart(2, '0');
  return `${MONTHS[dt.getUTCMonth()]} ${dt.getUTCDate()}, ${dt.getUTCFullYear()} ${p(dt.getUTCHours())}:${p(dt.getUTCMinutes())}`;
}
function runBody(r) {
  const lines = [];
  lines.push(`Trigger: ${r.trigger || 'manual'} · ${runFailed(r) ? 'Failed' : 'Done'}`);
  const ms = Number(r.durationMs) || 0;
  lines.push(ms > 0 ? `Length: ${durationText(ms)}` : 'Length: not saved');
  if (r.leads != null || r.demos != null || r.drafts != null) {
    lines.push(`Leads ${Number(r.leads) || 0} · Demos ${Number(r.demos) || 0} · Drafts ${Number(r.drafts) || 0}`);
  }
  const summary = String(r.summary || '').trim();
  if (summary) lines.push(summary.slice(0, 420));
  return lines.join('\n');
}

function computeDashboard(ws, now = Date.now()) {
  const w = Lrw.normalize(ws);
  const money = w.money || {};
  const earned = Math.max(0, Number(money.earnedCents) || 0);
  const pending = Math.max(0, Number(money.pendingCents) || 0);
  const leads = w.leads || [];
  const demos = w.demos || [];
  const drafts = w.drafts || [];
  const runs = w.runs || [];
  const allZero = earned === 0 && pending === 0;
  const curKey = monthKey(now);
  const prevKey = lastMonthKey(now);
  const moneyOut = {
    earnedCents: earned, pendingCents: pending, thisMonthKey: curKey, lastMonthKey: prevKey,
    note: allZero ? 'No Stripe payments yet. $0.00 is real.' : '',
  };
  if (allZero) {
    Object.assign(moneyOut, { thisMonthCents: 0, lastMonthCents: 0, thisMonthReason: '', lastMonthReason: '' });
  } else {
    Object.assign(moneyOut, { thisMonthCents: null, lastMonthCents: null, thisMonthReason: 'No payment dates are stored yet.', lastMonthReason: 'No payment dates are stored yet.' });
  }
  const dealsClosedRaw = money.dealsClosed != null ? Math.max(0, Number(money.dealsClosed) || 0) : null;
  if (dealsClosedRaw != null && dealsClosedRaw > 0) {
    moneyOut.avgPerDealCents = Math.round(earned / dealsClosedRaw);
    moneyOut.avgPerDealReason = `From ${dealsClosedRaw} closed deals.`;
  } else {
    moneyOut.avgPerDealCents = null;
    moneyOut.avgPerDealReason = (earned === 0 && (dealsClosedRaw == null || dealsClosedRaw === 0)) ? 'No closed deals yet.' : 'No closed deal count is stored yet.';
  }

  const sent = drafts.filter((d) => String(d.status || '').trim().toLowerCase() === 'sent').length;
  const replies = Array.isArray(ws && ws.replies) ? ws.replies.length : null;
  const deals = dealsClosedRaw;
  const repliesReason = replies == null ? 'AgentMail replies are not stored in the workspace yet.' : '';
  const dealsReason = deals == null ? 'Closed deals are not stored in the workspace yet.' : '';
  const pct = (num, den, denReason, numReason) => {
    if (num == null) return { pct: null, reason: numReason };
    if (den <= 0) return { pct: null, reason: denReason };
    return { pct: Math.round((num * 100) / den), reason: '' };
  };
  const conversions = [
    { from: 'Leads', to: 'Demos', ...pct(demos.length, leads.length, 'No leads yet.', '') },
    { from: 'Demos', to: 'Drafts', ...pct(drafts.length, demos.length, 'No demos yet.', '') },
    { from: 'Drafts', to: 'Sent', ...pct(sent, drafts.length, 'No drafts yet.', '') },
    { from: 'Sent', to: 'Replies', ...pct(replies, sent, 'No sent messages yet.', repliesReason) },
    { from: 'Replies', to: 'Deals', ...pct(deals, replies == null ? 0 : replies, 'No replies yet.', replies == null ? repliesReason : dealsReason) },
  ];
  const funnel = {
    leads: leads.length, demos: demos.length, drafts: drafts.length, sent,
    replies, deals, repliesReason, dealsReason, conversions,
  };

  let failed = 0; let auto = 0; let manual = 0; let durSum = 0; let durCount = 0; let lastAt = 0; let lastResult = ''; let lastTrigger = '';
  for (const r of runs) {
    if (runFailed(r)) failed += 1;
    if (runAuto(r)) auto += 1; else manual += 1;
    const ms = Number(r.durationMs) || 0;
    if (ms > 0) { durSum += ms; durCount += 1; }
    const at = Number(r.at) || 0;
    if (at >= lastAt) { lastAt = at; lastResult = String(r.summary || '').trim().slice(0, 240); lastTrigger = r.trigger || 'manual'; }
  }
  const runsOut = {
    total: runs.length, done: runs.length - failed, failed, lastAt, lastResult, lastTrigger, auto, manual, durationRuns: durCount,
    avgMs: durCount > 0 ? Math.round(durSum / durCount) : null,
    avgReason: durCount > 0 ? (durCount < runs.length ? `From ${durCount} of ${runs.length} runs with a saved length.` : `From ${durCount} runs.`) : 'No saved run length yet.',
  };

  const topLeadField = (field, fallbackField, emptyReason) => {
    const counts = new Map();
    for (const l of leads) {
      let v = String((l && l[field]) || '').trim();
      if (!v && fallbackField) v = String((l && l[fallbackField]) || '').trim();
      if (v) counts.set(v, (counts.get(v) || 0) + 1);
    }
    if (!counts.size) return { top: null, reason: emptyReason };
    const best = Array.from(counts.entries()).sort((a, b) => b[1] - a[1] || a[0].toLowerCase().localeCompare(b[0].toLowerCase()))[0];
    return { top: { label: best[0], count: best[1] }, reason: '' };
  };
  const nicheTop = topLeadField('niche', 'service', 'No niche or service is stored on leads yet.');
  const sourceTop = topLeadField('source', null, 'No lead source is stored yet.');
  let waitingYes = 0;
  const waitingNames = new Set();
  for (const d of drafts) {
    const st = String(d.status || 'pending').trim().toLowerCase();
    if (st === 'pending' || st === 'blocked') {
      const name = String(d.lead || '').trim().toLowerCase();
      if (name) waitingNames.add(name); else waitingYes += 1;
    }
  }
  waitingYes += waitingNames.size;
  const work = {
    topNiche: nicheTop.top, topNicheReason: nicheTop.reason,
    topSource: sourceTop.top, topSourceReason: sourceTop.reason,
    waitingYes,
  };

  const runMonths = runs.filter((r) => (Number(r.at) || 0) > 0).map((r) => monthKey(r.at));
  const monthKeys = Array.from(new Set(runMonths)).sort();
  const months = monthKeys.map((key) => ({
    key, label: monthLabel(key),
    earnedCents: allZero ? 0 : null, pendingCents: allZero ? 0 : null,
    runs: runMonths.filter((k) => k === key).length,
  }));
  let chartReason = '';
  if (!monthKeys.length) chartReason = allZero ? 'No runs or Stripe payments yet.' : 'No monthly breakdown is stored yet.';
  else if (!allZero) chartReason = 'Monthly money breakdown is not stored yet.';
  const chart = { months, reason: chartReason, zeroReal: allZero, maxCents: 0 };

  return { generatedAt: now, money: moneyOut, funnel, runs: runsOut, work, chart };
}

function dashboardDetail(ws, key, data) {
  const w = Lrw.normalize(ws);
  const d = data || computeDashboard(w);
  const items = [];
  let title = String(key || '');
  let reason = '';
  const add = (titleText, body, url = '') => items.push({ title: titleText, body: body || '', url: url || '' });
  const leads = w.leads || [];
  const demos = w.demos || [];
  const drafts = w.drafts || [];
  const runs = w.runs || [];
  const addLeads = (filter) => leads.forEach((l) => {
    if (!filter(l)) return;
    const bits = [];
    if (l.address) bits.push(l.address);
    if (l.gap) bits.push('Gap: ' + l.gap);
    if (l.niche) bits.push('Niche: ' + l.niche);
    if (l.service) bits.push('Service: ' + l.service);
    if (l.source) bits.push('Source: ' + l.source);
    if (l.phone) bits.push('Phone: ' + l.phone);
    if (l.url) bits.push(l.url);
    add(l.name || 'Lead', bits.join('\n'), l.url || '');
  });
  const addDrafts = (filter) => drafts.forEach((dr) => {
    if (!filter(dr)) return;
    const bits = ['To: ' + (dr.to || 'no email yet')];
    if (dr.contactRoute) bits.push('Contact route: ' + (dr.contactType || 'contact') + ' — ' + dr.contactRoute);
    bits.push('Subject: ' + (dr.subject || ''));
    bits.push('Status: ' + (dr.status || 'pending'));
    add(dr.lead || dr.subject || 'Draft', bits.join('\n'));
  });
  const addRuns = (filter) => {
    for (let i = runs.length - 1; i >= 0; i -= 1) {
      const r = runs[i];
      if (!filter(r)) continue;
      add(`Run · ${r.trigger || 'manual'} · ${runDate(r)}`, runBody(r));
    }
  };
  if (key === 'leads') { title = 'Leads found'; addLeads(() => true); }
  else if (key === 'demos') {
    title = 'Demos built';
    for (const dm of demos) {
      const made = Number(dm.madeAt) || 0;
      const whenText = made > 0 ? runDate({ at: made }).split(' ').slice(0, 3).join(' ') : '';
      add(dm.title || dm.lead || 'Demo', [`File: ${dm.file || ''}`, `Service: ${dm.service || ''}`, whenText].filter(Boolean).join('\n'));
    }
  }
  else if (key === 'drafts') { title = 'Drafts written'; addDrafts(() => true); }
  else if (key === 'sent') {
    title = 'Messages sent';
    addDrafts((dr) => String(dr.status || '').trim().toLowerCase() === 'sent');
    if (!items.length) reason = 'No sent messages are stored in the workspace yet.';
  }
  else if (key === 'replies') { title = 'Replies received'; reason = d.funnel.repliesReason || 'No replies stored yet.'; }
  else if (key === 'deals') { title = 'Deals closed'; reason = d.funnel.dealsReason || 'No closed deals stored yet.'; }
  else if (key === 'earned') {
    title = 'Earned to date';
    add(dollars(d.money.earnedCents), d.money.earnedCents === 0 ? 'No Stripe payments yet. Zero is real.' : 'Stored Stripe-confirmed total in the workspace money field.');
  }
  else if (key === 'pending') {
    title = 'Pending';
    add(dollars(d.money.pendingCents), d.money.pendingCents === 0 ? 'No unpaid Stripe payment links are stored.' : 'Unpaid Stripe payment links stored in the workspace money field.');
  }
  else if (key === 'this_month') {
    title = 'This month';
    if (d.money.thisMonthCents == null) reason = d.money.thisMonthReason;
    else add(dollars(d.money.thisMonthCents), d.money.thisMonthCents === 0 ? 'No Stripe payments this month. Zero is real.' : 'Stored confirmed money this month.');
  }
  else if (key === 'last_month') {
    title = 'Last month';
    if (d.money.lastMonthCents == null) reason = d.money.lastMonthReason;
    else add(dollars(d.money.lastMonthCents), d.money.lastMonthCents === 0 ? 'No Stripe payments last month. Zero is real.' : 'Stored confirmed money last month.');
  }
  else if (key === 'avg_deal') {
    title = 'Average per deal';
    if (d.money.avgPerDealCents == null) reason = d.money.avgPerDealReason;
    else add(dollars(d.money.avgPerDealCents), d.money.avgPerDealReason);
  }
  else if (key === 'runs_done') { title = 'Runs done'; addRuns((r) => !runFailed(r)); }
  else if (key === 'runs_failed') { title = 'Runs failed'; addRuns((r) => runFailed(r)); if (!items.length) reason = 'No failed runs are stored.'; }
  else if (key === 'last_run') {
    title = 'Last run';
    let best = null; let bestAt = -1;
    for (const r of runs) { const at = Number(r.at) || 0; if (at > bestAt) { bestAt = at; best = r; } }
    if (best) add(`Run · ${best.trigger || 'manual'} · ${runDate(best)}`, runBody(best));
    else reason = 'No runs yet.';
  }
  else if (key === 'avg_run') {
    title = 'Average run length';
    if (d.runs.avgMs == null) reason = d.runs.avgReason;
    else { add(durationText(d.runs.avgMs), d.runs.avgReason); addRuns((r) => (Number(r.durationMs) || 0) > 0); }
  }
  else if (key === 'auto_runs') { title = 'Automatic runs'; addRuns((r) => runAuto(r)); if (!items.length) reason = 'No automatic runs yet.'; }
  else if (key === 'manual_runs') { title = 'Manual runs'; addRuns((r) => !runAuto(r)); if (!items.length) reason = 'No manual runs yet.'; }
  else if (key === 'top_niche') {
    title = 'Top niche or service';
    if (!d.work.topNiche) reason = d.work.topNicheReason;
    else addLeads((l) => (String(l.niche || '').trim() || String(l.service || '').trim()) === d.work.topNiche.label);
  }
  else if (key === 'top_source') {
    title = 'Top lead source';
    if (!d.work.topSource) reason = d.work.topSourceReason;
    else addLeads((l) => String(l.source || '').trim() === d.work.topSource.label);
  }
  else if (key === 'waiting_yes') {
    title = 'Leads waiting on your yes';
    addDrafts((dr) => ['pending', 'blocked'].includes(String(dr.status || 'pending').trim().toLowerCase()));
    if (!items.length) reason = 'No drafts wait on your yes.';
  }
  else if (key.startsWith('month:')) {
    const mk = key.slice('month:'.length);
    title = 'Money · ' + monthLabel(mk);
    const m = d.chart.months.find((x) => x.key === mk);
    if (!m) reason = 'No saved data for this month.';
    else {
      const line = `Stored confirmed money: ${dollars(m.earnedCents)} earned · ${dollars(m.pendingCents)} pending.`;
      add('Month total', line + (m.earnedCents === 0 && m.pendingCents === 0 ? '\nNo Stripe payments this month. Zero is real.' : ''));
      let count = 0;
      for (let i = runs.length - 1; i >= 0; i -= 1) {
        const r = runs[i];
        if ((Number(r.at) || 0) > 0 && monthKey(r.at) === mk) { count += 1; add(`Run · ${r.trigger || 'manual'} · ${runDate(r)}`, runBody(r)); }
      }
      if (!count) add('No runs this month', `No run history is stored for ${monthLabel(mk)}.`);
    }
  }
  else reason = 'No items for this number.';
  return { title, items, emptyReason: reason };
}

module.exports = { computeDashboard, dashboardDetail, monthKey, monthLabel, durationText, runFailed, runAuto, dollars, moneyText };
