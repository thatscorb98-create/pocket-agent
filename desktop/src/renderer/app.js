'use strict';
/* Rook desktop window. Talks to the main process only through window.rook (preload.js). */

const $ = (id) => document.getElementById(id);

const ICONS = {
  rook: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M6 4h3v3h2V4h2v3h2V4h3v4l-2 2v3h2l1 5H4l1-5h2V9L6 8z"/><path d="M5 18h14v2H5z"/></svg>',
  star: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3.5l2.6 5.3 5.9.8-4.3 4.1 1 5.8-5.2-2.8-5.2 2.8 1-5.8-4.3-4.1 5.9-.8z"/></svg>',
  gear: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="3.2"/><path d="M12 2.8v2.6M12 18.6v2.6M2.8 12h2.6M18.6 12h2.6M5.5 5.5l1.9 1.9M16.6 16.6l1.9 1.9M18.5 5.5l-1.9 1.9M7.4 16.6l-1.9 1.9"/></svg>',
  attach: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M20 11.5l-8 8a5 5 0 0 1-7-7l8.5-8.5a3.4 3.4 0 0 1 4.8 4.8l-8.2 8.2a1.8 1.8 0 0 1-2.6-2.6l7.4-7.4"/></svg>',
  send: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M12 19V5M6 11l6-6 6 6"/></svg>',
  copy: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><rect x="8" y="8" width="11" height="12" rx="2"/><path d="M5 16V6a2 2 0 0 1 2-2h9"/></svg>',
  retry: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M4 12a8 8 0 1 0 2.6-5.9"/><path d="M4 4v4.5h4.5"/></svg>',
  check: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>',
  close: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M6 6l12 12M18 6L6 18"/></svg>',
  chevron: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M9 5l7 7-7 7"/></svg>',
  file: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4M9 12h6M9 16h6"/></svg>',
  image: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="5" width="18" height="14" rx="2"/><circle cx="8.5" cy="10" r="1.5"/><path d="M4 17l5-5 4 4 3-3 4 4"/></svg>',
};

let mode = 'NORMAL';
let busy = false;
let live = null; // { row, textEl }
let pendingAttachments = [];
let currentView = 'chat';
let syncState = null;
let lastGithubCode = null;
let currentHandoffs = [];
let handoffNodes = new Map();
let botChat = null;
let pendingBotChat = null;
const bubbleMeta = new WeakMap();
let sheetInfo = null;
let updateState = null;
let updateDismissed = false;
let updateDismissedVersion = '';
let whatsNewState = { show: false, version: '', title: '', notes: [] };

function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

function toast(msg) {
  const t = $('toast');
  t.textContent = msg;
  t.classList.remove('hidden');
  clearTimeout(toast._t);
  toast._t = setTimeout(() => t.classList.add('hidden'), 2600);
}

function applyMode(modeName) {
  mode = modeName === 'ABLITERATED' ? 'ABLITERATED' : 'NORMAL';
  const abl = mode === 'ABLITERATED';
  document.body.classList.toggle('mode-abliterated', abl);
  document.body.classList.toggle('mode-normal', !abl);
  $('modePill').textContent = abl ? 'Abliterated' : 'Online';
  $('incognitoBadge').classList.toggle('hidden', !abl);
  $('normalBtn').classList.toggle('active', !abl);
  $('abliBtn').classList.toggle('active', abl);
  $('input').placeholder = abl ? 'incognito: message' : 'type a message';
  $('composerNote').textContent = abl ? 'Incognito: nothing from this chat is saved. Temp files are deleted when you leave this mode or close the app.' : 'Enter sends. Shift+Enter adds a new line.';
  const notice = $('notice');
  if (abl) {
    notice.textContent = 'Incognito session. Nothing from this chat is saved to memory. Its temp files are wiped when you leave this mode or close the app.';
    notice.classList.remove('hidden');
  } else {
    notice.classList.add('hidden');
  }
  // Abliterated never shows the update card or the What's new card.
  if (typeof renderUpdate === 'function') renderUpdate();
  if (typeof renderWhatsNew === 'function') renderWhatsNew();
  const wtab = document.querySelector('.tab-btn[data-view="workshop"]');
  if (wtab) wtab.classList.toggle('hidden', abl);
  if (abl && currentView === 'workshop') showView('chat');
  $('attachStatus').classList.toggle('hidden', pendingAttachments.length === 0);
  renderAttachStatus();
}

function fmtBytes(n) {
  const v = Number(n) || 0;
  if (v >= 1024 * 1024) return (v / (1024 * 1024)).toFixed(1) + ' MB';
  if (v >= 1024) return (v / 1024).toFixed(0) + ' KB';
  return v + ' bytes';
}

function renderWhatsNew() {
  const wrap = $('whatsNewWrap');
  if (!wrap) return;
  const w = whatsNewState || {};
  const visible = mode === 'NORMAL' && !!w.show;
  wrap.classList.toggle('hidden', !visible);
  if (!visible) return;
  $('whatsNewTitle').textContent = w.title || `What's new in Rook ${w.version || ''}`.trim();
  const list = $('whatsNewList');
  list.innerHTML = '';
  for (const line of (w.notes || [])) list.appendChild(el('li', null, line));
}

function renderUpdate() {
  const wrap = $('updateWrap');
  if (!wrap) return;
  const u = updateState;
  const visible = !!(mode !== 'ABLITERATED' && u && u.available && !updateDismissed);
  wrap.classList.toggle('hidden', !visible);
  if (!visible) return;
  $('updateTitle').textContent = `Rook ${u.version} is ready`;
  const line = $('updateLine');
  const err = $('updateError');
  const prog = $('updateProgress');
  const bar = $('updateProgressBar');
  const btn = $('updateBtn');
  const later = $('updateLaterBtn');
  const skip = $('updateSkipBtn');
  const active = u.phase === 'downloading' || u.phase === 'installing';
  if (u.phase === 'downloading') {
    const pct = u.total ? Math.max(0, Math.min(100, Math.round((u.received * 100) / u.total))) : 0;
    line.textContent = `Downloading Rook ${u.version}... ${pct}% of ${fmtBytes(u.total || u.size)}`;
    prog.classList.remove('hidden');
    bar.style.width = pct + '%';
    err.classList.add('hidden');
  } else if (u.phase === 'installing') {
    line.textContent = 'Installing over the old version and restarting Rook...';
    prog.classList.add('hidden');
    err.classList.add('hidden');
  } else if (u.phase === 'waiting') {
    line.textContent = 'A job is running. Rook will update when the job finishes.';
    prog.classList.add('hidden');
    err.classList.add('hidden');
  } else {
    line.textContent = `Version ${u.version} · Download size ${fmtBytes(u.size)}`;
    prog.classList.add('hidden');
    if (u.phase === 'error') {
      err.textContent = u.error || 'Update failed.';
      err.classList.remove('hidden');
    } else {
      err.classList.add('hidden');
    }
  }
  btn.textContent = u.phase === 'error' ? 'Try again' : (active ? 'Updating...' : 'Update');
  btn.disabled = active;
  later.disabled = active;
  skip.disabled = active;
}

function renderAttachStatus() {
  const box = $('attachStatus');
  box.innerHTML = '';
  if (!pendingAttachments.length) { box.classList.add('hidden'); return; }
  box.classList.remove('hidden');
  box.appendChild(el('span', 'muted', 'Attached: '));
  pendingAttachments.forEach((a, i) => {
    const chip = el('span', 'attach-chip', a.name + ' ×');
    chip.title = 'Click to remove';
    chip.onclick = () => { pendingAttachments.splice(i, 1); renderAttachStatus(); };
    box.appendChild(chip);
  });
}

function scrollToBottom() {
  const s = $('chatScroll');
  s.scrollTop = s.scrollHeight;
}

function renderWelcome() {
  const w = el('div', 'welcome');
  w.appendChild(el('h2', null, mode === 'ABLITERATED' ? "Hi Corbin. I'm Rook. Incognito." : "Hi Corbin. I'm Rook."));
  w.appendChild(el('p', null, mode === 'ABLITERATED'
    ? 'Ask anything. This session is not saved to memory and its temp files are deleted when you leave Abliterated mode or close the app.'
    : 'Ask a question, make a file, draw a picture, or hand me a web page to read.'));
  const sug = el('div', 'suggestions');
  const prompts = mode === 'ABLITERATED'
    ? ['Write a short story about a lighthouse', 'Draw a picture of a rook on a dark red board']
    : ['Remember that my favourite colour is teal', 'Write a notes.md file with three project ideas', 'Draw a picture of a rook on a dark blue board', 'Open example.com and tell me its title'];
  for (const p of prompts) {
    const b = el('button', 'suggestion', p);
    b.onclick = () => { $('input').value = p; $('input').focus(); autoGrow(); };
    sug.appendChild(b);
  }
  w.appendChild(sug);
  $('messages').appendChild(w);
}

