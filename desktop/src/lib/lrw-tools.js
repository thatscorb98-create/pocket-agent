'use strict';
// Piece 27 tools: Tavily web search, Stripe payment links/payments/refunds, AgentMail inbox,
// drafts and approved sends, plus Local Reach Workshop workspace tools.
// Every key stays in memory only. Error text is masked before it reaches the chat.

const Keys = require('./keys');
const Lrw = require('./lrw');

const LRW_TOOL_NAMES = [
  'web_search', 'stripe_payment_link', 'stripe_list_payments', 'stripe_get_payment', 'stripe_refund',
  'mail_inbox', 'mail_read', 'mail_draft', 'mail_send',
  'lrw_workspace_read', 'lrw_save_lead', 'lrw_make_demo', 'lrw_open_demo', 'lrw_save_draft', 'lrw_note',
];

const ABL_STRIPE = 'Abliterated mode: Stripe is off. Nothing is sent or saved.';
const ABL_MAIL = 'Abliterated mode: Mail is off. Nothing is sent or saved.';
const ABL_LRW = 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.';

function isOff(runner) {
  return !!(runner.memory && runner.memory.isIncognito && runner.memory.isIncognito());
}

function money(cents) {
  return '$' + (Math.max(0, Number(cents) || 0) / 100).toFixed(2);
}

function clean(v, max = 500) {
  return String(v == null ? '' : v).replace(/\s+/g, ' ').trim().slice(0, max);
}

function result(text, ok = true, extra = {}) {
  return { text, ok, ...extra };
}

async function fetchJson(runner, url, options, keyName, label) {
  const fetchFn = runner.fetchImpl || fetch;
  let res;
  try {
    res = await fetchFn(url, { ...options, signal: AbortSignal.timeout(30000) });
  } catch (e) {
    throw new Error(`${label} could not be reached: ${e && e.message ? e.message : 'network error'}`);
  }
  const raw = await res.text();
  let data = null;
  try { data = raw ? JSON.parse(raw) : null; } catch (e) { data = null; }
  if (!res.ok) {
    const msg = data && (data.error && (data.error.message || data.error)) || raw || '';
    throw new Error(`${label} returned HTTP ${res.status}: ${clean(msg, 180)}`);
  }
  return data || {};
}

