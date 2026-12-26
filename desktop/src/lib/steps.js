'use strict';
// Plain human step rows for the chat (piece 26). Tool names and raw JSON stay out of the
// default view; they are kept only in the raw detail behind the Details toggle.

function clean(text, max = 80) {
  return String(text == null ? '' : text).replace(/\s+/g, ' ').trim().slice(0, max);
}

function parseUrl(raw) {
  try { return new URL(String(raw || '').trim()); } catch (e) { return null; }
}

function searchQuery(url) {
  if (!url) return '';
  const host = url.hostname.toLowerCase();
  const isSearch = /(^|\.)google\./.test(host) || host.includes('bing.com') || host.includes('duckduckgo.com') || (host.includes('youtube.com') && url.pathname.startsWith('/results'));
  if (!isSearch) return '';
  const q = url.searchParams.get('q') || url.searchParams.get('query') || url.searchParams.get('search_query') || '';
  return clean(q);
}

function hostName(url) {
  return url.hostname.replace(/^www\./i, '');
}

function pageName(url) {
  const host = hostName(url);
  const parts = url.pathname.split('/').filter(Boolean).slice(0, 3);
  const words = [];
  for (const p of parts) {
    let seg = p.replace(/\.(html?|php|aspx?|jsp)$/i, '');
    try { seg = decodeURIComponent(seg); } catch (e) { /* keep raw */ }
    seg = seg.replace(/[-_+]+/g, ' ').replace(/\b\d{4,}\b/g, '').trim();
    if (!seg) continue;
    if (seg.length > 36) seg = seg.slice(0, 35).trim();
    words.push(seg);
  }
  const tail = words.join(' ').trim();
  return tail ? `${host} ${tail}` : host;
}

function shortName(value) {
  const s = String(value || '').trim();
  if (!s) return '';
  const base = s.split(/[\\/]/).pop() || s;
  return clean(base, 60);
}

function stepLabel(call) {
  const name = String((call && call.name) || '');
  const a = (call && call.args) || {};
  switch (name) {
    case 'open_url': {
      const raw = a.url || a.link || '';
      const u = parseUrl(raw);
      if (!u) return 'Opening the page';
      const q = searchQuery(u);
      if (q) return `Searching the web for: ${clean(q, 70)}`;
      return `Opening page: ${clean(pageName(u), 70)}`;
    }
    case 'read_page': return 'Reading the page';
    case 'click': return `Tapping: ${clean(a.target || a.text || 'the link', 60)}`;
    case 'type_into': return `Typing into: ${clean(a.field || a.name || 'the field', 50)}`;
    case 'scroll': return 'Scrolling the page';
    case 'wait_for': return 'Waiting for the page';
    case 'go_back': return 'Going back a page';
    case 'describe_screen': return 'Checking the screen';
    case 'upload_file': return `Uploading a file: ${clean(shortName(a.path || a.name), 50)}`;
    case 'spawn_agent': return 'Asking the team';
    case 'send_message': return 'Sending a message to the team';
    case 'read_inbox': return 'Waiting for the team';
    case 'delegate_to_bot': return `Asking ${clean(a.bot || a.name || 'another bot', 40)}`;
    case 'join_delegations': return 'Waiting for the other bots';
    case 'remember': return 'Saving a note';
    case 'recall': return a.query ? `Searching notes for: ${clean(a.query, 60)}` : 'Searching saved notes';
    case 'list_files': return 'Listing files';
    case 'read_file': return `Reading file: ${clean(shortName(a.name || a.path), 50)}`;
    case 'write_file': return `Writing a note: ${clean(shortName(a.name), 50)}`;
    case 'make_file': return `Making a file: ${clean(shortName(a.name || a.file), 50)}`;
    case 'make_image': {
      const prompt = clean(a.prompt || a.text || a.description || '', 70);
      const source = String(a.source || a.image || '').trim();
      return source ? `Editing the picture: ${prompt}` : `Making the picture: ${prompt}`;
    }
    case 'open_file': return `Opening file: ${clean(shortName(a.name || a.path), 50)}`;
    case 'share_file': return `Sharing file: ${clean(shortName(a.name), 50)}`;
    case 'set_timer': return `Setting a timer: ${clean(a.what || 'reminder', 50)}`;
    case 'list_timers': return 'Checking timers';
    case 'cancel_timer': return `Cancelling timer #${clean(a.id, 10)}`;
    case 'schedule_job': return `Scheduling a job: ${clean(a.what || 'task', 50)}`;
    case 'notify': return 'Sending a notification';
    case 'ask': return 'Asking Corbin';
    case 'use_skill': return `Using skill: ${clean(a.name || a.skill, 40)}`;
    case 'save_skill': return `Saving a skill: ${clean(a.name, 40)}`;
    case 'list_skills': return 'Listing skills';
    case 'github_list_repos': return 'Checking GitHub repositories';
    case 'github_read_file': return `Reading a GitHub file: ${clean(shortName(a.path), 50)}`;
    case 'github_list_issues': return 'Checking GitHub issues';
    case 'github_read_issue': return `Reading GitHub issue #${clean(a.number, 10)}`;
    case 'github_read_pull': return `Reading GitHub pull request #${clean(a.number, 10)}`;
    case 'github_create_issue': return 'Opening a GitHub issue';
    case 'github_comment': return 'Writing a GitHub comment';
    case 'github_close_issue': return `Closing GitHub issue #${clean(a.number, 10)}`;
    case 'web_search': return `Searching the web for: ${clean(a.query || a.q || '', 70)}`;
    case 'stripe_payment_link': return `Making a payment link for $${clean(a.amount || '', 12)}: ${clean(a.description || a.for || '', 50)}`;
    case 'stripe_list_payments': return 'Checking recent payments';
    case 'stripe_get_payment': return `Reading payment: ${clean(a.id || a.payment_intent || '', 30)}`;
    case 'stripe_refund': return `Refunding $${clean(a.amount || '', 12)} on ${clean(a.payment_intent || a.charge || a.id || '', 30)}`;
    case 'mail_inbox': return "Reading Rook's own inbox";
    case 'mail_read': return `Reading email: ${clean(a.id || a.message_id || '', 30)}`;
    case 'mail_draft': return `Drafting email: ${clean(a.subject || '', 55)}`;
    case 'mail_send': return `Sending email to: ${clean(a.to || a.recipient || '', 55)}`;
    case 'lrw_workspace_read': return 'Reading Local Reach Workshop memory';
    case 'lrw_save_lead': return `Saving lead: ${clean(a.name || a.business || '', 55)}`;
    case 'lrw_make_demo': return `Building demo page: ${clean(a.lead || a.business || a.name || '', 55)}`;
    case 'lrw_open_demo': return `Opening demo page: ${clean(a.file || a.name || a.lead || '', 55)}`;
    case 'lrw_save_draft': return `Writing outreach draft: ${clean(a.subject || a.lead || '', 55)}`;
    case 'lrw_note': return 'Saving what worked and what failed';
    default: return 'Working on the next step';
  }
}