function addUserBubble(text, attachments) {
  const row = el('div', 'bubble-row user');
  const b = el('div', 'bubble user-bubble');
  const t = el('p', 'bubble-text', text || (attachments && attachments.length ? 'Read this file.' : ''));
  b.appendChild(t);
  if (attachments && attachments.length) b.appendChild(el('div', 'file-sub', '[Attached: ' + attachments.join(', ') + ']'));
  row.appendChild(b);
  $('messages').appendChild(row);
  scrollToBottom();
}

function addActions(bubble, text, isLastAgent) {
  const row = el('div', 'bubble-actions');
  const copy = el('button', 'mini-btn', 'Copy');
  copy.onclick = () => { window.rook.copy(text); toast('Copied.'); };
  row.appendChild(copy);
  if (isLastAgent) {
    const retry = el('button', 'mini-btn', 'Retry');
    retry.onclick = () => retryLast(text);
    row.appendChild(retry);
  }
  bubble.appendChild(row);
}

function addAgentBubble(text, isError, isLastAgent, meta) {
  const row = el('div', 'bubble-row agent');
  const b = el('div', 'bubble agent-bubble' + (isError ? ' error' : ''));
  const t = el('p', 'bubble-text', text);
  b.appendChild(t);
  if (!isError) addActions(b, text, isLastAgent);
  row.appendChild(b);
  $('messages').appendChild(row);
  const info = {
    row, b, reply: String(text || ''), isError: !!isError, finished: !!isError,
    job: (meta && meta.job) || '', steps: (meta && meta.steps) || [], offerShown: false, offerEl: null,
  };
  bubbleMeta.set(b, info);
  attachBubbleLongPress(b, info);
  scrollToBottom();
  return { row, b, t, info };
}

function hideBubbleMenu() {
  const m = $('bubbleMenu');
  if (m) { m.classList.add('hidden'); m.innerHTML = ''; }
}

function hideSkillSheet() {
  const s = $('skillSheet');
  if (s) s.classList.add('hidden');
  sheetInfo = null;
}

function skillActionLabel(action) {
  if (action === 'save_skill') return 'Save as skill';
  if (action === 'copy') return 'Copy';
  if (action === 'delete') return 'Delete';
  return '';
}

function openSkillSheet(info) {
  if (mode === 'ABLITERATED') { toast('Skills are off in Abliterated mode. Nothing is saved.'); return; }
  hideBubbleMenu();
  const draft = window.rook.skillDraft(info.job || '', info.steps || [], info.reply || '');
  sheetInfo = info;
  $('skillName').value = draft.name;
  $('skillSteps').value = draft.steps;
  $('skillError').textContent = '';
  $('skillSaveBtn').disabled = false;
  $('skillSheet').classList.remove('hidden');
  $('skillName').focus();
}

function openBubbleMenu(x, y, info) {
  hideBubbleMenu();
  const actions = window.rook.skillActions({ role: 'agent', isError: info.isError, text: info.reply, isNormal: mode === 'NORMAL' });
  if (!actions || !actions.length) return;
  const menu = $('bubbleMenu');
  menu.innerHTML = '';
  for (const action of actions) {
    const btn = el('button', action === 'delete' ? 'danger' : '', skillActionLabel(action));
    btn.type = 'button';
    btn.onclick = () => {
      hideBubbleMenu();
      if (action === 'save_skill') openSkillSheet(info);
      else if (action === 'copy') { window.rook.copy(info.reply); toast('Copied.'); }
      else if (action === 'delete') {
        if (info.offerEl) info.offerEl.remove();
        info.row.remove();
      }
    };
    menu.appendChild(btn);
  }
  menu.classList.remove('hidden');
  const w = menu.offsetWidth || 170;
  const h = menu.offsetHeight || 120;
  const left = Math.min(Math.max(8, x), Math.max(8, window.innerWidth - w - 8));
  const top = Math.min(Math.max(8, y), Math.max(8, window.innerHeight - h - 8));
  menu.style.left = left + 'px';
  menu.style.top = top + 'px';
}

function attachBubbleLongPress(b, info) {
  let timer = null;
  let sx = 0, sy = 0;
  const cancel = () => { if (timer) { clearTimeout(timer); timer = null; } };
  b.addEventListener('pointerdown', (e) => {
    if (e.button !== 0 || !info.finished) return;
    sx = e.clientX; sy = e.clientY;
    cancel();
    timer = setTimeout(() => { timer = null; openBubbleMenu(sx, sy, info); }, 520);
  });
  b.addEventListener('pointermove', (e) => { if (timer && Math.hypot(e.clientX - sx, e.clientY - sy) > 8) cancel(); });
  ['pointerup', 'pointerleave', 'pointercancel'].forEach((ev) => b.addEventListener(ev, cancel));
  b.addEventListener('contextmenu', (e) => {
    e.preventDefault(); cancel();
    if (info.finished) openBubbleMenu(e.clientX, e.clientY, info);
  });
}

function addSkillOffer(info) {
  if (mode !== 'NORMAL' || !info || info.offerShown || info.isError) return;
  const line = el('div', 'skill-offer');
  line.appendChild(el('span', 'skill-offer-text', 'Save this as a skill?'));
  const save = el('button', 'mini-btn save', 'Save');
  save.type = 'button';
  save.onclick = () => { line.remove(); info.offerEl = null; openSkillSheet(info); };
  const no = el('button', 'mini-btn', 'No');
  no.type = 'button';
  no.onclick = () => { line.remove(); info.offerEl = null; };
  line.appendChild(save);
  line.appendChild(no);
  $('messages').appendChild(line);
  info.offerShown = true;
  info.offerEl = line;
  scrollToBottom();
}

function addStep(label, state, opts) {
  const o = opts || {};
  const row = el('div', 'step-row ' + state);
  const icon = el('span', 'step-icon');
  icon.innerHTML = state === 'done' ? ICONS.check : state === 'failed' ? ICONS.close : ICONS.chevron;
  const body = el('div', 'step-body');
  if (o.thinking) body.appendChild(el('div', 'step-thinking', o.thinking));
  const main = el('div', 'step-main');
  const txt = el('span', 'step-label', label + (state === 'failed' ? ' (failed)' : ''));
  main.appendChild(txt);
  const rawText = [o.raw, o.rawResult].filter(Boolean).join('\n');
  let rawEl = null;
  if (rawText) {
    const toggle = el('button', 'step-toggle', 'Details');
    toggle.type = 'button';
    rawEl = el('pre', 'step-raw hidden', rawText);
    toggle.onclick = () => rawEl.classList.toggle('hidden');
    main.appendChild(toggle);
  }
  body.appendChild(main);
  if (state !== 'running' && o.text) body.appendChild(el('div', 'step-result', o.text));
  if (rawEl) body.appendChild(rawEl);
  row.appendChild(icon);
  row.appendChild(body);
  $('messages').appendChild(row);
  scrollToBottom();
  return { row, txt, label, body, rawEl };
}

const viewerState = { zoom: 1, x: 0, y: 0, img: null, dragging: false, sx: 0, sy: 0 };

function applyViewerTransform() {
  const img = viewerState.img;
  if (!img) return;
  img.style.transform = `translate(${viewerState.x}px, ${viewerState.y}px) scale(${viewerState.zoom})`;
}

function viewerFit() {
  viewerState.zoom = 1; viewerState.x = 0; viewerState.y = 0;
  applyViewerTransform();
}

function viewerZoom(delta) {
  viewerState.zoom = Math.min(5, Math.max(0.5, viewerState.zoom + delta));
  applyViewerTransform();
}

function closeImageLightbox() {
  const box = $('imageLightbox');
  if (!box) return;
  box.classList.add('hidden');
  const stage = $('viewerStage');
  if (stage) stage.innerHTML = '';
  viewerState.img = null; viewerState.zoom = 1; viewerState.x = 0; viewerState.y = 0;
}