async function tavilySearch(runner, a, keys) {
  const rawQ = clean(a.query || a.q || a.text, 300);
  if (!rawQ) return result('Error: web_search needs a query.', false);
  const q = clean(runner.locationQuery ? runner.locationQuery(rawQ) : rawQ, 300);
  if (!keys.tavily) return result('Error: Tavily is not set in this build.', false);
  const n = Math.min(10, Math.max(1, Number(a.max_results) || 5));
  const data = await fetchJson(runner, 'https://api.tavily.com/search', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${keys.tavily}` },
    body: JSON.stringify({ query: q, max_results: n, search_depth: 'basic' }),
  }, 'tavily', 'Web search');
  const rows = Array.isArray(data.results) ? data.results : [];
  if (!rows.length) return result(`Found 0 results for: ${q}\nNo results came back. Try a different query.`);
  const lines = rows.map((r, i) => {
    const title = clean(r.title || 'Result', 140);
    const url = String(r.url || '').trim();
    const snip = clean(r.content || r.snippet || '', 320);
    return `${i + 1}. ${title}\nURL: ${url}\nSnippet: ${snip}`;
  });
  return result(`Found ${rows.length} results for: ${q}\n${lines.join('\n')}`);
}

async function stripeCall(runner, keys, method, path, form) {
  if (!keys.stripeRestricted) throw new Error('Stripe is not set in this build.');
  const headers = { Authorization: 'Basic ' + Buffer.from(keys.stripeRestricted + ':').toString('base64') };
  let url = 'https://api.stripe.com/v1' + path;
  const opts = { method, headers };
  if (form) {
    const body = new URLSearchParams();
    for (const [k, v] of Object.entries(form)) {
      if (v !== undefined && v !== null) body.append(k, String(v));
    }
    opts.headers['Content-Type'] = 'application/x-www-form-urlencoded';
    opts.body = body.toString();
  } else if (method === 'GET') {
    // query already in path
  }
  return fetchJson(runner, url, opts, 'stripe', 'Stripe');
}

function paymentLine(p) {
  const amount = money(p.amount_received != null && Number(p.amount_received) > 0 ? p.amount_received : p.amount);
  const at = p.created ? new Date(Number(p.created) * 1000).toISOString().slice(0, 10) : '';
  const desc = clean(p.description || (p.metadata && p.metadata.purpose) || '', 120);
  return `${p.id || 'unknown'} · ${amount} ${String(p.currency || 'usd').toUpperCase()} · ${p.status || 'unknown'}${at ? ' · ' + at : ''}${desc ? ' · ' + desc : ''}`;
}

async function runStripe(runner, name, a, keys) {
  if (isOff(runner)) return result(ABL_STRIPE, false);
  if (name === 'stripe_payment_link') {
    const dollars = Number(a.amount != null ? a.amount : a.amount_dollars);
    const description = clean(a.description || a.for || a.purpose || '', 200);
    if (!Number.isFinite(dollars) || dollars <= 0) return result('Error: stripe_payment_link needs an amount in US dollars, for example 349.', false);
    if (!description) return result('Error: stripe_payment_link needs a description of what the payment is for.', false);
    const cents = Math.round(dollars * 100);
    const details = {
      title: 'Stripe payment link',
      asked: `Create a payment link for ${money(cents)} for: ${description}`,
      action: 'stripe_payment_link',
      detail: `Amount: ${money(cents)} USD\nWhat it is for: ${description}\nNo link is created until you choose Approve.`,
    };
    if (!runner.approve) return result('Error: approval card is not available here. The payment link was not created.', false);
    const yes = await runner.approve(details);
    if (!yes) return result('Denied: the payment link was not created.', false);
    const data = await stripeCall(runner, keys, 'POST', '/payment_links', {
      'line_items[0][price_data][product_data][name]': description,
      'line_items[0][price_data][product_data][description]': description,
      'line_items[0][price_data][currency]': 'usd',
      'line_items[0][price_data][unit_amount]': cents,
      'line_items[0][quantity]': 1,
    });
    const url = String(data.url || '');
    if (!url) return result('Error: Stripe did not return a payment link URL.', false);
    return result(`Payment link created for ${money(cents)}: ${description}\n${url}`);
  }
  if (name === 'stripe_list_payments') {
    const limit = Math.min(25, Math.max(1, Number(a.limit) || 10));
    const data = await stripeCall(runner, keys, 'GET', `/payment_intents?limit=${limit}`);
    const rows = Array.isArray(data.data) ? data.data : [];
    if (!rows.length) return result('Found 0 payments.');
    return result(`Found ${rows.length} recent payments:\n` + rows.map((p, i) => `${i + 1}. ${paymentLine(p)}`).join('\n'));
  }
  if (name === 'stripe_get_payment') {
    const id = clean(a.id || a.payment_intent || a.payment || '', 120);
    if (!id) return result('Error: stripe_get_payment needs a payment id, for example pi_...', false);
    const p = await stripeCall(runner, keys, 'GET', `/payment_intents/${encodeURIComponent(id)}`);
    return result(`Payment ${p.id}:\n` + paymentLine(p) + `\nAmount received: ${money(p.amount_received != null ? p.amount_received : p.amount)}\n` + `Description: ${clean(p.description || '', 200) || '(none)'}`);
  }
  if (name === 'stripe_refund') {
    const id = clean(a.payment_intent || a.payment || a.charge || a.id || '', 120);
    if (!id) return result('Error: stripe_refund needs a payment id, for example pi_...', false);
    const pi = await stripeCall(runner, keys, 'GET', `/payment_intents/${encodeURIComponent(id)}`);
    const paid = Number(pi.amount_received || pi.amount || 0);
    let cents = paid;
    if (a.amount != null && a.amount !== '') cents = Math.round(Number(a.amount) * 100);
    if (!Number.isFinite(cents) || cents <= 0) return result('Error: the payment has no refundable amount.', false);
    if (cents > paid) return result(`Error: refund ${money(cents)} is more than the payment amount ${money(paid)}.`, false);
    const reasonText = clean(a.reason || 'Customer refund', 200);
    const details = {
      title: 'Stripe refund',
      asked: `Refund ${money(cents)} for payment ${id}`,
      action: 'stripe_refund',
      detail: `Amount: ${money(cents)} USD\nPayment: ${id}\nReason: ${reasonText}\nNothing is refunded until you choose Approve.`,
    };
    if (!runner.approve) return result('Error: approval card is not available here. Nothing was refunded.', false);
    const yes = await runner.approve(details);
    if (!yes) return result('Denied: nothing was refunded.', false);
    const form = { payment_intent: id, amount: cents };
    if (['duplicate', 'fraudulent', 'requested_by_customer'].includes(String(a.reason_code || ''))) form.reason = String(a.reason_code);
    const data = await stripeCall(runner, keys, 'POST', '/refunds', form);
    return result(`Refund ${data.status || 'created'} for ${money(cents)}: ${data.id || 'unknown'} (payment ${id}).`);
  }
  return null;
}

async function ownInbox(runner, keys) {
  if (!keys.agentmail) throw new Error('AgentMail is not set in this build.');
  const data = await fetchJson(runner, 'https://api.agentmail.to/v0/inboxes', {
    method: 'GET', headers: { Authorization: `Bearer ${keys.agentmail}` },
  }, 'agentmail', 'AgentMail');
  const list = Array.isArray(data) ? data : (Array.isArray(data.inboxes) ? data.inboxes : []);
  if (!list.length) throw new Error('No AgentMail inbox was found for Rook.');
  const own = list[0];
  const id = String(own.inbox_id || own.id || own.email || '').trim();
  if (!id) throw new Error('AgentMail did not return an inbox id.');
  return { id, email: String(own.email || own.inbox_id || own.id || '') };
}

async function mailCall(runner, keys, method, path, body) {
  const inbox = await ownInbox(runner, keys);
  const full = `https://api.agentmail.to/v0/inboxes/${encodeURIComponent(inbox.id)}${path}`;
  const opts = { method, headers: { Authorization: `Bearer ${keys.agentmail}` } };
  if (body !== undefined) {
    opts.headers['Content-Type'] = 'application/json';
    opts.body = JSON.stringify(body);
  }
  const data = await fetchJson(runner, full, opts, 'agentmail', 'AgentMail');
  return { data, inbox };
}

async function runMail(runner, name, a, keys) {
  if (isOff(runner)) return result(ABL_MAIL, false);
  if (name === 'mail_inbox') {
    const limit = Math.min(25, Math.max(1, Number(a.limit) || 10));
    const { data, inbox } = await mailCall(runner, keys, 'GET', `/messages?limit=${limit}`);
    const rows = Array.isArray(data) ? data : (Array.isArray(data.messages) ? data.messages : []);
    if (!rows.length) return result(`Found 0 messages in Rook's own inbox (${inbox.email}).`);
    const lines = rows.map((m, i) => {
      const from = typeof m.from === 'string' ? m.from : (Array.isArray(m.from) ? m.from.join(', ') : (m.from && m.from.email) || '');
      return `${i + 1}. ${clean(m.subject || '(no subject)', 120)}\nFrom: ${clean(from, 120)}\nID: ${clean(m.message_id || m.id || '', 100)}`;
    });
    return result(`Found ${rows.length} messages in Rook's own inbox (${inbox.email}):\n` + lines.join('\n'));
  }
  if (name === 'mail_read') {
    const id = clean(a.id || a.message_id || '', 140);
    if (!id) return result('Error: mail_read needs a message id from mail_inbox.', false);
    const { data, inbox } = await mailCall(runner, keys, 'GET', `/messages/${encodeURIComponent(id)}`);
    const from = typeof data.from === 'string' ? data.from : (Array.isArray(data.from) ? data.from.join(', ') : (data.from && data.from.email) || '');
    const text = clean(data.text || data.preview || data.snippet || '', 3000);
    return result(`Message ${id} in Rook's own inbox (${inbox.email}):\nFrom: ${from}\nSubject: ${clean(data.subject || '', 200)}\n\n${text}`);
  }
  if (name === 'mail_draft') {
    const to = clean(a.to || a.recipient || '', 200);
    const subject = clean(a.subject || '', 200);
    const text = String(a.text != null ? a.text : (a.body != null ? a.body : a.message) || '').trim();
    if (!subject) return result('Error: mail_draft needs a subject.', false);
    if (!text) return result('Error: mail_draft needs the full message text.', false);
    const body = { subject, text };
    if (to) body.to = [to];
    const { data } = await mailCall(runner, keys, 'POST', '/drafts', body);
    const draftId = String(data.draft_id || data.id || '').trim();
    return result(`Draft saved in Rook's own inbox${to ? ' for ' + to : ''}. Subject: ${subject}${draftId ? ' (draft ' + draftId + ')' : ''}. Nothing was sent.`);
  }
  if (name === 'mail_send') {
    const to = clean(a.to || a.recipient || '', 200);
    const subject = clean(a.subject || '', 200);
    const text = String(a.text != null ? a.text : (a.body != null ? a.body : a.message) || '').trim();
    if (!to) return result('Error: mail_send needs a recipient email address.', false);
    if (!subject) return result('Error: mail_send needs a subject.', false);
    if (!text) return result('Error: mail_send needs the full message text.', false);
    const details = {
      title: 'Send email',
      asked: `Send email to ${to}`,
      action: 'mail_send',
      detail: `To: ${to}\nSubject: ${subject}\n\n${text}`,
    };
    if (!runner.approve) return result('Error: approval card is not available here. The email was not sent.', false);
    const yes = await runner.approve(details);
    if (!yes) return result('Denied: the email was not sent.', false);
    const { data } = await mailCall(runner, keys, 'POST', '/messages/send', { to: [to], subject, text });
    return result(`Email sent to ${to}. Subject: ${subject}.${data && (data.message_id || data.id) ? ' (id ' + (data.message_id || data.id) + ')' : ''}`);
  }
  return null;
}

function needLrw(runner) {
  if (!runner.lrw) return result('Error: Local Reach Workshop storage is not available here.', false);
  return null;
}

async function runLrw(runner, name, a, keys) {
  if (isOff(runner)) return result(ABL_LRW, false);
  const miss = needLrw(runner);
  if (miss) return miss;
  if (name === 'lrw_workspace_read') {
    const ws = runner.lrw.load();
    return result(Lrw.summaryText(ws));
  }
  if (name === 'lrw_save_lead') {
    const leadName = clean(a.name || a.business || '', 140);
    if (!leadName) return result('Error: lrw_save_lead needs the real business name.', false);
    const url = clean(a.url || a.link || '', 500);
    const address = clean(a.address || a.location || '', 220);
    if (!url && !address) return result('Error: lrw_save_lead needs a real link or address from the search results. Never invent one.', false);
    const now = Date.now();
    const ws = await runner.lrw.update((w) => {
      if (w.leads.some((l) => l.name.toLowerCase() === leadName.toLowerCase())) return;
      w.leads.push({
        id: `lead-${now}-${w.leads.length + 1}`,
        name: leadName,
        address,
        url,
        phone: clean(a.phone || '', 60),
        gap: clean(a.gap || a.why || '', 300),
        niche: clean(a.niche || '', 100),
        service: clean(a.service || 'Website', 100),
        source: clean(a.source || 'Tavily', 100),
        contactForm: /^https?:\/\//i.test(clean(a.contact_form || a.contactForm || '', 500)) ? clean(a.contact_form || a.contactForm, 500) : '',
        foundAt: now,
      });
      Lrw.markNode(w, 'search', 'done', 'Real search results found');
      Lrw.markNode(w, 'save_leads', 'done', `${w.leads.length} real lead(s) saved`);
      if (w.leads.length >= 1) Lrw.markNode(w, 'pick', 'done', clean(a.service || 'Website', 100));
    });
    if (!ws) return result(ABL_LRW, false);
    return result(`Lead saved: ${leadName}${address ? ' — ' + address : ''}${url ? ' — ' + url : ''}. Leads now: ${ws.leads.length}.`);
  }
  if (name === 'lrw_make_demo') {
    const lead = clean(a.lead || a.business || a.name || '', 140);
    if (!lead) return result('Error: lrw_make_demo needs the lead business name.', false);
    const service = clean(a.service || 'Website', 100) || 'Website';
    const title = clean(a.title || '', 160);
    const phone = clean(a.phone || '', 40);
    const address = clean(a.address || '', 200);
    const hook = clean(a.hook || a.line || '', 300);
    const html = Lrw.buildDemoHtml({ lead, service, title, phone, address, hook });
    if (!runner.files) return result('Error: file storage is not available here.', false);
    const fileName = `lrw-demo-${Lrw.slugify(lead)}.html`;
    const written = runner.files.write(fileName, html);
    if (!written || !written.ok) return result(`Error: could not save the demo page: ${(written && written.message) || 'unknown error'}`, false);
    const base = String(written.file).split(/[\\/]/).pop();
    const now = Date.now();
    const ws = await runner.lrw.update((w) => {
      w.demos.push({ id: `demo-${now}-${w.demos.length + 1}`, lead, file: base, title: title || `${lead} — ${service}`, madeAt: now });
      Lrw.markNode(w, 'demo', 'done', base);
    });
    if (runner.notifyFile) runner.notifyFile(written.file);
    return result(`Demo page built for ${lead}: ${base} (${Buffer.byteLength(html)} bytes) in Rook's folder.\nTitle: ${title || `${lead} — ${service}`}`, true, { file: written.file });
  }
  if (name === 'lrw_open_demo') {
    const fileRaw = clean(a.file || a.name || '', 160);
    const ws = runner.lrw.load();
    const demo = ws.demos.find((d) => (fileRaw && d.file === fileRaw) || (a.lead && d.lead.toLowerCase() === clean(a.lead, 140).toLowerCase())) || ws.demos[ws.demos.length - 1];
    if (!demo) return result('Error: no demo page has been built yet. Call lrw_make_demo first.', false);
    const target = runner.files ? runner.files.find(demo.file) : null;
    if (!target) return result(`Error: demo file ${demo.file} was not found in Rook's folder.`, false);
    let opened = '';
    if (runner.openDemo) opened = await runner.openDemo(target, demo);
    else if (runner.openFile) opened = await runner.openFile(target);
    await runner.lrw.update((w) => Lrw.markNode(w, 'show_demo', 'done', demo.file));
    return result(`Opened demo page for ${demo.lead}: ${demo.file}. ${opened || ''}`.trim());
  }
  if (name === 'lrw_save_draft') {
    const lead = clean(a.lead || a.business || '', 140);
    const to = clean(a.to || a.recipient || a.email || '', 200);
    const contactRoute = clean(a.contact_route || a.contactRoute || '', 500);
    const contactType = clean(a.contact_type || a.contactType || '', 40);
    const subject = clean(a.subject || '', 160);
    const text = String(a.text != null ? a.text : (a.body != null ? a.body : a.message) || '').trim();
    if (!subject) return result('Error: lrw_save_draft needs a subject.', false);
    if (!text) return result('Error: lrw_save_draft needs the full outreach message.', false);
    const words = text.split(/\s+/).filter(Boolean).length;
    if (words > 150) return result(`Error: the outreach message is ${words} words. Keep it to 150 words or less.`, false);
    if (!/reply stop and I will not write again\.?/i.test(text)) {
      return result('Error: add the exact opt-out line: If you would rather not hear from me, reply stop and I will not write again.', false);
    }
    if (/\$\d/.test(text) === false) return result('Error: name one real price in USD once in the message, for example $349.', false);
    let providerDraft = '';
    let note = '';
    if (keys.agentmail && /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(to)) {
      try {
        const { data } = await mailCall(runner, keys, 'POST', '/drafts', { to: [to], subject, text });
        providerDraft = String(data.draft_id || data.id || '').trim();
      } catch (e) {
        note = ` AgentMail draft note: ${Keys.maskSecrets(e.message, keys)}. The draft is saved in the workspace.`;
      }
    }
    const now = Date.now();
    const ws = await runner.lrw.update((w) => {
      w.drafts.push({ id: `draft-${now}-${w.drafts.length + 1}`, lead, to, subject, text, status: 'pending', createdAt: now, providerDraft, contactRoute, contactType });
      Lrw.markNode(w, 'draft', 'done', subject);
      Lrw.markNode(w, 'approval', 'blocked', contactRoute ? `Waiting for your yes · contact route: ${contactRoute}` : 'Waiting for your yes');
    });
    if (!ws) return result(ABL_LRW, false);
    return result(`Draft saved in Local Reach Workshop for ${to || lead || 'the lead'}. Subject: ${subject}. Nothing was sent. It waits for Corbin's approval.${contactRoute ? ' Contact route: ' + contactRoute + '.' : ''}${providerDraft ? ' AgentMail draft: ' + providerDraft + '.' : ''}${note}`);
  }
  if (name === 'lrw_note') {
    const worked = clean(a.worked || '', 400);
    const failed = clean(a.failed || '', 400);
    const note = clean(a.note || a.notes || '', 400);
    if (!worked && !failed && !note) return result('Error: lrw_note needs worked, failed or note text.', false);
    await runner.lrw.update((w) => {
      if (worked) w.memory.worked.push(worked);
      if (failed) w.memory.failed.push(failed);
      if (note) w.memory.notes.push(note);
      w.memory.worked = w.memory.worked.slice(-30);
      w.memory.failed = w.memory.failed.slice(-30);
      w.memory.notes = w.memory.notes.slice(-30);
    });
    return result('Workshop memory updated.');
  }
  return null;
}

/** Returns null when the tool name is not handled here. */
async function run(runner, name, a) {
  if (!LRW_TOOL_NAMES.includes(name)) return null;
  const keys = runner.keys || Keys.loadKeys();
  try {
    let out = null;
    if (name === 'web_search') out = await tavilySearch(runner, a, keys);
    else if (name.startsWith('stripe_')) out = await runStripe(runner, name, a, keys);
    else if (name.startsWith('mail_')) out = await runMail(runner, name, a, keys);
    else if (name.startsWith('lrw_')) out = await runLrw(runner, name, a, keys);
    if (out) out.text = Keys.maskSecrets(out.text, keys);
    return out;
  } catch (e) {
    const msg = Keys.maskSecrets(e && e.message ? e.message : 'tool failed', keys);
    return result(`Error: ${msg}`, false);
  }
}

module.exports = { run, LRW_TOOL_NAMES, ABL_STRIPE, ABL_MAIL, ABL_LRW };