function firstLine(text, max = 80) {
  const line = String(text == null ? '' : text).split(/\r?\n/).map((s) => s.trim()).find((s) => s.length > 0) || '';
  return clean(line.replace(/^Error:\s*/i, ''), max);
}

function itemCount(text) {
  const s = String(text == null ? '' : text);
  const found = s.match(/found\s+(\d+)/i) || s.match(/(\d+)\s+(?:results?|items?|matches?|files?|links?)/i);
  if (found) return Number(found[1]);
  const lines = s.split(/\r?\n/).map((l) => l.trim()).filter((l) => /^(?:[-*•]|\d+[.)])\s+/.test(l) || /^https?:\/\//i.test(l));
  return lines.length >= 3 ? lines.length : 0;
}

/** One short plain result line shown below the step. Readable even when the step failed. */
function resultLine(toolName, ok, text) {
  const raw = String(text == null ? '' : text);
  const pageTool = toolName === 'open_url' || toolName === 'read_page';
  if (!ok) {
    if (pageTool) return 'That page failed to load. Trying another.';
    const line = firstLine(raw, 70);
    return line ? `That did not work: ${line}` : 'That did not work.';
  }
  switch (toolName) {
    case 'open_url':
    case 'read_page': {
      const title = raw.match(/^Title:\s*(.+)$/im);
      if (title && clean(title[1])) return `Page loaded: ${clean(title[1], 55)}`;
      return 'Page loaded';
    }
    case 'list_files':
    case 'recall':
    case 'list_timers':
    case 'list_skills':
    case 'read_inbox':
    case 'join_delegations': {
      if (toolName === 'read_inbox' || toolName === 'join_delegations') return 'Team results are in';
      const n = itemCount(raw);
      if (n) return `Found ${n} item${n === 1 ? '' : 's'}`;
      if (/^no\s|^none\b/i.test(raw.trim())) return 'None found';
      return 'Done';
    }
    case 'spawn_agent': return 'Helper started';
    case 'send_message': return 'Message sent';
    case 'remember': return 'Saved';
    case 'make_image': return 'Picture saved';
    case 'make_file':
    case 'write_file': return 'Saved';
    case 'use_skill': return 'Skill loaded';
    case 'ask': return 'Answered';
    case 'web_search': {
      const n = itemCount(raw);
      return n ? `Found ${n} web results` : 'No results found';
    }
    case 'stripe_payment_link': return raw.includes('Denied:') ? 'Not created: denied' : 'Payment link ready';
    case 'stripe_refund': return raw.includes('Denied:') ? 'Not refunded: denied' : 'Refund done';
    case 'stripe_list_payments': {
      const n = itemCount(raw);
      return n ? `Found ${n} payment${n === 1 ? '' : 's'}` : 'No payments found';
    }
    case 'stripe_get_payment': return 'Payment loaded';
    case 'mail_inbox': {
      const n = itemCount(raw);
      return n ? `Found ${n} message${n === 1 ? '' : 's'}` : 'Inbox empty';
    }
    case 'mail_read': return 'Email loaded';
    case 'mail_draft': return 'Draft saved (not sent)';
    case 'mail_send': return raw.includes('Denied:') ? 'Not sent: denied' : 'Email sent';
    case 'lrw_save_lead': return raw.match(/Leads now: (\d+)/) ? `Lead saved (${raw.match(/Leads now: (\d+)/)[1]} total)` : 'Lead saved';
    case 'lrw_make_demo': return 'Demo page saved';
    case 'lrw_open_demo': return 'Demo page opened';
    case 'lrw_save_draft': return raw.includes('Nothing was sent') ? 'Draft saved (not sent)' : 'Draft saved';
    case 'lrw_note': return 'Note saved';
    case 'lrw_workspace_read': return 'Workshop memory loaded';
    default: {
      const n = itemCount(raw);
      if (n) return `Found ${n} items`;
      return firstLine(raw, 60) || 'Done';
    }
  }
}

function thinkingOf(call) {
  if (!call) return '';
  return clean(call.thinking || call.reason || '', 140);
}

module.exports = { stepLabel, resultLine, thinkingOf, searchQuery, pageName, itemCount, clean };