async function openFileViewer(filePath) {
  const r = await window.rook.fileView(filePath);
  if (!r || !r.ok) { toast((r && r.error) || 'Could not open the file.'); return; }
  const box = $('imageLightbox');
  const stage = $('viewerStage');
  const isImage = r.kind === 'image' && r.dataUrl && !r.error;
  $('viewerTitle').textContent = r.name || 'File';
  const bits = [r.type || 'File'];
  if (typeof r.bytes === 'number') bits.push(`${r.bytes} bytes`);
  if (r.kind === 'pdf' && r.pages) bits.push(`${r.pages} page${r.pages === 1 ? '' : 's'}`);
  $('viewerMeta').textContent = bits.join(' · ');
  for (const id of ['viewerZoomOut', 'viewerZoomIn', 'viewerFit']) {
    const b = $(id);
    if (b) b.classList.toggle('hidden', !isImage);
  }
  stage.innerHTML = '';
  viewerState.img = null;
  if (isImage) {
    const img = el('img');
    img.alt = r.name || 'Picture';
    img.src = r.dataUrl;
    img.draggable = false;
    img.onerror = () => { stage.innerHTML = ''; const info = el('div', 'viewer-info', 'Rook could not read this image. It may be damaged.'); stage.appendChild(info); };
    img.addEventListener('pointerdown', (e) => {
      viewerState.dragging = true; viewerState.sx = e.clientX - viewerState.x; viewerState.sy = e.clientY - viewerState.y;
      img.classList.add('dragging'); img.setPointerCapture(e.pointerId);
    });
    img.addEventListener('pointermove', (e) => {
      if (!viewerState.dragging) return;
      viewerState.x = e.clientX - viewerState.sx; viewerState.y = e.clientY - viewerState.sy;
      applyViewerTransform();
    });
    img.addEventListener('pointerup', () => { viewerState.dragging = false; img.classList.remove('dragging'); });
    img.addEventListener('dblclick', () => { if (viewerState.zoom > 1) viewerFit(); else { viewerState.zoom = 2; applyViewerTransform(); } });
    img.addEventListener('wheel', (e) => { e.preventDefault(); viewerZoom(e.deltaY < 0 ? 0.25 : -0.25); }, { passive: false });
    stage.appendChild(img);
    viewerState.img = img;
    viewerFit();
  } else if (r.error) {
    stage.appendChild(el('div', 'viewer-info', r.error));
  } else {
    if (r.partial) stage.appendChild(el('div', 'viewer-note', r.partial));
    if (r.text && r.kind === 'other') {
      stage.appendChild(el('div', 'viewer-info', r.text));
    } else {
      const pre = el('pre', 'viewer-text', r.text || (r.info || 'This file is empty.'));
      stage.appendChild(pre);
    }
  }
  box.classList.remove('hidden');
}

function addFileCard(name, path) {
  const card = el('div', 'file-card');
  const ext = (name.split('.').pop() || '').toLowerCase();
  const isImg = ['png', 'jpg', 'jpeg', 'webp', 'gif'].includes(ext);
  if (isImg) card.classList.add('has-image');
  const row = el('div', 'file-row');
  const icon = el('span', 'file-icon');
  icon.innerHTML = isImg ? ICONS.image : ICONS.file;
  const meta = el('div', 'file-meta');
  meta.appendChild(el('div', 'file-name', name));
  meta.appendChild(el('div', 'file-sub', (isImg ? 'Image' : ext ? ext.toUpperCase() : 'File') + " · Rook's folder under Documents"));
  row.appendChild(icon);
  row.appendChild(meta);
  row.appendChild(el('span', 'file-open', 'View'));
  if (isImg) {
    const thumb = el('img', 'file-thumb');
    thumb.alt = name;
    card.appendChild(thumb);
    window.rook.fileDataUrl(path).then((r) => {
      if (r && r.ok && r.dataUrl) thumb.src = r.dataUrl;
      else thumb.remove();
    }).catch(() => thumb.remove());
  }
  card.appendChild(row);
  card.onclick = async () => { await openFileViewer(path); };
  $('messages').appendChild(card);
  scrollToBottom();
}

function markLastAgentRetry() {
  const rows = $('messages').querySelectorAll('.bubble-row.agent .bubble-actions');
  rows.forEach((r) => { const b = r.querySelector('.mini-btn:last-child'); if (b && b.textContent === 'Retry') b.remove(); });
  if (!rows.length) return;
  const last = rows[rows.length - 1];
  const text = last.parentElement.querySelector('.bubble-text').textContent;
  const retry = el('button', 'mini-btn', 'Retry');
  retry.onclick = () => retryLast(text);
  last.appendChild(retry);
}

function handoffLineText(h) {
  const target = (h && h.targetName) || 'bot';
  const task = String((h && h.task) || '').replace(/\s+/g, ' ').trim();
  const short = task.length > 70 ? task.slice(0, 69).trimEnd() + '…' : task;
  const status = String((h && h.status) || 'running');
  const suffix = status === 'running' ? '' : status === 'done' ? ' · done' : status === 'timeout' ? ' · timed out' : status === 'cancelled' ? ' · stopped' : ' · failed';
  return `→ ${target} took: ${short}${suffix}`;
}

function addHandoffLine(h) {
  if (mode === 'ABLITERATED' || !h) return;
  const key = String(h.pieceId || h.recordId || '');
  const existing = key ? handoffNodes.get(key) : null;
  const text = handoffLineText(h);
  if (existing) {
    existing.textContent = text;
    existing.dataset.status = h.status || 'running';
    return;
  }
  const line = el('button', 'handoff-line', text);
  line.type = 'button';
  line.dataset.status = h.status || 'running';
  line.dataset.pieceId = key;
  line.title = 'Open ' + ((h.targetName) || 'bot') + "'s chat";
  line.onclick = () => openBotChat(h.targetBotId);
  $('messages').appendChild(line);
  if (key) handoffNodes.set(key, line);
  scrollToBottom();
}

function renderBotChat(r) {
  const head = $('botChatHead');
  head.innerHTML = '';
  const top = el('div', 'botchat-top');
  const back = el('button', 'mini-btn botchat-back', '← Back to Rook');
  back.onclick = () => showView('chat');
  top.appendChild(back);
  top.appendChild(el('h2', 'botchat-title', (r.bot.name || 'Bot') + ' — own chat'));
  head.appendChild(top);
  if (r.bot.job && r.bot.job.trim()) head.appendChild(el('div', 'muted', r.bot.job));
  head.appendChild(el('div', 'page-lead', 'This bot has its own memory and chat. Only the handed-out task, the text and the result cross between bots, never the whole chat.'));
  const box = $('botChatMessages');
  box.innerHTML = '';
  if (!r.messages || r.messages.length === 0) {
    box.appendChild(el('div', 'empty', 'No messages in this bot\'s chat yet.'));
  } else {
    for (const m of r.messages) {
      const row = el('div', 'bubble-row ' + (m.role === 'user' ? 'user' : 'agent'));
      const b = el('div', 'bubble ' + (m.role === 'user' ? 'user-bubble' : 'agent-bubble'));
      b.appendChild(el('p', 'bubble-text', m.content));
      row.appendChild(b);
      box.appendChild(row);
    }
  }
  for (const h of (r.handoffs || [])) {
    if (Number(h.callerBotId) === Number(r.bot.id)) {
      const line = el('button', 'handoff-line', handoffLineText(h));
      line.type = 'button';
      line.onclick = () => openBotChat(h.targetBotId);
      box.appendChild(line);
    }
  }
}

async function openBotChat(botId) {
  if (mode === 'ABLITERATED') return;
  if (busy) {
    pendingBotChat = botId;
    toast('Wait for the current task to finish first.');
    return;
  }
  const r = await window.rook.botChat(botId);
  if (!r.ok) { toast(r.error || 'Could not open that bot chat.'); return; }
  botChat = r;
  currentView = 'botChat';
  for (const v of ['chat', 'memory', 'settings', 'botChat', 'timers', 'workshop']) {
    $(v + 'View').classList.toggle('hidden', v !== 'botChat');
  }
  document.querySelectorAll('.tab-btn').forEach((b) => b.classList.remove('active'));
  $('memoryBtn').classList.remove('active');
  $('settingsBtn').classList.remove('active');
  renderBotChat(r);
  const sc = $('botChatView').querySelector('.chat-scroll');
  if (sc) sc.scrollTop = sc.scrollHeight;
}

function renderChat(items) {
  $('messages').innerHTML = '';
  live = null;
  handoffNodes = new Map();
  if (!items || items.length === 0) {
    renderWelcome();
  } else {
    items.forEach((m, i) => {
      if (m.role === 'user') addUserBubble(m.content, null);
      else {
        let job = '';
        for (let j = i - 1; j >= 0; j--) {
          if (items[j].role === 'user') { job = items[j].content || ''; break; }
          if (items[j].role === 'assistant') break;
        }
        const built = addAgentBubble(m.content, false, i === items.length - 1, { job, steps: [] });
        built.info.finished = true;
      }
    });
  }
  if (mode === 'NORMAL') {
    for (const h of currentHandoffs) {
      if (Number(h.callerBotId) === 1) addHandoffLine(h);
    }
  }
  scrollToBottom();
}

function setBusy(v) {
  busy = v;
  $('sendBtn').disabled = v;
  $('input').disabled = false;
}

function autoGrow() {
  const t = $('input');
  t.style.height = 'auto';
  t.style.height = Math.min(150, Math.max(22, t.scrollHeight)) + 'px';
}

async function send(text, attachments, retry) {
  if (busy) { toast('Wait for the current task to finish first.'); return; }
  const t = String(text || '').trim();
  const atts = attachments || [];
  if (!t && atts.length === 0) return;
  setBusy(true);
  live = null;
  const r = await window.rook.send(t, atts, !!retry);
  if (!r.ok) { setBusy(false); toast(r.error || 'Could not send.'); }
}

async function retryLast(agentText) {
  if (busy) { toast('Wait for the current task to finish first.'); return; }
  const rows = [...$('messages').querySelectorAll('.bubble-row.agent')];
  // Find the last user bubble text before this agent answer.
  const userRows = [...$('messages').querySelectorAll('.bubble-row.user .bubble-text')];
  const lastUser = userRows.length ? userRows[userRows.length - 1].textContent : '';
  if (!lastUser) { toast('Nothing to retry.'); return; }
  if (rows.length) rows[rows.length - 1].remove();
  // Remove trailing step/file cards that belonged to the removed answer.
  const kids = [...$('messages').children];
  for (let i = kids.length - 1; i >= 0; i--) {
    const k = kids[i];
    if (k.classList.contains('step-row') || k.classList.contains('file-card') || k.classList.contains('skill-offer')) k.remove();
    else break;
  }
  markLastAgentRetry();
  await send(lastUser, [], true);
}

function handleEvent(ev) {
  if (ev.type === 'user') {
    hideBubbleMenu(); hideSkillSheet();
    addUserBubble(ev.text, ev.attachments);
  } else if (ev.type === 'delta') {
    if (!live) {
      live = addAgentBubble('', false, false);
    }
    live.t.textContent += ev.text;
    scrollToBottom();
  } else if (ev.type === 'step') {
    if (ev.state === 'running') {
      if (live && !live.t.textContent.trim()) { live.row.remove(); live = null; }
      live = null;
      const s = addStep(ev.label, 'running', { thinking: ev.thinking || '', raw: ev.raw || '' });
      live = { row: s.row, t: { textContent: '' }, step: s };
    } else if (ev.state === 'done' || ev.state === 'failed') {
      // Update the first matching running step row.
      const all = [...$('messages').querySelectorAll('.step-row.running')];
      for (const r of all) {
        const labelEl = r.querySelector('.step-label');
        const plainLabel = labelEl ? labelEl.textContent.replace(/ \(failed\)$/, '') : '';
        if (labelEl && plainLabel === ev.label) {
          r.classList.remove('running');
          r.classList.add(ev.state);
          r.querySelector('.step-icon').innerHTML = ev.state === 'done' ? ICONS.check : ICONS.close;
          if (ev.state === 'failed') labelEl.textContent = ev.label + ' (failed)';
          const body = r.querySelector('.step-body');
          if (body) {
            if (ev.thinking && !body.querySelector('.step-thinking')) {
              body.insertBefore(el('div', 'step-thinking', ev.thinking), body.firstChild);
            }
            let resultEl = body.querySelector('.step-result');
            if (ev.text) {
              if (!resultEl) {
                resultEl = el('div', 'step-result', ev.text);
                const mainEl = body.querySelector('.step-main');
                if (mainEl && mainEl.nextSibling) body.insertBefore(resultEl, mainEl.nextSibling);
                else body.appendChild(resultEl);
              } else {
                resultEl.textContent = ev.text;
              }
            }
            const rawText = [ev.raw, ev.rawResult].filter(Boolean).join('\n');
            if (rawText && !body.querySelector('.step-raw')) {
              const mainEl = body.querySelector('.step-main');
              if (mainEl && !mainEl.querySelector('.step-toggle')) {
                const toggle = el('button', 'step-toggle', 'Details');
                toggle.type = 'button';
                const rawEl = el('pre', 'step-raw hidden', rawText);
                toggle.onclick = () => rawEl.classList.toggle('hidden');
                mainEl.appendChild(toggle);
                body.appendChild(rawEl);
              }
            }
          }
          break;
        }
      }
      if (live && live.step) live = null;
    }
  } else if (ev.type === 'file') {
    if (live && !live.t.textContent.trim() && !live.step) { live.row.remove(); live = null; }
    addFileCard(ev.name, ev.path);
  } else if (ev.type === 'final') {
    if (live && live.step) live = null;
    if (!live) live = addAgentBubble('', false, false);
    live.t.textContent = ev.text;
    live.row.querySelector('.bubble').classList.remove('error');
    if (live.info) {
      live.info.reply = ev.text;
      live.info.job = (ev.meta && ev.meta.job) || live.info.job || '';
      live.info.steps = (ev.meta && ev.meta.steps) || live.info.steps || [];
      live.info.finished = true;
      if (ev.offer === true && mode === 'NORMAL') addSkillOffer(live.info);
    }
    addActions(live.row.querySelector('.bubble'), ev.text, true);
    markLastAgentRetry();
    live = null;
    scrollToBottom();
  } else if (ev.type === 'error') {
    if (live && !live.step) { live.row.remove(); live = null; }
    live = null;
    addAgentBubble(ev.text, true, false);
  } else if (ev.type === 'handoff') {
    if (mode === 'NORMAL' && ev.handoff) {
      const h = ev.handoff;
      const idx = currentHandoffs.findIndex((x) => String(x.pieceId) === String(h.pieceId));
      if (idx >= 0) currentHandoffs[idx] = h; else currentHandoffs.push(h);
      if (Number(h.callerBotId) === 1 && (currentView === 'chat' || handoffNodes.has(String(h.pieceId)))) addHandoffLine(h);
      if (currentView === 'memory') renderMemory();
      if (currentView === 'botChat' && botChat && (Number(botChat.bot.id) === Number(h.targetBotId) || Number(botChat.bot.id) === Number(h.callerBotId))) {
        window.rook.botChat(botChat.bot.id).then((r) => { if (r.ok && currentView === 'botChat') { botChat = r; renderBotChat(r); } });
      }
    }
  } else if (ev.type === 'lrwNotice') {
    const line = el('div', 'lrw-notice', ev.text || 'Local Reach Workshop run started.');
    $('messages').appendChild(line);
    scrollToBottom();
  } else if (ev.type === 'lrwUpdated') {
    if (currentView === 'workshop') renderWorkshop();
  } else if (ev.type === 'done') {
    if (live && live.step) live = null;
    if (live && !live.t.textContent.trim()) { live.row.remove(); live = null; }
    setBusy(false);
    autoGrow();
    markLastAgentRetry();
    if (pendingBotChat != null) { const id = pendingBotChat; pendingBotChat = null; openBotChat(id); }
  } else if (ev.type === 'githubCode') {
    lastGithubCode = ev;
    const hint = $('syncAuthHint');
    if (hint) hint.textContent = `Enter code ${ev.userCode} at github.com/login/device (browser opened). Waiting for approval...`;
  } else if (ev.type === 'sync') {
    syncState = ev.sync || syncState;
    if (ev.handoffs) currentHandoffs = ev.handoffs;
    if (ev.chat && !busy && currentView === 'chat' && mode === 'NORMAL') renderChat(ev.chat);
    if (currentView === 'settings') renderSettings();
    else if (currentView === 'memory') renderMemory();
    else if (currentView === 'botChat' && botChat) {
      window.rook.botChat(botChat.bot.id).then((r) => { if (r.ok && currentView === 'botChat') { botChat = r; renderBotChat(r); } });
    }
  } else if (ev.type === 'syncStatus') {
    syncState = ev.sync || syncState;
    if (currentView === 'settings') renderSettings();
  } else if (ev.type === 'control') {
    if (currentView === 'settings') renderSettings();
  } else if (ev.type === 'update') {
    updateState = ev.update || updateState;
    if (updateState && updateState.version && updateState.version !== updateDismissedVersion) {
      updateDismissedVersion = updateState.version;
      updateDismissed = false;
    }
    renderUpdate();
  }
}

async function switchMode(target) {
  if (busy) { toast('Wait for the current task to finish first.'); return; }
  hideBubbleMenu(); hideSkillSheet();
  const r = await window.rook.setMode(target);
  if (!r.ok) { toast(r.error || 'Could not switch mode.'); return; }
  if (r.update) updateState = r.update;
  if (r.whatsNew) whatsNewState = r.whatsNew;
  applyMode(r.mode);
  renderUpdate();
  renderWhatsNew();
  currentHandoffs = r.handoffs || [];
  pendingBotChat = null;
  botChat = null;
  if (r.mode === 'ABLITERATED') currentHandoffs = [];
  showView('chat');
  renderChat(r.chat);
  pendingAttachments = [];
  renderAttachStatus();
  if (r.mode === 'NORMAL') {
    const sr = await window.rook.syncNow();
    if (sr && sr.sync) syncState = sr.sync;
    if (currentView === 'settings') renderSettings();
    else if (currentView === 'memory') renderMemory();
    else if (currentView === 'timers') renderTimers();
  }
  if (r.mode === 'NORMAL' && r.wipedTemp) toast('Left Abliterated mode. Temporary files made there were deleted.');
}

function showView(view) {
  currentView = view;
  for (const v of ['chat', 'memory', 'settings', 'botChat', 'timers', 'workshop']) {
    $(v + 'View').classList.toggle('hidden', v !== view);
  }
  if (view !== 'botChat') { botChat = null; }
  document.querySelectorAll('.tab-btn').forEach((b) => b.classList.toggle('active', b.dataset.view === view));
  $('memoryBtn').classList.toggle('active', view === 'memory');
  $('settingsBtn').classList.toggle('active', view === 'settings');
  if (view === 'memory') renderMemory();
  if (view === 'settings') renderSettings();
  if (view === 'timers') renderTimers();
  if (view === 'workshop') renderWorkshop();
}

async function renderWorkshop() {
  const body = $('workshopBody');
  if (!body) return;
  body.innerHTML = '';
  body.appendChild(el('div', 'page-lead', 'Local Reach Workshop: Rook\'s Cleveland web and marketing shop. Its memory is separate from chat memory and syncs between the phone and this laptop.'));
  const r = await window.rook.lrwGet();
  if (!r || r.off) {
    body.appendChild(el('div', 'card', (r && r.line) || 'Abliterated mode: Local Reach Workshop is off. Nothing is read or written.'));
    return;
  }
  const ws = r.workspace;
  const mv = r.money || {};
  // Brief
  const brief = el('div', 'card');
  brief.appendChild(el('h3', null, 'What Local Reach Workshop sells'));
  brief.appendChild(el('p', null, ws.brief.sells));
  const priceList = el('div', 'muted');
  priceList.textContent = ws.brief.prices.map((p) => `${p.service}: ${p.price}`).join(' · ');
  brief.appendChild(priceList);
  brief.appendChild(el('div', 'muted', `Target area: ${ws.brief.area}`));
  body.appendChild(brief);
  // Money view
  const money = el('div', 'card');
  money.appendChild(el('h3', null, 'Plain money view'));
  for (const [label, val] of [['Total earned', mv.earned], ['Pending', mv.pending], ['Leads', String((ws.leads || []).length)], ['Demos', String((ws.demos || []).length)], ['Drafts', String((ws.drafts || []).length)]]) {
    const row = el('div', 'lrw-money-row');
    row.appendChild(el('span', null, label));
    row.appendChild(el('b', null, val));
    money.appendChild(row);
  }
  money.appendChild(el('div', 'muted', 'Real numbers only. Zeros when nothing has happened.'));
  body.appendChild(money);
  // Schedule
  const sched = el('div', 'card');
  sched.appendChild(el('h3', null, 'Auto-start schedule'));
  const srow = el('div', 'card-actions');
  const timeInput = document.createElement('input');
  timeInput.type = 'time';
  timeInput.value = (ws.schedule && ws.schedule.time) || '09:00';
  timeInput.id = 'lrwTime';
  timeInput.style.background = '#050A12';
  timeInput.style.color = '#E8EEF9';
  timeInput.style.border = '1px solid #1B2A44';
  timeInput.style.borderRadius = '10px';
  timeInput.style.padding = '8px 10px';
  srow.appendChild(timeInput);
  const saveBtn = el('button', 'mini-btn', 'Save time');
  saveBtn.type = 'button';
  saveBtn.onclick = async () => {
    const res = await window.rook.lrwSetSchedule(timeInput.value);
    if (!res.ok) { toast(res.error || 'Could not save the time.'); return; }
    toast('Saved. Daily run at ' + timeInput.value + '.');
    renderWorkshop();
  };
  srow.appendChild(saveBtn);
  const runBtn = el('button', 'primary-btn', 'Run now');
  runBtn.type = 'button';
  runBtn.onclick = () => {
    showView('chat');
    window.rook.lrwRunNow().then((res) => {
      if (res && !res.ok) toast(res.error || 'Could not start the run.');
    }).catch(() => {});
  };
  srow.appendChild(runBtn);
  sched.appendChild(srow);
  const lastDay = ws.schedule && ws.schedule.lastRunDay ? `Last run day: ${ws.schedule.lastRunDay}.` : 'No run has finished yet.';
  sched.appendChild(el('div', 'muted', `Starts by itself once a day at the chosen time when Rook is open, idle and online. Never while another turn runs, never on a cold start without network, never in Abliterated mode. ${lastDay}`));
  body.appendChild(sched);
  // Leads
  body.appendChild(el('div', 'page-section-title', `Leads found (${(ws.leads || []).length})`));
  if (!(ws.leads || []).length) body.appendChild(el('div', 'empty', 'No leads yet.'));
  for (const l of (ws.leads || [])) {
    const c = el('div', 'card');
    c.appendChild(el('h3', null, l.name));
    if (l.address) c.appendChild(el('div', 'muted', l.address));
    if (l.phone) c.appendChild(el('div', 'muted', 'Phone: ' + l.phone));
    if (l.gap) c.appendChild(el('div', null, 'Gap: ' + l.gap));
    if (l.url) {
      const u = el('button', 'lrw-link-btn', l.url);
      u.type = 'button';
      u.onclick = () => window.rook.openUrl(l.url);
      c.appendChild(u);
    }
    body.appendChild(c);
  }
  // Workflow nodes + links
  body.appendChild(el('div', 'page-section-title', 'Workflow mesh (nodes and links)'));
  const wcard = el('div', 'card');
  wcard.appendChild(el('div', 'muted', `${ws.workflow.name} · ${ws.workflow.nodes.length} nodes · ${ws.workflow.links.length} links · canvas drawing comes in piece 28`));
  for (const n of ws.workflow.nodes) {
    const row = el('div', 'lrw-node ' + n.status);
    row.appendChild(el('span', 'dot', n.status === 'done' ? '●' : n.status === 'blocked' ? '◐' : '○'));
    row.appendChild(el('span', null, `${n.label}${n.detail ? ' — ' + n.detail : ''}`));
    wcard.appendChild(row);
  }
  for (const l of ws.workflow.links) {
    wcard.appendChild(el('div', 'lrw-link', `${l.from} → ${l.to}`));
  }
  body.appendChild(wcard);
  // Demos
  body.appendChild(el('div', 'page-section-title', `Demos built (${(ws.demos || []).length})`));
  if (!(ws.demos || []).length) body.appendChild(el('div', 'empty', 'No demo pages yet.'));
  for (const d of (ws.demos || [])) {
    const c = el('div', 'card');
    c.appendChild(el('h3', null, d.title || d.lead));
    c.appendChild(el('div', 'muted', `Lead: ${d.lead} · File: ${d.file}`));
    const open = el('button', 'mini-btn', 'Open demo page');
    open.type = 'button';
    open.onclick = async () => {
      const res = await window.rook.lrwOpenDemo(d.file);
      if (!res.ok) toast(res.error || 'Could not open the demo page.');
    };
    c.appendChild(open);
    body.appendChild(c);
  }
  // Drafts
  body.appendChild(el('div', 'page-section-title', `Outreach drafts (${(ws.drafts || []).length})`));
  if (!(ws.drafts || []).length) body.appendChild(el('div', 'empty', 'No drafts yet.'));
  for (const d of (ws.drafts || [])) {
    const c = el('div', 'card');
    c.appendChild(el('h3', null, d.subject || '(no subject)'));
    c.appendChild(el('div', 'muted', `To: ${d.to || '(no public email found — call instead)'} · ${d.lead || ''} · Status: ${d.status || 'pending'}`));
    c.appendChild(el('pre', 'lrw-draft-text', d.text || ''));
    if ((d.status || 'pending') !== 'sent') {
      const send = el('button', 'mini-btn', 'Approve & send');
      send.type = 'button';
      send.onclick = async () => {
        send.disabled = true;
        const res = await window.rook.lrwApproveSend(d.id);
        toast(res.ok ? 'Email sent after approval.' : (res.error || res.message || 'Nothing was sent.'));
        renderWorkshop();
      };
      c.appendChild(send);
      c.appendChild(el('span', 'muted', '  Shows the approval card first. Nothing is sent without your yes.'));
    } else {
      c.appendChild(el('div', 'muted', 'Sent after approval.'));
    }
    body.appendChild(c);
  }
  // Memory
  body.appendChild(el('div', 'page-section-title', 'What worked and what failed'));
  const mem = el('div', 'card');
  mem.appendChild(el('div', 'muted', 'Worked: ' + ((ws.memory.worked || []).length ? ws.memory.worked.join(' | ') : '(nothing yet)')));
  mem.appendChild(el('div', 'muted', 'Failed: ' + ((ws.memory.failed || []).length ? ws.memory.failed.join(' | ') : '(nothing yet)')));
  if ((ws.memory.notes || []).length) mem.appendChild(el('div', 'muted', 'Notes: ' + ws.memory.notes.join(' | ')));
  body.appendChild(mem);
  // Runs
  body.appendChild(el('div', 'page-section-title', `Runs (${(ws.runs || []).length})`));
  if (!(ws.runs || []).length) body.appendChild(el('div', 'empty', 'No runs recorded yet.'));
  for (const run of (ws.runs || []).slice(-3).reverse()) {
    const c = el('div', 'card');
    c.appendChild(el('div', 'muted', `${fmtDate(run.at)} · ${run.trigger} · leads ${run.leads}, demos ${run.demos}, drafts ${run.drafts}`));
    c.appendChild(el('pre', 'lrw-draft-text', String(run.summary || '').slice(0, 1800)));
    body.appendChild(c);
  }
  const fileLine = el('div', 'muted', `Workspace file: ${r.file || ''}`);
  body.appendChild(fileLine);
}

async function renderTimers() {
  const body = $('timersBody');
  body.innerHTML = '';
  body.appendChild(el('div', 'page-lead', 'Timers and reminders set by Rook in chat. They show a Windows notification when they fire.'));
  const r = await window.rook.timers();
  if (r.incognito) {
    body.appendChild(el('div', 'card', 'Abliterated mode is on. Timers are off: nothing is read or written. Switch to Normal to see saved timers.'));
    return;
  }
  const list = r.timers || [];
  if (list.length === 0) {
    body.appendChild(el('div', 'empty', 'No timers yet. Ask Rook in chat: "remind me at 3pm to call the lawyer".'));
    return;
  }
  for (const t of list) {
    const c = el('div', 'card');
    c.appendChild(el('h3', null, `#${t.id} ${t.text}`));
    c.appendChild(el('div', 'muted', t.enabled ? `Next: ${t.nextText} · ${t.whenText}` : `Paused · ${t.whenText}`));
    const row = el('div', 'card-actions');
    const toggle = el('button', 'mini-btn', t.enabled ? 'Pause' : 'Resume');
    toggle.onclick = async () => {
      const res = await window.rook.timerToggle(t.id);
      if (!res.ok) { toast(res.error || 'Could not change the timer.'); return; }
      await renderTimers();
    };
    const test = el('button', 'mini-btn', 'Test now');
    test.onclick = async () => {
      const res = await window.rook.timerTest(t.id);
      if (!res.ok) { toast(res.error || 'Could not show the test notification.'); return; }
      toast(res.message || 'Test notification sent.');
    };
    const del = el('button', 'mini-btn', 'Delete');
    del.onclick = async () => {
      const res = await window.rook.timerDelete(t.id);
      if (!res.ok) { toast(res.error || 'Could not delete the timer.'); return; }
      await renderTimers();
    };
    row.appendChild(toggle);
    row.appendChild(test);
    row.appendChild(del);
    c.appendChild(row);
    body.appendChild(c);
  }
}

function fmtDate(at) {
  try {
    const d = new Date(at);
    const p = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  } catch (e) { return ''; }
}

async function renderMemory() {
  const body = $('memoryBody');
  body.innerHTML = '';
  body.appendChild(el('div', 'page-lead', 'Rook keeps the same memory as the phone: chats, facts, bots and skills. Local copy in %APPDATA%\\Rook\\memory.json; shared copy in the encrypted pocket-agent-sync repo.'));
  const m = await window.rook.memory();
  if (m.incognito) {
    body.appendChild(el('div', 'card', 'Abliterated mode is on. Memory is off: nothing is read or written. Switch to Normal to see stored memory.'));
    return;
  }
  body.appendChild(el('div', 'page-section-title', `Facts (${m.facts.length})`));
  if (m.facts.length === 0) body.appendChild(el('div', 'empty', 'No facts yet. Ask Rook to remember something in Normal mode.'));
  for (const f of m.facts) {
    const c = el('div', 'card');
    c.appendChild(el('p', null, f.text));
    c.appendChild(el('div', 'muted', `Learned ${fmtDate(f.learnedAt)} · from ${f.source}`));
    const row = el('div', 'card-actions');
    const del = el('button', 'mini-btn', 'Delete');
    del.onclick = async () => {
      if (busy) { toast('Wait for the current task to finish first.'); return; }
      const r = await window.rook.deleteFact(f.id);
      if (!r.ok) { toast(r.error || 'Could not delete the fact.'); return; }
      await renderMemory();
    };
    row.appendChild(del);
    c.appendChild(row);
    body.appendChild(c);
  }
  body.appendChild(el('div', 'page-section-title', `Open tasks (${m.tasks.length})`));
  if (m.tasks.length === 0) body.appendChild(el('div', 'empty', 'No open tasks.'));
  for (const t of m.tasks) {
    const c = el('div', 'card');
    c.appendChild(el('h3', null, `[${t.status}] ${t.text}`));
    if (t.done && t.done.trim()) c.appendChild(el('div', 'muted', 'Last step: ' + t.done));
    c.appendChild(el('div', 'muted', `Updated ${fmtDate(t.updatedAt)}`));
    body.appendChild(c);
  }
  body.appendChild(el('div', 'page-section-title', `Chats (${(m.chats || []).length})`));
  if (!m.chats || m.chats.length === 0) body.appendChild(el('div', 'empty', 'No shared chats yet. Send a Normal message on the phone or this laptop.'));
  for (const ch of (m.chats || [])) {
    const c = el('div', 'card');
    c.appendChild(el('h3', null, ch.title));
    c.appendChild(el('div', 'muted', `${ch.messageCount} message${ch.messageCount === 1 ? '' : 's'} · updated ${fmtDate(ch.updatedAt)}`));
    body.appendChild(c);
  }
  body.appendChild(el('div', 'page-section-title', `Bots (${(m.bots || []).length})`));
  if (!m.bots || m.bots.length === 0) body.appendChild(el('div', 'empty', 'No bots.'));
  for (const b of (m.bots || [])) {
    const c = el('div', 'card');
    c.appendChild(el('h3', null, b.name + (b.archived ? ' (archived)' : '')));
    if (b.job && b.job.trim()) c.appendChild(el('div', 'muted', b.job));
    body.appendChild(c);
  }
  body.appendChild(el('div', 'page-section-title', `Skills (${(m.skills || []).length})`));
  if (!m.skills || m.skills.length === 0) body.appendChild(el('div', 'empty', 'No saved skills yet.'));
  for (const sk of (m.skills || [])) {
    const c = el('div', 'card');
    c.appendChild(el('h3', null, sk.name));
    if (sk.whenToUse && sk.whenToUse.trim()) c.appendChild(el('div', 'muted', 'When: ' + sk.whenToUse));
    if (sk.steps && sk.steps.trim()) c.appendChild(el('p', null, sk.steps));
    body.appendChild(c);
  }
  body.appendChild(el('div', 'page-section-title', `Files (${(m.files || []).length})`));
  if (!m.files || m.files.length === 0) body.appendChild(el('div', 'empty', 'No files in Rook\'s folder yet. Ask Rook to make a picture or file.'));
  for (const f of (m.files || [])) {
    const c = el('div', 'card file-list-card');
    c.appendChild(el('h3', null, f.name));
    c.appendChild(el('div', 'muted', `${f.bytes} bytes · ${fmtDate(f.createdAt)}`));
    const row = el('div', 'card-actions');
    const open = el('button', 'mini-btn', 'View');
    open.onclick = async () => { await openFileViewer(f.path); };
    row.appendChild(open);
    c.appendChild(row);
    body.appendChild(c);
  }
  const recs = m.fileRecords || [];
  if (recs.length) {
    body.appendChild(el('div', 'page-section-title', `Shared file records (${recs.length})`));
    for (const r of recs) {
      const c = el('div', 'card');
      c.appendChild(el('h3', null, r.name));
      const local = (m.files || []).find((f) => f.name === r.name);
      c.appendChild(el('div', 'muted', local ? `Synced file record · ${fmtDate(r.createdAt)}` : `Synced file record · ${fmtDate(r.createdAt)} · file bytes are not on this laptop yet`));
      if (local) {
        const row = el('div', 'card-actions');
        const open = el('button', 'mini-btn', 'View');
        open.onclick = async () => { await openFileViewer(local.path); };
        row.appendChild(open);
        c.appendChild(row);
      }
      body.appendChild(c);
    }
  }
  body.appendChild(el('div', 'page-section-title', `Hand-offs (${(m.handoffs || []).length})`));
  if (!m.handoffs || m.handoffs.length === 0) body.appendChild(el('div', 'empty', 'No handed-out pieces yet. In Normal mode a bot can hand a piece to another bot with delegate_to_bot.'));
  for (const h of (m.handoffs || [])) {
    const c = el('div', 'card handoff-card');
    c.appendChild(el('h3', null, `→ ${h.targetName || 'bot'} took: ${(h.task || '').slice(0, 90)}`));
    c.appendChild(el('div', 'muted', `From ${h.callerName || 'bot'} · ${h.status} · piece ${h.pieceId}`));
    if (h.result && h.result.trim()) c.appendChild(el('p', null, h.result.trim().slice(0, 500)));
    const row = el('div', 'card-actions');
    const open = el('button', 'mini-btn', `Open ${h.targetName || 'bot'} chat`);
    open.onclick = () => openBotChat(h.targetBotId);
    row.appendChild(open);
    c.appendChild(row);
    body.appendChild(c);
  }
  body.appendChild(el('div', 'page-section-title', 'Store files'));
  body.appendChild(el('div', 'muted', 'Local memory:'));
  body.appendChild(el('pre', 'path', m.path));
  body.appendChild(el('div', 'muted', 'Shared sync files (plain JSON on this laptop, encrypted before upload):'));
  body.appendChild(el('pre', 'path', m.syncFolder || ''));
}

async function renderSettings() {
  const body = $('settingsBody');
  body.innerHTML = '';
  body.appendChild(el('div', 'page-lead', 'No setup fields. The free model keys and the shared memory key are baked into this build from the repo secrets. They are never shown, never logged and never written to the repo.'));
  const s = await window.rook.settings();
  if (s.sync) syncState = s.sync;
  const sync = s.sync || syncState || { line: 'Not signed in to GitHub. Chats stay on this laptop.', signedIn: false, login: '', abliterated: false, canSync: false };
  const sc = el('div', 'card sync-card');
  sc.appendChild(el('h3', null, 'Sync'));
  const status = el('p', 'sync-status', sync.line);
  status.id = 'syncStatusLine';
  sc.appendChild(status);
  sc.appendChild(el('div', 'muted', 'One private GitHub repo pocket-agent-sync holds the encrypted shared store for the phone and this laptop.'));
  const hint = el('p', 'muted');
  hint.id = 'syncAuthHint';
  if (lastGithubCode) hint.textContent = `Enter code ${lastGithubCode.userCode} at github.com/login/device (browser opened). Waiting for approval...`;
  const actions = el('div', 'sync-actions');
  const nowBtn = el('button', 'primary-btn', 'Sync now');
  nowBtn.disabled = !sync.canSync;
  nowBtn.onclick = async () => {
    nowBtn.disabled = true;
    status.textContent = 'Syncing...';
    const r = await window.rook.syncNow();
    syncState = r.sync || syncState;
    status.textContent = syncState ? syncState.line : sync.line;
    nowBtn.disabled = !(syncState && syncState.canSync);
    if (currentView === 'memory') renderMemory();
  };
  actions.appendChild(nowBtn);
  if (!sync.signedIn && !sync.abliterated) {
    const signBtn = el('button', 'mini-btn', 'Sign in to GitHub');
    signBtn.id = 'githubSignInBtn';
    signBtn.onclick = async () => {
      signBtn.disabled = true;
      hint.textContent = 'Opening github.com/login/device...';
      const r = await window.rook.githubSignIn();
      if (r.ok) {
        lastGithubCode = null;
        if (r.sync) syncState = r.sync;
        await renderSettings();
      } else {
        hint.textContent = r.error || 'GitHub sign-in failed.';
        status.textContent = syncState ? syncState.line : sync.line;
        signBtn.disabled = false;
      }
    };
    actions.appendChild(signBtn);
  }
  sc.appendChild(actions);
  sc.appendChild(hint);
  body.appendChild(sc);

  // Laptop control (v0.3.0). OFF by default; Abliterated blocks every step.
  const ctl = s.control || { abliterated: mode === 'ABLITERATED', enabled: false, stopped: false, laptopName: '', entries: [], line: 'Control is OFF.' };
  const ctrlCard = el('div', 'card control-card');
  ctrlCard.appendChild(el('h3', null, 'Laptop control'));
  ctrlCard.appendChild(el('p', 'sync-status', mode === 'ABLITERATED' || ctl.abliterated
    ? 'Laptop control is off in Abliterated mode. Nothing is sent, read or logged.'
    : (ctl.line || (ctl.enabled ? 'Control is ON.' : 'Control is OFF.'))));
  if (mode !== 'ABLITERATED' && !ctl.abliterated) {
    const switchRow = el('label', 'switch-row');
    switchRow.htmlFor = 'controlSwitch';
    const cb = document.createElement('input');
    cb.type = 'checkbox';
    cb.id = 'controlSwitch';
    cb.checked = !!ctl.enabled;
    cb.onchange = async () => {
      cb.disabled = true;
      const r = await window.rook.controlSet(cb.checked);
      if (!r.ok) toast(r.error || 'Could not change the control switch.');
      await renderSettings();
    };
    switchRow.appendChild(cb);
    switchRow.appendChild(el('span', null, 'Let Rook control this laptop'));
    ctrlCard.appendChild(switchRow);
    const stopBtn = el('button', 'stop-btn control-stop-btn', 'STOP');
    stopBtn.id = 'controlStopBtn';
    stopBtn.title = 'Stop the running command and refuse new orders until the switch is turned off and on again.';
    stopBtn.onclick = async () => {
      stopBtn.disabled = true;
      const r = await window.rook.controlStop();
      if (!r.ok) toast(r.error || 'Could not stop control.');
      await renderSettings();
    };
    ctrlCard.appendChild(stopBtn);
    ctrlCard.appendChild(el('p', 'muted', ctl.stopped
      ? 'Stop is latched. New orders are refused. Turn the switch off and on again to allow orders.'
      : (ctl.enabled
        ? 'Every order from the phone waits for an approval card on this laptop. Only list folder, read file, write file, run command, open app and open URL are allowed.'
        : 'Control is OFF. Phone orders do nothing. Turn the switch on only when you want the phone to send orders.')));
    const entries = Array.isArray(ctl.entries) ? ctl.entries : [];
    ctrlCard.appendChild(el('div', 'page-section-title control-log-title', `Activity log (last ${entries.length} of 200)`));
    if (entries.length === 0) {
      ctrlCard.appendChild(el('div', 'empty', 'No control activity yet.'));
    } else {
      const list = el('div', 'control-log-list');
      for (const entry of [...entries].reverse()) {
        const row = el('div', 'control-log-entry');
        row.appendChild(el('div', 'control-log-time', fmtDate(entry.at)));
        row.appendChild(el('div', 'control-log-line', 'Asked: ' + (entry.asked || '')));
        row.appendChild(el('div', 'control-log-line', 'Ran: ' + (entry.ran || '')));
        row.appendChild(el('div', 'control-log-line', 'Result: ' + (entry.result || '')));
        row.appendChild(el('div', 'control-log-who', (entry.approvedBy || 'Not approved')));
        list.appendChild(row);
      }
      ctrlCard.appendChild(list);
    }
    if (ctl.logFile) {
      ctrlCard.appendChild(el('div', 'muted', 'Saved to:'));
      ctrlCard.appendChild(el('pre', 'path', ctl.logFile));
    }
  }
  body.appendChild(ctrlCard);

  if (mode === 'ABLITERATED') {
    const lm = s.localModel || { baseUrl: 'http://127.0.0.1:11434/v1', model: '', active: false, line: 'Local model is off. Abliterated stays on Kitani.', lastTest: null };
    const lc = el('div', 'card local-model');
    lc.appendChild(el('h3', null, 'Local model'));
    lc.appendChild(el('p', 'muted', 'Optional. Run ollama or another OpenAI-compatible server on this laptop. When Test passes, Abliterated uses the local model instead of Kitani. Nothing from the chat is saved by this box.'));
    const urlLabel = el('label', null, 'Base URL');
    urlLabel.htmlFor = 'localBaseUrl';
    lc.appendChild(urlLabel);
    const urlInput = document.createElement('input');
    urlInput.type = 'text';
    urlInput.id = 'localBaseUrl';
    urlInput.autocomplete = 'off';
    urlInput.spellcheck = false;
    urlInput.placeholder = 'http://127.0.0.1:11434/v1';
    urlInput.value = lm.baseUrl || 'http://127.0.0.1:11434/v1';
    lc.appendChild(urlInput);
    const modelLabel = el('label', null, 'Model name');
    modelLabel.htmlFor = 'localModelName';
    lc.appendChild(modelLabel);
    const modelInput = document.createElement('input');
    modelInput.type = 'text';
    modelInput.id = 'localModelName';
    modelInput.autocomplete = 'off';
    modelInput.spellcheck = false;
    modelInput.placeholder = 'huihui_ai/qwen3-abliterated:8b';
    modelInput.value = lm.model || '';
    lc.appendChild(modelInput);
    lc.appendChild(el('p', lm.active ? 'status-ok' : 'muted', lm.line || 'Local model is off. Abliterated stays on Kitani.'));
    const row = el('div', 'local-test-row');
    const testBtn = el('button', 'primary-btn', 'Test');
    testBtn.type = 'button';
    const testResult = el('p', 'muted');
    testResult.id = 'localModelResult';
    if (lm.lastTest) {
      if (lm.lastTest.ok) {
        testResult.className = 'status-ok';
        testResult.textContent = `Test passed. Local model replied: "${lm.lastTest.reply}"`;
      } else {
        testResult.className = 'status-bad';
        testResult.textContent = 'Test failed: ' + (lm.lastTest.error || 'the local model did not answer.');
      }
    }
    testBtn.onclick = async () => {
      testBtn.disabled = true;
      testResult.className = 'muted';
      testResult.textContent = 'Testing local model with one tiny message...';
      const r = await window.rook.testLocalModel(urlInput.value, modelInput.value);
      if (r && r.localModel) {
        // Rebuild the card so both the routing line and Test result are current.
        await renderSettings();
        return;
      }
      testResult.className = 'status-bad';
      testResult.textContent = 'Test failed: ' + ((r && r.error) || 'the local model did not answer.');
      testBtn.disabled = false;
    };
    row.appendChild(testBtn);
    row.appendChild(testResult);
    lc.appendChild(row);
    const help = el('p', 'muted local-help', 'Run ollama, then pull an abliterated model, for example `ollama pull huihui_ai/qwen3-abliterated:8b`.');
    lc.appendChild(help);
    body.appendChild(lc);
  }

  const c = el('div', 'card');
  c.appendChild(el('h3', null, 'Model routing'));
  c.appendChild(el('p', null, s.keys.normal));
  c.appendChild(el('p', null, s.keys.abliterated));
  c.appendChild(el('p', null, 'Photos: Pollinations free image API (no key), live model sana; baked Gemini/NVIDIA image keys are not usable for pictures.'));
  body.appendChild(c);

  const k = el('div', 'card');
  k.appendChild(el('h3', null, 'Built-in keys in this build'));
  const row = (label, present) => {
    const p = el('p', null, label + ': ');
    p.appendChild(el('b', present ? 'status-ok' : 'status-bad', present ? 'present' : 'missing'));
    k.appendChild(p);
  };
  row('GOOGLE_GEMINI_API_KEY', s.keys.present.gemini);
  row('NVIDIA_API_KEY', s.keys.present.nvidia);
  row('KITANI_API_KEY', s.keys.present.kitani);
  body.appendChild(k);

  const paths = el('div', 'card');
  paths.appendChild(el('h3', null, 'Where Rook keeps things'));
  paths.appendChild(el('div', 'muted', 'Memory and chat history (same record shape as the phone):'));
  paths.appendChild(el('pre', 'path', s.memoryPath));
  paths.appendChild(el('div', 'muted', "Files Rook makes (Rook's folder under Documents):"));
  paths.appendChild(el('pre', 'path', s.paths.rookFolder));
  paths.appendChild(el('div', 'muted', 'Temporary Abliterated folder (wiped when you leave Abliterated mode or quit):'));
  paths.appendChild(el('pre', 'path', s.paths.incognitoFolder));
  body.appendChild(paths);

  const cc = el('div', 'card');
  cc.appendChild(el('h3', null, 'Check connection'));
  cc.appendChild(el('p', null, 'Makes one real short model call for the current mode (' + (mode === 'ABLITERATED' ? (s.localModel && s.localModel.active ? 'Abliterated: Local model' : 'Abliterated: Kitani') : 'Normal: Gemini first') + ') and shows the reply.'));
  const btn = el('button', 'primary-btn', 'Check connection');
  const out = el('div');
  btn.onclick = async () => {
    btn.disabled = true;
    out.innerHTML = '';
    out.appendChild(el('p', 'muted', 'Calling the model...'));
    const r = await window.rook.checkConnection();
    out.innerHTML = '';
    if (r.ok) {
      out.appendChild(el('p', 'status-ok', `Connected. ${r.model} replied: "${r.reply}"`));
    } else {
      out.appendChild(el('p', 'status-bad', 'Failed: ' + r.error));
    }
    btn.disabled = false;
  };
  cc.appendChild(btn);
  cc.appendChild(out);
  body.appendChild(cc);

  const upCard = el('div', 'card');
  upCard.appendChild(el('h3', null, 'App updates'));
  upCard.appendChild(el('p', null, `Rook desktop ${s.version}. Reads the newest Windows release from GitHub with no key. Nothing installs until you tap Update.`));
  const checkBtn = el('button', 'primary-btn', 'Check for updates');
  checkBtn.id = 'checkUpdatesBtn';
  const checkOut = el('p', 'muted');
  checkOut.id = 'checkUpdatesOut';
  checkBtn.onclick = async () => {
    checkBtn.disabled = true;
    checkOut.className = 'muted';
    checkOut.textContent = 'Checking GitHub releases...';
    const r = await window.rook.checkUpdate();
    if (r && r.update) {
      updateState = r.update;
      updateDismissed = false;
      renderUpdate();
    }
    if (r && r.error) {
      checkOut.className = 'status-bad';
      checkOut.textContent = r.error;
    } else if (r && r.upToDate) {
      checkOut.className = 'status-ok';
      checkOut.textContent = `Rook ${s.version} is up to date.`;
    } else if (r && r.skipped) {
      checkOut.className = 'muted';
      checkOut.textContent = `Rook ${r.update.version} was skipped. It stays hidden until a newer version is ready.`;
    } else if (r && r.update) {
      checkOut.className = 'status-ok';
      checkOut.textContent = `Rook ${r.update.version} is ready. See the card at the top.`;
    } else {
      checkOut.className = 'status-bad';
      checkOut.textContent = 'Could not check for updates right now.';
    }
    checkBtn.disabled = false;
  };
  upCard.appendChild(checkBtn);
  upCard.appendChild(checkOut);
  body.appendChild(upCard);

  const about = el('div', 'card');
  about.appendChild(el('h3', null, `Rook desktop ${s.version}`));
  about.appendChild(el('p', null, 'Same look, prompts, models, tools and shared encrypted memory as the Rook Android app. One Rook identity for now; named bots come later.'));
  body.appendChild(about);
}

async function init() {
  $('brandIcon').innerHTML = ICONS.rook;
  $('memoryBtn').innerHTML = ICONS.star;
  $('settingsBtn').innerHTML = ICONS.gear;
  $('attachBtn').innerHTML = ICONS.attach;
  $('sendBtn').textContent = '↵';
  const lightbox = $('imageLightbox');
  if (lightbox) lightbox.onclick = (e) => { if (e.target === lightbox) closeImageLightbox(); };
  if ($('viewerClose')) $('viewerClose').onclick = closeImageLightbox;
  if ($('viewerZoomIn')) $('viewerZoomIn').onclick = () => viewerZoom(0.5);
  if ($('viewerZoomOut')) $('viewerZoomOut').onclick = () => viewerZoom(-0.5);
  if ($('viewerFit')) $('viewerFit').onclick = viewerFit;

  window.rook.onEvent(handleEvent);
  const s = await window.rook.init();
  syncState = s.sync || null;
  currentHandoffs = s.handoffs || [];
  updateState = s.update || null;
  whatsNewState = s.whatsNew || whatsNewState;
  applyMode(s.mode);
  renderChat(s.chat);
  renderUpdate();
  renderWhatsNew();

  $('whatsNewClose').onclick = async () => {
    const r = await window.rook.closeWhatsNew();
    if (r && r.whatsNew) whatsNewState = r.whatsNew;
    else whatsNewState = { ...whatsNewState, show: false };
    renderWhatsNew();
  };

  $('updateBtn').onclick = async () => {
    const r = await window.rook.startUpdate();
    if (r && r.update) updateState = r.update;
    renderUpdate();
  };
  $('updateLaterBtn').onclick = () => {
    if (updateState) updateDismissedVersion = updateState.version;
    updateDismissed = true;
    renderUpdate();
  };
  $('updateSkipBtn').onclick = async () => {
    const r = await window.rook.skipUpdate();
    if (r && r.update) updateState = r.update;
    updateDismissed = false;
    renderUpdate();
  };
  // Update checks run from the main process on app ready, focus and activate (throttled).

  $('normalBtn').onclick = () => switchMode('NORMAL');
  $('abliBtn').onclick = () => switchMode('ABLITERATED');
  $('memoryBtn').onclick = () => showView(currentView === 'memory' ? 'chat' : 'memory');
  $('settingsBtn').onclick = () => showView(currentView === 'settings' ? 'chat' : 'settings');
  document.querySelectorAll('.tab-btn').forEach((b) => { b.onclick = () => showView(b.dataset.view); });

  $('sendBtn').onclick = () => {
    const text = $('input').value;
    const atts = pendingAttachments;
    pendingAttachments = [];
    renderAttachStatus();
    $('input').value = '';
    autoGrow();
    send(text, atts, false);
  };
  $('input').addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      $('sendBtn').click();
    }
  });
  $('input').addEventListener('input', autoGrow);
  $('attachBtn').onclick = async () => {
    if (busy) { toast('Wait for the current task to finish first.'); return; }
    const r = await window.rook.pickAttachments();
    if (!r.ok) { toast('Could not open the file picker.'); return; }
    for (const e of r.errors || []) toast(e);
    for (const a of r.attachments || []) pendingAttachments.push(a);
    renderAttachStatus();
  };
  $('skillSaveBtn').onclick = async () => {
    const btn = $('skillSaveBtn');
    btn.disabled = true;
    $('skillError').textContent = '';
    const r = await window.rook.saveSkill({ name: $('skillName').value, steps: $('skillSteps').value, whenToUse: '' });
    if (!r || !r.ok) {
      $('skillError').textContent = (r && r.error) || 'Could not save the skill.';
      btn.disabled = false;
      return;
    }
    hideSkillSheet();
    toast(r.message || 'Saved skill.');
    if (currentView === 'memory') renderMemory();
  };
  $('skillSheet').addEventListener('click', (e) => { if (e.target === $('skillSheet')) hideSkillSheet(); });
  document.addEventListener('pointerdown', (e) => {
    const m = $('bubbleMenu');
    if (m && !m.classList.contains('hidden') && !m.contains(e.target)) hideBubbleMenu();
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') { hideBubbleMenu(); hideSkillSheet(); closeImageLightbox(); }
  });
  $('input').focus();
}

document.addEventListener('DOMContentLoaded', init);
