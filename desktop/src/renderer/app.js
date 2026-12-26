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
let wfState = { list: [], selectedId: 'money-loop', detailId: '', edit: null, layout: null, layoutKey: '', canvas: null, poll: null, raf: null };
let libState = { kind: 'all', botId: 0, query: '' };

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
  if (typeof renderLibrary === 'function' && currentView === 'library') renderLibrary();
  for (const name of ['workshop', 'workflows']) {
    const tab = document.querySelector('.tab-btn[data-view="' + name + '"]');
    if (tab) tab.classList.toggle('hidden', abl);
    if (abl && currentView === name) showView('chat');
  }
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

async function shareAnswerPage(text) {
  const r = await window.rook.pagesShare(text);
  if (!r || !r.ok) { toast((r && r.error) || 'Could not publish the page. The content is saved on this laptop.'); return; }
  if (r.copied) toast('Link copied.');
  else if (r.removed) toast('Page removed. The link no longer works.');
  else toast('Page published.');
}

function addActions(bubble, text, isLastAgent) {
  const row = el('div', 'bubble-actions');
  const copy = el('button', 'mini-btn', 'Copy');
  copy.onclick = () => { window.rook.copy(text); toast('Copied.'); };
  row.appendChild(copy);
  if (mode !== 'ABLITERATED') {
    const share = el('button', 'mini-btn', 'Share');
    share.onclick = () => { shareAnswerPage(text); };
    row.appendChild(share);
  }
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
  if (action === 'share') return 'Share';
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
      else if (action === 'share') shareAnswerPage(info.reply);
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
  for (const v of ['chat', 'memory', 'settings', 'botChat', 'timers', 'library', 'workshop', 'dashboard', 'workflows', 'triggers']) {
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
    if (currentView === 'dashboard') renderDashboard();
    if (currentView === 'workflows') refreshWorkflowLive();
  } else if (ev.type === 'triggersUpdated') {
    if (currentView === 'triggers') renderTriggers();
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
  for (const v of ['chat', 'memory', 'settings', 'botChat', 'timers', 'library', 'workshop', 'dashboard', 'workflows', 'triggers']) {
    $(v + 'View').classList.toggle('hidden', v !== view);
  }
  if (view !== 'botChat') { botChat = null; }
  document.querySelectorAll('.tab-btn').forEach((b) => b.classList.toggle('active', b.dataset.view === view));
  $('memoryBtn').classList.toggle('active', view === 'memory');
  $('settingsBtn').classList.toggle('active', view === 'settings');
  if (view === 'memory') renderMemory();
  if (view === 'settings') renderSettings();
  if (view === 'timers') renderTimers();
  if (view === 'library') renderLibrary();
  if (view === 'workshop') renderWorkshop();
  if (view === 'dashboard') renderDashboard();
  if (view === 'workflows') renderWorkflows();
  if (view === 'triggers') renderTriggers();
  if (view !== 'workflows' && wfState.poll) { clearInterval(wfState.poll); wfState.poll = null; }
  if (view !== 'workflows' && wfState.raf) { cancelAnimationFrame(wfState.raf); wfState.raf = null; }
}

function dashMetric(parent, label, value, key, reason, sub) {
  const btn = el('button', 'dash-row');
  btn.type = 'button';
  btn.title = 'Show the real items behind ' + label;
  const line = el('div', 'dash-row-line');
  line.appendChild(el('span', 'dash-label', label));
  line.appendChild(el('b', 'dash-value', value));
  line.appendChild(el('span', 'dash-chev', '›'));
  btn.appendChild(line);
  if (reason) btn.appendChild(el('div', 'dash-reason', reason));
  if (sub) btn.appendChild(el('div', 'dash-reason', sub));
  btn.onclick = () => openDashDetail(key);
  parent.appendChild(btn);
}

function dashStat(parent, title, value, key) {
  const b = el('button', 'dash-stat');
  b.type = 'button';
  b.appendChild(el('span', 'dash-stat-title', title));
  b.appendChild(el('b', 'dash-stat-value', value));
  b.onclick = () => openDashDetail(key);
  parent.appendChild(b);
}

async function openDashDetail(key) {
  const box = $('dashDetailCard');
  if (!box) return;
  let r = null;
  try { r = await window.rook.dashboardDetail(key); } catch (e) { r = null; }
  if (!r || !r.ok) { toast((r && r.error) || 'Could not read that detail.'); return; }
  const det = r.detail || {};
  box.innerHTML = '';
  box.classList.remove('hidden');
  const head = el('div', 'dash-detail-head');
  head.appendChild(el('h3', null, det.title || key));
  const close = el('button', 'mini-btn', 'Close');
  close.type = 'button';
  close.onclick = () => { box.classList.add('hidden'); box.innerHTML = ''; };
  head.appendChild(close);
  box.appendChild(head);
  const items = det.items || [];
  if (!items.length) {
    box.appendChild(el('div', 'dash-detail-empty', det.emptyReason || 'No items are stored for this number.'));
  }
  for (const it of items) {
    const row = el('div', 'dash-detail-item');
    row.appendChild(el('div', 'dash-detail-title', it.title || ''));
    if (it.body) row.appendChild(el('div', 'dash-detail-body', it.body));
    if (it.url) {
      const link = el('button', 'lrw-link-btn', 'Open link: ' + it.url);
      link.type = 'button';
      link.onclick = () => window.rook.openUrl(it.url);
      row.appendChild(link);
    }
    box.appendChild(row);
  }
  box.scrollIntoView({ block: 'nearest' });
}

function drawDashChart(canvas, months) {
  if (!canvas || !months || !months.length) return;
  const css = getComputedStyle(document.body);
  const accent = (css.getPropertyValue('--accent-top') || '#2E9BFF').trim();
  const grid = (css.getPropertyValue('--card-stroke') || '#253246').trim();
  const text = (css.getPropertyValue('--text-on-card') || '#F2F5FA').trim();
  const muted = (css.getPropertyValue('--text-secondary') || '#8A9AB3').trim();
  const width = Math.max(320, canvas.clientWidth || 640);
  const height = 190;
  const ratio = window.devicePixelRatio || 1;
  canvas.width = Math.floor(width * ratio);
  canvas.height = Math.floor(height * ratio);
  canvas.style.height = height + 'px';
  const ctx = canvas.getContext('2d');
  ctx.scale(ratio, ratio);
  ctx.clearRect(0, 0, width, height);
  const left = 24;
  const right = width - 16;
  const top = 34;
  const base = height - 38;
  const slot = (right - left) / months.length;
  let maxValue = 0;
  for (const m of months) maxValue = Math.max(maxValue, (Number(m.earnedCents) || 0) + (Number(m.pendingCents) || 0));
  ctx.strokeStyle = grid;
  ctx.lineWidth = 1;
  ctx.beginPath();
  ctx.moveTo(left, base); ctx.lineTo(right, base);
  ctx.moveTo(left, top); ctx.lineTo(right, top);
  ctx.moveTo(left, (top + base) / 2); ctx.lineTo(right, (top + base) / 2);
  ctx.stroke();
  ctx.font = '600 13px "Segoe UI", system-ui, sans-serif';
  ctx.textAlign = 'center';
  ctx.fillStyle = text;
  if (maxValue <= 0) {
    ctx.strokeStyle = accent;
    ctx.lineWidth = 3;
    ctx.beginPath();
    ctx.moveTo(left + slot / 2, base);
    ctx.lineTo(right - slot / 2, base);
    ctx.stroke();
    ctx.fillStyle = accent;
    for (let i = 0; i < months.length; i += 1) {
      const cx = left + slot * i + slot / 2;
      ctx.beginPath(); ctx.arc(cx, base, 4, 0, Math.PI * 2); ctx.fill();
    }
  }
  for (let i = 0; i < months.length; i += 1) {
    const m = months[i];
    const cx = left + slot * i + slot / 2;
    const earned = Number(m.earnedCents) || 0;
    const pending = Number(m.pendingCents) || 0;
    const total = earned + pending;
    ctx.fillStyle = text;
    ctx.fillText('$' + (total / 100).toFixed(2), cx, maxValue > 0 && total > 0 ? base - ((base - top) * total / maxValue) - 10 : base - 12);
    if (maxValue > 0) {
      const barW = Math.min(22, Math.max(8, slot * 0.22));
      const maxH = base - top;
      if (earned > 0) {
        const eh = Math.max(2, maxH * earned / maxValue);
        ctx.fillStyle = accent;
        ctx.fillRect(cx - barW - 2, base - eh, barW, eh);
      }
      if (pending > 0) {
        const ph = Math.max(2, maxH * pending / maxValue);
        ctx.fillStyle = muted;
        ctx.fillRect(cx + 2, base - ph, barW, ph);
      }
    }
    ctx.fillStyle = muted;
    ctx.fillText(m.label || m.key || '', cx, base + 24);
  }
}

async function renderDashboard() {
  const body = $('dashboardBody');
  if (!body) return;
  body.innerHTML = '';
  const lead = el('div', 'page-lead', 'Local Reach Workshop dashboard. Every number comes from the same saved workspace as the workshop. Tap a number to see the real items behind it.');
  body.appendChild(lead);
  let r = null;
  try { r = await window.rook.lrwDashboard(); } catch (e) { r = null; }
  if (!r || r.off) {
    body.appendChild(el('div', 'card dash-off', (r && r.line) || 'Abliterated mode: the Local Reach Workshop dashboard is off. Nothing is read or written.'));
    return;
  }
  const ws = r.workspace || {};
  const d = r.dashboard || {};
  const money = d.money || {};
  const funnel = d.funnel || {};
  const runs = d.runs || {};
  const work = d.work || {};
  const chart = d.chart || {};
  const actions = el('div', 'dash-actions');
  const refresh = el('button', 'primary-btn', 'Refresh');
  refresh.type = 'button';
  refresh.id = 'dashRefresh';
  refresh.onclick = async () => { await renderDashboard(); toast('Refreshed from the saved workspace.'); };
  actions.appendChild(refresh);
  actions.appendChild(el('span', 'dash-stamp', 'Real saved data only. Zeros stay until something real happens.'));
  body.appendChild(actions);

  const summary = el('div', 'dash-summary');
  dashStat(summary, 'Earned', '$' + ((Number(money.earnedCents) || 0) / 100).toFixed(2), 'earned');
  dashStat(summary, 'Pending', '$' + ((Number(money.pendingCents) || 0) / 100).toFixed(2), 'pending');
  dashStat(summary, 'Leads', String(funnel.leads || 0), 'leads');
  dashStat(summary, 'Waiting yes', String(work.waitingYes || 0), 'waiting_yes');
  body.appendChild(summary);

  const detail = el('div', 'card dash-detail hidden');
  detail.id = 'dashDetailCard';
  body.appendChild(detail);

  const grid = el('div', 'dash-grid');
  const card = (title) => {
    const c = el('div', 'card dash-card');
    c.appendChild(el('h3', null, title));
    grid.appendChild(c);
    return c;
  };
  const moneyCard = card('Money');
  dashMetric(moneyCard, 'Earned to date', '$' + ((Number(money.earnedCents) || 0) / 100).toFixed(2), 'earned');
  dashMetric(moneyCard, 'Pending (unpaid links)', '$' + ((Number(money.pendingCents) || 0) / 100).toFixed(2), 'pending');
  dashMetric(moneyCard, 'This month', money.thisMonthCents == null ? '—' : '$' + (money.thisMonthCents / 100).toFixed(2), 'this_month', money.thisMonthCents == null ? money.thisMonthReason : '');
  dashMetric(moneyCard, 'Last month', money.lastMonthCents == null ? '—' : '$' + (money.lastMonthCents / 100).toFixed(2), 'last_month', money.lastMonthCents == null ? money.lastMonthReason : '');
  dashMetric(moneyCard, 'Average per deal', money.avgPerDealCents == null ? '—' : '$' + (money.avgPerDealCents / 100).toFixed(2), 'avg_deal', money.avgPerDealReason || '');
  if (money.note) moneyCard.appendChild(el('div', 'dash-note', money.note));

  const funnelCard = card('Funnel');
  dashMetric(funnelCard, 'Leads found', String(funnel.leads || 0), 'leads');
  dashMetric(funnelCard, 'Demos built', String(funnel.demos || 0), 'demos');
  dashMetric(funnelCard, 'Drafts written', String(funnel.drafts || 0), 'drafts');
  dashMetric(funnelCard, 'Messages sent', String(funnel.sent || 0), 'sent');
  dashMetric(funnelCard, 'Replies received', funnel.replies == null ? '—' : String(funnel.replies), 'replies', funnel.repliesReason || '');
  dashMetric(funnelCard, 'Deals closed', funnel.deals == null ? '—' : String(funnel.deals), 'deals', funnel.dealsReason || '');
  const convKeys = { Leads: 'demos', Demos: 'drafts', Drafts: 'sent', Sent: 'replies', Replies: 'deals' };
  for (const c of (funnel.conversions || [])) {
    dashMetric(funnelCard, `${c.from} → ${c.to}`, c.pct == null ? '—' : `${c.pct}%`, convKeys[c.from] || 'leads', c.pct == null ? (c.reason || '') : '');
  }

  const runsCard = card('Runs');
  dashMetric(runsCard, 'Runs done', String(runs.done || 0), 'runs_done');
  dashMetric(runsCard, 'Runs failed', String(runs.failed || 0), 'runs_failed', (runs.failed || 0) === 0 ? 'No failed runs are stored.' : '');
  const lastAt = Number(runs.lastAt) || 0;
  const lastTime = lastAt > 0 ? fmtDate(lastAt) : '—';
  dashMetric(runsCard, 'Last run', lastTime, 'last_run', '', lastAt > 0 ? String(runs.lastResult || '').split('\n')[0].slice(0, 130) : 'No runs yet.');
  dashMetric(runsCard, 'Average run length', runs.avgMs == null ? '—' : dashFmtDuration(runs.avgMs), 'avg_run', runs.avgReason || '');
  dashMetric(runsCard, 'Automatic runs', String(runs.auto || 0), 'auto_runs');
  dashMetric(runsCard, 'Manual runs', String(runs.manual || 0), 'manual_runs');

  const workCard = card('Work');
  dashMetric(workCard, 'Top niche or service', work.topNiche ? `${work.topNiche.label} (${work.topNiche.count})` : '—', 'top_niche', work.topNiche ? '' : (work.topNicheReason || ''));
  dashMetric(workCard, 'Top lead source', work.topSource ? `${work.topSource.label} (${work.topSource.count})` : '—', 'top_source', work.topSource ? '' : (work.topSourceReason || ''));
  dashMetric(workCard, 'Leads waiting on your yes', String(work.waitingYes || 0), 'waiting_yes');

  const chartCard = el('div', 'card dash-card dash-chart-card');
  chartCard.appendChild(el('h3', null, 'Money over time'));
  const months = chart.months || [];
  const allKnown = months.length > 0 && months.every((m) => m.earnedCents != null && m.pendingCents != null);
  if (!months.length || !allKnown) {
    chartCard.appendChild(el('div', 'dash-note', chart.reason || 'No monthly money data is stored yet.'));
  } else {
    const canvas = document.createElement('canvas');
    canvas.id = 'dashChart';
    canvas.className = 'dash-chart';
    chartCard.appendChild(canvas);
    if (chart.zeroReal) chartCard.appendChild(el('div', 'dash-note', 'No Stripe payments yet. The $0.00 line is real.'));
    for (const m of months) {
      dashMetric(chartCard, `${m.label} · ${m.runs || 0} runs`, '$' + ((Number(m.earnedCents) || 0) / 100).toFixed(2) + ' earned', 'month:' + m.key, 'Pending $' + ((Number(m.pendingCents) || 0) / 100).toFixed(2));
    }
    grid.appendChild(chartCard);
    body.appendChild(grid);
    requestAnimationFrame(() => drawDashChart(canvas, months));
    drawDashChart(canvas, months);
    return;
  }
  grid.appendChild(chartCard);

  body.appendChild(grid);
}

function dashFmtDuration(ms) {
  const sec = Math.floor(Math.max(0, Number(ms) || 0) / 1000);
  return sec < 60 ? `${sec}s` : `${Math.floor(sec / 60)}m ${String(sec % 60).padStart(2, '0')}s`;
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
  const lastAuto = ws.schedule && ws.schedule.lastAutoAt ? `Last automatic run: ${fmtDate(ws.schedule.lastAutoAt)} — ${String(ws.schedule.lastAutoResult || '').slice(0, 180)}` : 'Last automatic run: none yet.';
  sched.appendChild(el('div', 'muted', `Starts by itself once a day at the chosen time. Rook keeps running in the tray when you close the window, and Start with Windows in Settings lets the daily run happen without opening Rook. Never during another turn, never without network, never in Abliterated mode. ${lastDay}`));
  sched.appendChild(el('div', 'muted', lastAuto));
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
  const openMeshBtn = el('button', 'primary-btn', 'Open visual mesh and workflows');
  openMeshBtn.type = 'button';
  openMeshBtn.id = 'openWorkflowsBtn';
  openMeshBtn.onclick = () => showView('workflows');
  wcard.appendChild(openMeshBtn);
  wcard.appendChild(el('div', 'muted', `${ws.workflow.name} · ${ws.workflow.nodes.length} nodes · ${ws.workflow.links.length} links`));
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
    c.appendChild(el('div', 'muted', `To: ${d.to || '(no public email yet)'} · ${d.lead || ''} · Status: ${d.status || 'pending'}`));
    if (d.contactRoute) c.appendChild(el('div', 'muted', `Real contact route (${d.contactType || 'contact'}): ${d.contactRoute}`));
    c.appendChild(el('pre', 'lrw-draft-text', d.text || ''));
    if ((d.status || 'pending') !== 'sent' && (d.status || 'pending') !== 'ready_to_contact') {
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
      c.appendChild(el('div', 'muted', d.status === 'ready_to_contact' ? 'Approved for contact only. Nothing was sent.' : 'Sent after approval.'));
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


/* ---------- Piece 28: workflows, mesh canvas and builder ---------- */
const WF_TYPES = ['search_web', 'open_page', 'read_page', 'ask_model', 'make_file', 'edit_file', 'open_demo', 'mail_draft', 'wait_yes', 'payment_link', 'save_leads'];
const WF_TYPE_LABELS = {
  search_web: 'Search the web', open_page: 'Open a page', read_page: 'Read a page', ask_model: 'Ask a model',
  make_file: 'Make a file', edit_file: 'Edit a file', open_demo: 'Open demo in browser', mail_draft: 'Write a mail draft',
  wait_yes: 'Wait for my yes', payment_link: 'Make a payment link', save_leads: 'Save real leads',
};
function wfCss(name, fallback) {
  try { const v = getComputedStyle(document.body).getPropertyValue(name).trim(); return v || fallback; } catch (e) { return fallback; }
}
function wfTriggerLine(t) {
  const x = t || {};
  if (x.type === 'daily') return `Daily at ${x.time || '09:00'}`;
  if (x.type === 'hours') return `Every ${x.hours || 4} hours`;
  if (x.type === 'open') return 'On open';
  return 'Manual';
}
function wfSelected() {
  const id = wfState.selectedId;
  return wfState.list.find((w) => w.id === id) || wfState.list[0] || null;
}
function wfClone(o) { return JSON.parse(JSON.stringify(o)); }

async function renderWorkflows() {
  const body = $('workflowsBody');
  if (!body) return;
  body.innerHTML = '';
  body.appendChild(el('div', 'page-lead', 'Set up workflows from plain steps and watch the mesh light up while a run goes. Local Reach Workshop is the default workflow and can be edited the same way. Nothing is sent and no charge is made without your yes.'));
  if (mode === 'ABLITERATED') {
    body.appendChild(el('div', 'card', 'Abliterated mode: workflows and Local Reach Workshop are off. Nothing is read or written.'));
    return;
  }
  const r = await window.rook.workflowsGet();
  if (!r || r.off) {
    body.appendChild(el('div', 'card', (r && r.line) || 'Workflows are off. Nothing is read or written.'));
    return;
  }
  wfState.list = r.workflows || [];
  if (!wfState.list.some((w) => w.id === wfState.selectedId)) wfState.selectedId = wfState.list[0] ? wfState.list[0].id : 'money-loop';
  const sel = wfSelected();

  body.appendChild(el('div', 'page-section-title', `Workflows (${wfState.list.length})`));
  const newBtn = el('button', 'primary-btn', 'New workflow');
  newBtn.type = 'button'; newBtn.id = 'wfNewBtn';
  newBtn.onclick = () => {
    wfState.edit = { id: '', name: 'New workflow', enabled: true, trigger: { type: 'manual', time: '09:00', hours: 4 }, nodes: [{ id: 'step_1', type: 'search_web', label: 'Search the web', instruction: '', enabled: true, status: 'waiting', detail: '', lastMs: 0, stepIndex: -1 }], links: [], lastRunAt: 0, lastResult: '' };
    renderWorkflows();
  };
  body.appendChild(newBtn);
  for (const wf of wfState.list) {
    const c = el('div', 'card wf-card' + (sel && sel.id === wf.id ? ' selected' : ''));
    c.dataset.wfId = wf.id;
    c.appendChild(el('h3', null, wf.name));
    c.appendChild(el('div', 'muted', `${wfTriggerLine(wf.trigger)} · ${wf.nodes.length} steps · ${wf.enabled ? 'On' : 'Off'}`));
    c.appendChild(el('div', 'muted', wf.lastRunAt ? `Last run ${fmtDate(wf.lastRunAt)} — ${wf.lastResult || 'finished'}` : 'Last run: never yet'));
    const row = el('div', 'card-actions wf-actions');
    const run = el('button', 'primary-btn', 'Run now'); run.type = 'button'; run.dataset.action = 'wf-run'; run.dataset.id = wf.id;
    run.onclick = async () => {
      run.disabled = true;
      toast('Workflow started: ' + wf.name);
      try {
        const res = await window.rook.workflowRun(wf.id);
        if (res && !res.ok) toast(res.error || 'Could not start the workflow.');
        else if (res && res.summary) toast('Finished: ' + String(res.summary).slice(0, 120));
      } catch (e) { toast('Workflow failed to start.'); }
      run.disabled = false;
      refreshWorkflowLive();
    };
    row.appendChild(run);
    const edit = el('button', 'mini-btn', 'Edit'); edit.type = 'button'; edit.dataset.action = 'wf-edit'; edit.dataset.id = wf.id;
    edit.onclick = () => { wfState.edit = wfClone(wf); wfState.selectedId = wf.id; renderWorkflows(); };
    row.appendChild(edit);
    const mesh = el('button', 'mini-btn', 'Mesh'); mesh.type = 'button'; mesh.dataset.action = 'wf-mesh'; mesh.dataset.id = wf.id;
    mesh.onclick = () => { wfState.selectedId = wf.id; wfState.detailId = ''; wfState.layoutKey = ''; renderWorkflows(); const cv = $('workflowCanvas'); if (cv) cv.scrollIntoView({ block: 'center' }); };
    row.appendChild(mesh);
    const tog = el('button', 'mini-btn', wf.enabled ? 'Turn off' : 'Turn on'); tog.type = 'button'; tog.dataset.action = 'wf-toggle'; tog.dataset.id = wf.id;
    tog.onclick = async () => { const res = await window.rook.workflowToggle(wf.id, !wf.enabled); if (!res.ok) toast(res.error || 'Could not change the workflow.'); renderWorkflows(); };
    row.appendChild(tog);
    if (wf.id !== 'money-loop') {
      const del = el('button', 'mini-btn', 'Delete'); del.type = 'button'; del.dataset.action = 'wf-delete'; del.dataset.id = wf.id;
      del.onclick = async () => { const res = await window.rook.workflowDelete(wf.id); if (!res.ok) toast(res.error || 'Could not delete the workflow.'); else { wfState.selectedId = 'money-loop'; } renderWorkflows(); };
      row.appendChild(del);
    }
    c.appendChild(row);
    body.appendChild(c);
  }

  body.appendChild(el('div', 'page-section-title', 'Workflow mesh'));
  const selLine = el('div', 'muted', sel ? `${sel.name} · ${wfTriggerLine(sel.trigger)} · ${sel.nodes.length} nodes` : 'No workflow selected.');
  body.appendChild(selLine);
  const canvasCard = el('div', 'card wf-mesh-card');
  const canvas = document.createElement('canvas');
  canvas.id = 'workflowCanvas';
  canvas.className = 'wf-canvas';
  canvasCard.appendChild(canvas);
  const detail = el('div', 'wf-detail hidden'); detail.id = 'wfDetail';
  canvasCard.appendChild(detail);
  body.appendChild(canvasCard);
  const legend = el('div', 'wf-legend');
  for (const [label, cls] of [['Waiting', 'waiting'], ['Running', 'running'], ['Done', 'done'], ['Failed', 'failed'], ['Skipped', 'skipped']]) {
    const item = el('span', 'wf-legend-item'); item.appendChild(el('span', 'wf-legend-dot ' + cls)); item.appendChild(el('span', null, label)); legend.appendChild(item);
  }
  body.appendChild(legend);
  wfState.canvas = canvas;
  wfState.detail = detail;
  wfState.layout = null; wfState.layoutKey = '';
  if (sel) {
    const avail = body.clientWidth || 840;
    const width = Math.max(300, Math.min(840, avail));
    const key = sel.id + '|' + width + '|' + sel.nodes.map((n) => n.id).join(',');
    const layout = await window.rook.workflowLayout(sel.nodes, width, { pad: 14, gapX: 24, gapY: 28, nodeH: 76 });
    wfState.layout = layout; wfState.layoutKey = key; wfState.layoutW = width;
    const dpr = window.devicePixelRatio || 1;
    canvas.style.width = width + 'px';
    canvas.style.height = layout.height + 'px';
    canvas.width = Math.round(width * dpr);
    canvas.height = Math.round(layout.height * dpr);
    canvas.onclick = (ev) => {
      const rect = canvas.getBoundingClientRect();
      const x = (ev.clientX - rect.left) * (width / rect.width);
      const y = (ev.clientY - rect.top) * (layout.height / rect.height);
      let hit = '';
      for (const n of sel.nodes) {
        const p = layout.positions.get(n.id);
        if (p && x >= p.x && x <= p.x + p.w && y >= p.y && y <= p.y + p.h) { hit = n.id; break; }
      }
      wfState.detailId = hit;
      updateWfDetail();
      drawWorkflowMesh();
    };
    drawWorkflowMesh();
    updateWfDetail();
    ensureWfAnimation();
  }
  if (!wfState.poll) wfState.poll = setInterval(refreshWorkflowLive, 550);

  if (wfState.edit) {
    body.appendChild(el('div', 'page-section-title', wfState.edit.id ? 'Edit workflow' : 'New workflow'));
    body.appendChild(renderWorkflowBuilder());
  }
}

function updateWfDetail() {
  const box = wfState.detail;
  const wf = wfSelected();
  if (!box) return;
  box.innerHTML = '';
  if (!wf || !wfState.detailId) { box.classList.add('hidden'); return; }
  const n = wf.nodes.find((x) => x.id === wfState.detailId);
  if (!n) { box.classList.add('hidden'); return; }
  box.classList.remove('hidden');
  box.dataset.nodeId = n.id;
  box.appendChild(el('div', 'wf-detail-type', WF_TYPE_LABELS[n.type] || n.type));
  box.appendChild(el('h3', null, n.label));
  box.appendChild(el('div', 'muted', n.enabled ? 'Step is on.' : 'Step is turned off.'));
  if (n.instruction) box.appendChild(el('div', 'wf-detail-row', 'Instruction: ' + n.instruction));
  box.appendChild(el('div', 'wf-detail-row', 'Last result: ' + (n.detail || '(nothing yet)')));
  box.appendChild(el('div', 'wf-detail-row', 'Took: ' + (n.lastMs ? `${(n.lastMs / 1000).toFixed(1)} s` : 'not run yet')));
  box.appendChild(el('div', 'wf-detail-row', 'State: ' + n.status));
  const row = el('div', 'card-actions');
  const jump = el('button', 'mini-btn', 'Show step in chat'); jump.type = 'button'; jump.dataset.action = 'wf-step-link';
  jump.onclick = () => {
    showView('chat');
    const rows = document.querySelectorAll('#messages .step-row');
    const idx = Number(n.stepIndex);
    const target = idx >= 0 && rows[idx] ? rows[idx] : rows[rows.length - 1];
    if (target) { target.scrollIntoView({ block: 'center' }); target.classList.add('wf-flash'); setTimeout(() => target.classList.remove('wf-flash'), 1600); }
    else toast('No matching step row in this chat yet.');
  };
  row.appendChild(jump);
  const close = el('button', 'mini-btn', 'Close'); close.type = 'button';
  close.onclick = () => { wfState.detailId = ''; updateWfDetail(); drawWorkflowMesh(); };
  row.appendChild(close);
  box.appendChild(row);
}

function wfRoundRect(ctx, x, y, w, h, r) {
  const rr = Math.min(r, w / 2, h / 2);
  ctx.beginPath();
  ctx.moveTo(x + rr, y); ctx.lineTo(x + w - rr, y); ctx.quadraticCurveTo(x + w, y, x + w, y + rr);
  ctx.lineTo(x + w, y + h - rr); ctx.quadraticCurveTo(x + w, y + h, x + w - rr, y + h);
  ctx.lineTo(x + rr, y + h); ctx.quadraticCurveTo(x, y + h, x, y + h - rr);
  ctx.lineTo(x, y + rr); ctx.quadraticCurveTo(x, y, x + rr, y); ctx.closePath();
}
function wfTruncate(ctx, text, maxW) {
  let t = String(text || '');
  if (ctx.measureText(t).width <= maxW) return t;
  while (t.length > 1 && ctx.measureText(t + '…').width > maxW) t = t.slice(0, -1);
  return t + '…';
}
function wfWrapLines(ctx, text, maxW, maxLines) {
  const words = String(text || '').split(/\s+/).filter(Boolean);
  const lines = [];
  let cur = '';
  for (const w of words) {
    const test = cur ? cur + ' ' + w : w;
    if (ctx.measureText(test).width <= maxW) { cur = test; continue; }
    if (cur) lines.push(cur);
    cur = w;
    if (lines.length >= maxLines) break;
  }
  if (cur && lines.length < maxLines) lines.push(cur);
  return lines;
}
function drawWorkflowMesh(now = 0) {
  const canvas = wfState.canvas;
  const layout = wfState.layout;
  const wf = wfSelected();
  if (!canvas || !layout || !wf) return;
  const ctx = canvas.getContext('2d');
  const dpr = window.devicePixelRatio || 1;
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, layout.width, layout.height);
  const cText = wfCss('--text-on-card', '#F2F5FA');
  const cSec = wfCss('--text-secondary', '#8A9AB3');
  const cCardTop = wfCss('--card-top', '#182130');
  const cCardBot = wfCss('--card-bottom', '#121925');
  const cStroke = wfCss('--card-stroke', '#253246');
  const cAccent = wfCss('--accent-top', '#2E9BFF');
  const cDone = wfCss('--success-text', '#5AD38A');
  const cFail = wfCss('--error-text', '#FF6B6B');
  const cWarn = wfCss('--warning-text', '#FFC266');
  const stateColor = (st) => st === 'done' ? cDone : st === 'failed' ? cFail : st === 'running' ? cAccent : st === 'waiting' ? cWarn : cSec;
  const nodesById = new Map(wf.nodes.map((n) => [n.id, n]));
  ctx.lineWidth = 2;
  ctx.strokeStyle = cStroke;
  ctx.fillStyle = cStroke;
  for (const l of wf.links || []) {
    const a = layout.positions.get(l.from), b = layout.positions.get(l.to);
    if (!a || !b) continue;
    const na = nodesById.get(l.from), nb = nodesById.get(l.to);
    ctx.strokeStyle = (na && na.status === 'done') ? cDone : cStroke;
    ctx.fillStyle = ctx.strokeStyle;
    let sx, sy, ex, ey, cx, cy;
    if (a.row === b.row && b.col > a.col) {
      sx = a.x + a.w; sy = a.y + a.h / 2; ex = b.x - 3; ey = b.y + b.h / 2;
      cx = (sx + ex) / 2; cy = sy;
    } else if (b.row > a.row) {
      sx = a.x + a.w / 2; sy = a.y + a.h; ex = b.x + b.w / 2; ey = b.y - 3;
      cx = sx; cy = sy + (ey - sy) * 0.55;
    } else {
      sx = a.x + a.w / 2; sy = a.y; ex = b.x + b.w / 2; ey = b.y + b.h + 3;
      cx = sx + 18; cy = (sy + ey) / 2;
    }
    ctx.beginPath(); ctx.moveTo(sx, sy); ctx.quadraticCurveTo(cx, cy, ex, ey); ctx.stroke();
    const ang = Math.atan2(ey - cy, ex - cx);
    ctx.beginPath(); ctx.moveTo(ex + 2, ey);
    ctx.lineTo(ex - 9 * Math.cos(ang) + 5 * Math.sin(ang), ey - 9 * Math.sin(ang) - 5 * Math.cos(ang));
    ctx.lineTo(ex - 9 * Math.cos(ang) - 5 * Math.sin(ang), ey - 9 * Math.sin(ang) + 5 * Math.cos(ang));
    ctx.closePath(); ctx.fill();
  }
  for (const n of wf.nodes) {
    const p = layout.positions.get(n.id);
    if (!p) continue;
    const col = stateColor(n.status);
    const grad = ctx.createLinearGradient(0, p.y, 0, p.y + p.h);
    grad.addColorStop(0, cCardTop); grad.addColorStop(1, cCardBot);
    ctx.globalAlpha = n.enabled === false ? 0.45 : 1;
    wfRoundRect(ctx, p.x, p.y, p.w, p.h, 14);
    ctx.fillStyle = grad; ctx.fill();
    ctx.lineWidth = n.status === 'running' ? 2.6 : 1.6;
    ctx.strokeStyle = n.status === 'waiting' ? cStroke : col; ctx.stroke();
    ctx.beginPath(); ctx.arc(p.x + 14, p.y + 16, 4, 0, Math.PI * 2); ctx.fillStyle = col; ctx.fill();
    if (n.status === 'running') {
      const phase = ((now || Date.now()) % 1100) / 1100;
      const mx = p.x + p.w * phase;
      ctx.beginPath(); ctx.arc(mx, p.y + p.h - 4, 3.4, 0, Math.PI * 2); ctx.fillStyle = cAccent; ctx.fill();
      ctx.beginPath(); ctx.arc(mx, p.y + p.h - 4, 7 + 3 * Math.sin(phase * Math.PI), 0, Math.PI * 2);
      ctx.strokeStyle = cAccent; ctx.lineWidth = 1.2; ctx.stroke();
    }
    ctx.textBaseline = 'top';
    ctx.fillStyle = n.enabled === false ? cSec : cText;
    ctx.font = '600 12.5px "Segoe UI", system-ui, sans-serif';
    const lines = wfWrapLines(ctx, n.label, p.w - 24, 2);
    lines.forEach((line, i) => ctx.fillText(line, p.x + 10, p.y + 27 + i * 14.5));
    ctx.font = '11px "Segoe UI", system-ui, sans-serif';
    ctx.fillStyle = cSec;
    const detail = n.detail || (n.enabled === false ? 'Turned off' : 'Waiting');
    ctx.fillText(wfTruncate(ctx, detail, p.w - 20), p.x + 10, p.y + p.h - 20);
    ctx.globalAlpha = 1;
  }
}

function wfHasRunning() {
  const wf = wfSelected();
  return !!(wf && wf.nodes.some((n) => n.enabled !== false && n.status === 'running'));
}
function ensureWfAnimation() {
  if (!wfHasRunning()) { if (wfState.raf) { cancelAnimationFrame(wfState.raf); wfState.raf = null; } return; }
  if (wfState.raf) return;
  const tick = (t) => {
    if (currentView !== 'workflows') { wfState.raf = null; return; }
    drawWorkflowMesh(t);
    if (wfHasRunning()) wfState.raf = requestAnimationFrame(tick); else wfState.raf = null;
  };
  wfState.raf = requestAnimationFrame(tick);
}

async function refreshWorkflowLive() {
  if (currentView !== 'workflows' || mode === 'ABLITERATED') return;
  let r;
  try { r = await window.rook.workflowsGet(); } catch (e) { return; }
  if (!r || !r.ok || r.off) return;
  wfState.list = r.workflows || [];
  const wf = wfSelected();
  if (!wf || !wfState.layout) return;
  const key = wf.id + '|' + (wfState.layoutW || 840) + '|' + wf.nodes.map((n) => n.id).join(',');
  if (key !== wfState.layoutKey) {
    wfState.layoutKey = '';
    renderWorkflows();
    return;
  }
  drawWorkflowMesh();
  updateWfDetail();
  ensureWfAnimation();
}

function renderWorkflowBuilder() {
  const wf = wfState.edit;
  const box = el('div', 'card wf-builder'); box.id = 'wfBuilder';
  const nameLabel = el('label', 'wf-label', 'Workflow name'); nameLabel.htmlFor = 'wfName';
  box.appendChild(nameLabel);
  const name = document.createElement('input'); name.type = 'text'; name.id = 'wfName'; name.className = 'wf-input'; name.value = wf.name || '';
  name.oninput = () => { wf.name = name.value; };
  box.appendChild(name);
  const trow = el('div', 'wf-trigger-row');
  const tlabel = el('label', 'wf-label', 'Trigger'); tlabel.htmlFor = 'wfTrigger';
  trow.appendChild(tlabel);
  const tsel = document.createElement('select'); tsel.id = 'wfTrigger'; tsel.className = 'wf-input';
  for (const [v, lab] of [['daily', 'Daily at a time'], ['hours', 'Every N hours'], ['open', 'On open'], ['manual', 'Manual']]) {
    const o = document.createElement('option'); o.value = v; o.textContent = lab; if ((wf.trigger && wf.trigger.type) === v) o.selected = true; tsel.appendChild(o);
  }
  tsel.onchange = () => { wf.trigger = wf.trigger || {}; wf.trigger.type = tsel.value; renderWorkflows(); };
  trow.appendChild(tsel);
  if (wf.trigger && wf.trigger.type === 'daily') {
    const ti = document.createElement('input'); ti.type = 'time'; ti.id = 'wfTime'; ti.className = 'wf-input wf-small-input'; ti.value = wf.trigger.time || '09:00';
    ti.oninput = () => { wf.trigger.time = ti.value; };
    trow.appendChild(ti);
  }
  if (wf.trigger && wf.trigger.type === 'hours') {
    const hi = document.createElement('input'); hi.type = 'number'; hi.min = '1'; hi.max = '24'; hi.id = 'wfHours'; hi.className = 'wf-input wf-small-input'; hi.value = String(wf.trigger.hours || 4);
    hi.oninput = () => { wf.trigger.hours = Math.max(1, Math.min(24, Number(hi.value) || 4)); };
    trow.appendChild(hi);
  }
  box.appendChild(trow);
  box.appendChild(el('label', 'wf-label', 'Steps (reorder with Up / Down, turn off or remove)'));
  wf.nodes.forEach((n, idx) => {
    const row = el('div', 'wf-step'); row.dataset.nodeId = n.id;
    const head = el('div', 'wf-step-head');
    head.appendChild(el('span', 'wf-step-num', String(idx + 1)));
    const en = document.createElement('input'); en.type = 'checkbox'; en.checked = n.enabled !== false; en.className = 'wf-step-enabled'; en.title = 'Step on';
    en.onchange = () => { n.enabled = en.checked; };
    head.appendChild(en);
    const tsel2 = document.createElement('select'); tsel2.className = 'wf-input wf-step-type';
    for (const t of WF_TYPES) { const o = document.createElement('option'); o.value = t; o.textContent = WF_TYPE_LABELS[t]; if (n.type === t) o.selected = true; tsel2.appendChild(o); }
    tsel2.onchange = () => { n.type = tsel2.value; if (!n.label) n.label = WF_TYPE_LABELS[n.type]; };
    head.appendChild(tsel2);
    const up = el('button', 'mini-btn', 'Up'); up.type = 'button'; up.dataset.action = 'wf-up'; up.dataset.id = n.id; up.disabled = idx === 0;
    up.onclick = () => { if (idx > 0) { const t = wf.nodes[idx - 1]; wf.nodes[idx - 1] = wf.nodes[idx]; wf.nodes[idx] = t; renderWorkflows(); } };
    head.appendChild(up);
    const down = el('button', 'mini-btn', 'Down'); down.type = 'button'; down.dataset.action = 'wf-down'; down.dataset.id = n.id; down.disabled = idx === wf.nodes.length - 1;
    down.onclick = () => { if (idx < wf.nodes.length - 1) { const t = wf.nodes[idx + 1]; wf.nodes[idx + 1] = wf.nodes[idx]; wf.nodes[idx] = t; renderWorkflows(); } };
    head.appendChild(down);
    const rem = el('button', 'mini-btn', 'Remove'); rem.type = 'button'; rem.dataset.action = 'wf-remove'; rem.dataset.id = n.id; rem.disabled = wf.nodes.length <= 1;
    rem.onclick = () => { if (wf.nodes.length > 1) { wf.nodes.splice(idx, 1); renderWorkflows(); } };
    head.appendChild(rem);
    row.appendChild(head);
    const lab = document.createElement('input'); lab.type = 'text'; lab.className = 'wf-input wf-step-label'; lab.placeholder = 'Short label'; lab.value = n.label || '';
    lab.oninput = () => { n.label = lab.value; };
    row.appendChild(lab);
    const ins = document.createElement('textarea'); ins.className = 'wf-input wf-step-instruction'; ins.rows = 2; ins.placeholder = 'Short instruction for this step'; ins.value = n.instruction || '';
    ins.oninput = () => { n.instruction = ins.value; };
    row.appendChild(ins);
    box.appendChild(row);
  });
  const addRow = el('div', 'wf-add-row');
  const addSel = document.createElement('select'); addSel.id = 'wfAddType'; addSel.className = 'wf-input';
  for (const t of WF_TYPES) { const o = document.createElement('option'); o.value = t; o.textContent = WF_TYPE_LABELS[t]; addSel.appendChild(o); }
  addRow.appendChild(addSel);
  const addBtn = el('button', 'mini-btn', 'Add step'); addBtn.type = 'button'; addBtn.id = 'wfAddStep';
  addBtn.onclick = () => {
    const type = addSel.value;
    let n = wf.nodes.length + 1;
    let id = 'step_' + n;
    while (wf.nodes.some((x) => x.id === id)) { n++; id = 'step_' + n; }
    wf.nodes.push({ id, type, label: WF_TYPE_LABELS[type] || 'Step', instruction: '', enabled: true, status: 'waiting', detail: '', lastMs: 0, stepIndex: -1 });
    renderWorkflows();
  };
  addRow.appendChild(addBtn);
  box.appendChild(addRow);
  const actions = el('div', 'card-actions');
  const save = el('button', 'primary-btn', 'Save workflow'); save.type = 'button'; save.id = 'wfSave';
  save.onclick = async () => {
    const clean = wfClone(wf);
    clean.name = String(clean.name || '').trim() || 'New workflow';
    clean.nodes = (clean.nodes || []).map((n) => ({ ...n, label: String(n.label || '').trim() || (WF_TYPE_LABELS[n.type] || 'Step'), instruction: String(n.instruction || '').trim() }));
    clean.links = clean.nodes.slice(1).map((n, i) => ({ from: clean.nodes[i].id, to: n.id }));
    if (!clean.id) clean.id = 'wf-' + Date.now();
    const res = await window.rook.workflowSave(clean);
    if (!res || !res.ok) { toast((res && res.error) || 'Could not save the workflow.'); return; }
    wfState.edit = null;
    wfState.selectedId = res.workflow ? res.workflow.id : clean.id;
    wfState.layoutKey = '';
    wfState.detailId = '';
    toast('Workflow saved: ' + (res.workflow ? res.workflow.name : clean.name));
    renderWorkflows();
  };
  actions.appendChild(save);
  const cancel = el('button', 'mini-btn', 'Cancel'); cancel.type = 'button'; cancel.id = 'wfCancel';
  cancel.onclick = () => { wfState.edit = null; renderWorkflows(); };
  actions.appendChild(cancel);
  box.appendChild(actions);
  return box;
}

let webhookReveal = null;

async function renderTriggers() {
  const body = $('triggersBody');
  body.innerHTML = '';
  body.appendChild(el('div', 'page-lead', 'Start a run without typing. A GitHub event or a private webhook link can start any saved instruction or any workflow. Rook checks while it is open.'));
  const r = await window.rook.triggersList();
  if (r.incognito) {
    body.appendChild(el('div', 'card', 'Abliterated mode is on. Triggers are off: nothing is read or written. Switch to Normal to see triggers.'));
    return;
  }
  const workflows = r.workflows || [];
  const targetsBox = (prefix) => {
    const id = (n) => prefix + n;
    const wrap = el('div', 'trg-fields');
    const tLabel = el('label', 'trg-label', 'What should Rook do?');
    const tSel = el('select', 'wf-input');
    tSel.id = id('Target');
    for (const [v, t] of [['instruction', 'Saved instruction'], ['workflow', 'Workflow']]) {
      const o = document.createElement('option'); o.value = v; o.textContent = t; tSel.appendChild(o);
    }
    const ins = document.createElement('textarea');
    ins.id = id('Instruction'); ins.className = 'wf-input trg-textarea'; ins.rows = 2;
    ins.placeholder = 'For example: read the issue and tell me what to fix first';
    if (mode === 'ABLITERATED') ins.disabled = true;
    const wfSel = el('select', 'wf-input'); wfSel.id = id('Workflow');
    if (!workflows.length) { const o = document.createElement('option'); o.value = ''; o.textContent = 'No workflows saved'; wfSel.appendChild(o); }
    for (const w of workflows) { const o = document.createElement('option'); o.value = w.id; o.textContent = w.name || w.id; wfSel.appendChild(o); }
    const sync = () => {
      const isWf = tSel.value === 'workflow';
      ins.classList.toggle('hidden', isWf);
      wfSel.classList.toggle('hidden', !isWf);
    };
    tSel.onchange = sync;
    wrap.appendChild(tLabel); wrap.appendChild(tSel);
    wrap.appendChild(ins); wrap.appendChild(wfSel);
    sync();
    return { wrap, tSel, ins, wfSel };
  };
  const readTarget = (t) => ({ targetType: t.tSel.value === 'workflow' ? 'workflow' : 'instruction', instruction: t.ins.value.trim(), workflowId: t.wfSel.value });

  const ghCard = el('div', 'card');
  ghCard.appendChild(el('h3', null, 'GitHub trigger'));
  if (!r.githubSignedIn) ghCard.appendChild(el('div', 'muted', 'GitHub is not connected. Sign in with GitHub in Settings first.'));
  const repoLabel = el('label', 'trg-label', 'Repository');
  const repoRow = el('div', 'trg-row');
  const repoIn = document.createElement('input');
  repoIn.id = 'trgRepo'; repoIn.className = 'wf-input'; repoIn.placeholder = 'owner/repo'; repoIn.spellcheck = false;
  const repoPick = el('select', 'wf-input'); repoPick.id = 'trgRepoPick';
  const p0 = document.createElement('option'); p0.value = ''; p0.textContent = 'Pick from your GitHub repositories'; repoPick.appendChild(p0);
  repoPick.onchange = () => { if (repoPick.value) repoIn.value = repoPick.value; };
  repoRow.appendChild(repoIn); repoRow.appendChild(repoPick);
  ghCard.appendChild(repoLabel); ghCard.appendChild(repoRow);
  if (r.githubSignedIn) {
    window.rook.triggersGithubRepos().then((rr) => {
      if (!rr || !rr.ok) return;
      for (const x of rr.repos || []) { const o = document.createElement('option'); o.value = x.fullName; o.textContent = x.fullName + (x.private ? ' (private)' : ''); repoPick.appendChild(o); }
    }).catch(() => {});
  }
  const evLabel = el('label', 'trg-label', 'Event');
  const evSel = el('select', 'wf-input'); evSel.id = 'trgEvent';
  for (const [v, t] of [['issue_opened', 'Issue opened'], ['pr_opened', 'Pull request opened'], ['push', 'Commit lands on a branch']]) { const o = document.createElement('option'); o.value = v; o.textContent = t; evSel.appendChild(o); }
  const brLabel = el('label', 'trg-label', 'Branch (commit events only)');
  const brIn = document.createElement('input'); brIn.id = 'trgBranch'; brIn.className = 'wf-input'; brIn.value = 'main'; brIn.spellcheck = false;
  const showBranch = () => { brLabel.classList.toggle('hidden', evSel.value !== 'push'); brIn.classList.toggle('hidden', evSel.value !== 'push'); };
  evSel.onchange = showBranch; showBranch();
  const nameLabel = el('label', 'trg-label', 'Trigger name (optional)');
  const nameIn = document.createElement('input'); nameIn.id = 'trgName'; nameIn.className = 'wf-input'; nameIn.placeholder = 'For example: Triage new issues'; nameIn.spellcheck = false;
  const target = targetsBox('trg');
  ghCard.appendChild(evLabel); ghCard.appendChild(evSel); ghCard.appendChild(brLabel); ghCard.appendChild(brIn);
  ghCard.appendChild(target.wrap); ghCard.appendChild(nameLabel); ghCard.appendChild(nameIn);
  const ghActions = el('div', 'card-actions');
  const ghSave = el('button', 'primary-btn', 'Save GitHub trigger');
  ghSave.onclick = async () => {
    const res = await window.rook.triggersSave({ kind: 'github', repo: repoIn.value.trim(), event: evSel.value, branch: brIn.value.trim(), name: nameIn.value.trim(), ...readTarget(target) });
    if (!res || !res.ok) { toast((res && res.error) || 'Could not save the trigger.'); return; }
    toast('GitHub trigger saved.');
    await renderTriggers();
  };
  ghActions.appendChild(ghSave);
  ghCard.appendChild(ghActions);
  body.appendChild(ghCard);

  const whCard = el('div', 'card');
  whCard.appendChild(el('h3', null, 'Webhook trigger'));
  whCard.appendChild(el('div', 'muted', 'Any service that calls your private link starts the run and passes in the text it posted. Keep the link private.'));
  if (webhookReveal) {
    const rev = webhookReveal; webhookReveal = null;
    const box = el('div', 'trg-reveal');
    box.appendChild(el('div', 'trg-label', 'Private link (shown once):'));
    box.appendChild(el('pre', 'path', rev.link || ''));
    box.appendChild(el('div', 'trg-label', 'Token:'));
    box.appendChild(el('pre', 'path', rev.token || ''));
    const cp = el('button', 'mini-btn', 'Copy link');
    cp.onclick = async () => { try { await navigator.clipboard.writeText(rev.link || ''); toast('Link copied.'); } catch (e) { await window.rook.copy(rev.link || ''); toast('Link copied.'); } };
    box.appendChild(cp);
    whCard.appendChild(box);
  }
  if (r.webhook && r.webhook.enabled) {
    whCard.appendChild(el('div', 'status-ok', 'Webhook is on. The private link is hidden. Make a new link to see one again.'));
    const row = el('div', 'card-actions');
    const rot = el('button', 'mini-btn', 'New link');
    rot.onclick = async () => {
      const res = await window.rook.triggersWebhookRotate();
      if (!res || !res.ok) { toast((res && res.error) || 'Could not make a new link.'); return; }
      webhookReveal = res; toast('New private link made. The old link stops working.'); await renderTriggers();
    };
    const off = el('button', 'mini-btn', 'Turn off');
    off.onclick = async () => { const res = await window.rook.triggersWebhookOff(); if (res && !res.ok) { toast(res.error || 'Could not turn it off.'); return; } toast('Webhook turned off.'); await renderTriggers(); };
    row.appendChild(rot); row.appendChild(off);
    whCard.appendChild(row);
  } else {
    whCard.appendChild(el('div', 'muted', r.webhook && r.webhook.hasToken ? 'Webhook is off. Turn it back on with the current link, or make a new link.' : 'Webhook is off. Choose what Rook should do, then create a private link.'));
    const target2 = targetsBox('wh');
    whCard.appendChild(target2.wrap);
    const row = el('div', 'card-actions');
    const create = el('button', 'primary-btn', r.webhook && r.webhook.hasToken ? 'Turn on webhook' : 'Create private link');
    create.onclick = async () => {
      const res = await window.rook.triggersWebhookCreate({ ...readTarget(target2), workflows });
      if (!res || !res.ok) { toast((res && res.error) || 'Could not create the webhook.'); return; }
      if (res.link) { webhookReveal = res; toast('Private link created. Copy it now: it is shown once.'); }
      else toast('Webhook is on.');
      await renderTriggers();
    };
    row.appendChild(create);
    if (r.webhook && r.webhook.hasToken) {
      const rot = el('button', 'mini-btn', 'Make new link');
      rot.onclick = async () => {
        const res = await window.rook.triggersWebhookCreate({ ...readTarget(target2), workflows });
        if (!res || !res.ok) { toast((res && res.error) || 'Could not make a new link.'); return; }
        const rot2 = await window.rook.triggersWebhookRotate();
        if (!rot2 || !rot2.ok) { toast((rot2 && rot2.error) || 'Could not make a new link.'); return; }
        webhookReveal = rot2; toast('New private link made.'); await renderTriggers();
      };
      row.appendChild(rot);
    }
    whCard.appendChild(row);
  }
  body.appendChild(whCard);

  const listCard = el('div', 'card');
  listCard.appendChild(el('h3', null, `Saved triggers (${(r.triggers || []).length})`));
  const pollRow = el('div', 'card-actions');
  const check = el('button', 'mini-btn', 'Check now');
  check.onclick = async () => {
    const res = await window.rook.triggersPollNow();
    if (res && res.errors && res.errors.length) toast(res.errors[0]);
    else if (res && res.error) toast(res.error);
    else toast('Checked for new trigger events.');
    await renderTriggers();
  };
  pollRow.appendChild(check);
  listCard.appendChild(pollRow);
  const trgs = r.triggers || [];
  if (!trgs.length) listCard.appendChild(el('div', 'empty', 'No triggers yet. Add a GitHub trigger or create a webhook link above.'));
  for (const t of trgs) {
    const c = el('div', 'trg-item');
    c.appendChild(el('div', 'trg-name', `${t.enabled ? 'ON' : 'OFF'} · ${t.name || t.id}`));
    const what = t.kind === 'github' ? `${t.repoFull} · ${t.event === 'push' ? 'commit on ' + (t.branch || 'main') : (t.event === 'pr_opened' ? 'pull request opened' : 'issue opened')}` : 'Webhook private link';
    c.appendChild(el('div', 'muted', what));
    c.appendChild(el('div', 'muted', t.targetType === 'workflow' ? 'Starts workflow: ' + (t.workflowId || '') : 'Starts instruction: ' + (t.instruction || '')));
    const row = el('div', 'card-actions');
    const tg = el('button', 'mini-btn', t.enabled ? 'Turn off' : 'Turn on');
    tg.onclick = async () => { const res = await window.rook.triggersToggle(t.id, !t.enabled); if (res && !res.ok) { toast(res.error || 'Could not change the trigger.'); return; } await renderTriggers(); };
    const del = el('button', 'mini-btn', 'Delete');
    del.onclick = async () => { const res = await window.rook.triggersDelete(t.id); if (res && !res.ok) { toast(res.error || 'Could not delete the trigger.'); return; } toast('Trigger deleted.'); await renderTriggers(); };
    row.appendChild(tg); row.appendChild(del);
    c.appendChild(row);
    listCard.appendChild(c);
  }
  body.appendChild(listCard);

  const evCard = el('div', 'card');
  const evs = r.events || [];
  evCard.appendChild(el('h3', null, `Recent trigger events (${evs.length})`));
  if (!evs.length) evCard.appendChild(el('div', 'empty', 'No trigger events yet. Times show only when a real event fires.'));
  for (const e of evs.slice(0, 8)) {
    const c = el('div', 'trg-item');
    c.appendChild(el('div', 'trg-name', `${e.ok ? 'Done' : 'Failed'} · ${fmtDate(e.at)}`));
    c.appendChild(el('div', null, `${e.triggerName || 'Trigger'}: ${e.summary || ''}`));
    c.appendChild(el('div', 'muted', 'Started: ' + (e.started || '')));
    c.appendChild(el('div', e.ok ? 'muted' : 'status-bad', 'Result: ' + (e.result || '')));
    evCard.appendChild(c);
  }
  body.appendChild(evCard);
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

  // Typed city for location-aware answers (piece 31). No GPS on desktop.
  let locCity = '';
  try { const loc = await window.rook.locationGet(); locCity = (loc && loc.city) || ''; } catch (e) { locCity = ''; }
  const locCard = el('div', 'card');
  locCard.appendChild(el('h3', null, 'Location'));
  locCard.appendChild(el('p', 'muted', 'Type your city for near-me answers. Rook desktop has no GPS. Example: Parma, Ohio. Rook never puts exact coordinates on a shared page.'));
  const cityInput = document.createElement('input');
  cityInput.type = 'text';
  cityInput.id = 'locationCity';
  cityInput.placeholder = 'City, region';
  cityInput.value = locCity;
  cityInput.style.width = '100%';
  cityInput.style.marginBottom = '8px';
  locCard.appendChild(cityInput);
  const citySave = el('button', 'mini-btn', 'Save city');
  citySave.type = 'button';
  citySave.onclick = async () => {
    const r = await window.rook.locationSet(cityInput.value || '');
    if (r && r.ok) { cityInput.value = r.city || ''; toast(r.city ? `Location set to ${r.city}.` : 'Location cleared.'); }
    else toast('Could not save the city.');
  };
  locCard.appendChild(citySave);
  body.appendChild(locCard);

  // Rook's own email address (piece 33). Abliterated shows only off.
  let emailInfo = { off: mode === 'ABLITERATED', address: '', line: 'Email: off' };
  try { emailInfo = await window.rook.emailGet(); } catch (e) { /* card stays plain */ }
  const emailCard = el('div', 'card');
  emailCard.appendChild(el('h3', null, 'My email'));
  if (mode === 'ABLITERATED' || emailInfo.off) {
    emailCard.appendChild(el('p', 'muted', 'Email: off'));
  } else if (emailInfo.address) {
    const addr = el('p', 'sync-status', emailInfo.address);
    addr.id = 'myEmailAddress';
    emailCard.appendChild(addr);
    const copyBtn = el('button', 'mini-btn', 'Copy');
    copyBtn.id = 'copyEmailBtn';
    copyBtn.type = 'button';
    copyBtn.onclick = async () => {
      try { await window.rook.copy(emailInfo.address); toast('Email address copied.'); } catch (e) { toast('Could not copy the address.'); }
    };
    emailCard.appendChild(copyBtn);
  } else {
    emailCard.appendChild(el('p', 'muted', emailInfo.line || 'Email is not available right now.'));
  }
  body.appendChild(emailCard);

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

  // Piece 28: tray and start with Windows.
  const appSet = (await window.rook.appSettingsGet()) || { platform: '', startWithWindows: false, trayActive: false };
  const trayCard = el('div', 'card');
  trayCard.appendChild(el('h3', null, 'Background running and Start with Windows'));
  trayCard.appendChild(el('p', 'muted', appSet.trayActive ? 'Rook stays in the system tray when you close the window. The daily Local Reach Workshop run keeps going while Rook is in the tray.' : 'Tray is not active on this build. Keep the window open for the daily run.'));
  const swRow = el('label', 'switch-row'); swRow.htmlFor = 'startWithWindowsSwitch';
  const sw = document.createElement('input'); sw.type = 'checkbox'; sw.id = 'startWithWindowsSwitch'; sw.checked = !!appSet.startWithWindows;
  if (appSet.platform !== 'win32') sw.disabled = true;
  sw.onchange = async () => {
    sw.disabled = true;
    const r = await window.rook.startWithWindowsSet(sw.checked);
    if (!r || !r.ok) { toast((r && r.error) || 'Could not change Start with Windows.'); sw.checked = !!appSet.startWithWindows; }
    else toast(r.startWithWindows ? 'Rook will start with Windows in the tray.' : 'Rook will not start with Windows.');
    sw.disabled = false;
  };
  swRow.appendChild(sw);
  swRow.appendChild(el('span', null, 'Start with Windows (Rook starts hidden in the tray, so the daily run can happen without opening Rook)'));
  trayCard.appendChild(swRow);
  if (appSet.platform !== 'win32') trayCard.appendChild(el('div', 'muted', 'This switch works on Windows. On this test machine it is off.'));
  body.appendChild(trayCard);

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

// =====================================================================================
// Piece 34: per-bot Library view
// =====================================================================================
function libBadge(kind) {
  return ({ file: 'FILE', page: 'PAGE', image: 'IMAGE', link: 'LINK', result: 'RESULT' })[kind] || 'FILE';
}

function libDate(at) {
  try {
    const d = new Date(at);
    const p = (n) => String(n).padStart(2, '0');
    const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
    return `${months[d.getMonth()]} ${d.getDate()}, ${p(d.getHours())}:${p(d.getMinutes())}`;
  } catch (e) { return ''; }
}

function libCard(item, botName, compact) {
  const card = el('div', 'lib-card' + (compact ? ' pinned' : ''));
  const head = el('div', 'lib-card-head');
  head.appendChild(el('span', 'lib-badge', libBadge(item.kind)));
  head.appendChild(el('span', 'lib-title', item.title));
  card.appendChild(head);
  card.appendChild(el('div', 'lib-meta', `${({ file: 'File', page: 'Page', image: 'Image', link: 'Link', result: 'Result' })[item.kind] || 'File'} · ${botName} · ${libDate(item.createdAt)}`));
  let fact = '';
  try { fact = window.rook.libraryFact(item) || ''; } catch (e) { fact = item.preview || ''; }
  if (fact) card.appendChild(el('div', 'lib-fact', fact));
  const actions = el('div', 'lib-actions');
  const pin = el('button', 'mini-btn', item.pinned ? 'Unpin' : 'Pin');
  pin.onclick = async (ev) => {
    if (ev) ev.stopPropagation();
    const res = await window.rook.libraryPin(item.id, !item.pinned);
    if (!res || !res.ok) { toast((res && res.error) || 'Could not update the pin.'); return; }
    toast(item.pinned ? 'Unpinned.' : 'Pinned.');
    await renderLibrary();
  };
  actions.appendChild(pin);
  const rename = el('button', 'mini-btn', 'Rename');
  rename.onclick = (ev) => {
    if (ev) ev.stopPropagation();
    if (card.querySelector('.lib-rename')) return;
    const box = el('div', 'lib-rename');
    const inp = el('input');
    inp.type = 'text';
    inp.value = item.title;
    inp.spellcheck = false;
    const save = el('button', 'mini-btn', 'Save');
    const cancel = el('button', 'mini-btn', 'Cancel');
    save.onclick = async (e2) => {
      if (e2) e2.stopPropagation();
      const res = await window.rook.libraryRename(item.id, inp.value);
      if (!res || !res.ok) { toast((res && res.error) || 'Could not rename the item.'); return; }
      toast('Renamed.');
      await renderLibrary();
    };
    cancel.onclick = (e2) => { if (e2) e2.stopPropagation(); box.remove(); };
    box.appendChild(inp);
    box.appendChild(save);
    box.appendChild(cancel);
    card.appendChild(box);
    inp.focus();
  };
  actions.appendChild(rename);
  const del = el('button', 'mini-btn', 'Delete');
  del.onclick = async (ev) => {
    if (ev) ev.stopPropagation();
    const note = item.kind === 'page'
      ? `Delete "${item.title}" from the Library? The public page stays online unless you remove it from Shared pages.`
      : `Delete "${item.title}" from this bot's Library?`;
    if (!window.confirm(note)) return;
    const res = await window.rook.libraryDelete(item.id);
    if (!res || !res.ok) { toast((res && res.error) || 'Could not delete the item.'); return; }
    toast('Deleted from the Library.');
    await renderLibrary();
  };
  actions.appendChild(del);
  card.appendChild(actions);
  card.onclick = () => {
    if (item.kind === 'page' || item.kind === 'link') {
      if (item.ref) window.rook.openUrl(item.ref);
    } else if (item.kind === 'result') {
      showView('chat');
      toast('Saved result: ' + item.title);
    } else if (item.ref) {
      toast(item.ref);
    }
  };
  return card;
}

async function renderLibrary() {
  const body = $('libraryBody');
  if (!body) return;
  body.innerHTML = '';
  body.appendChild(el('div', 'page-lead', "Every bot's Library in one place: files, images, pages, links and saved results it made or was given. Pick a bot below to see only its private items."));
  const r = await window.rook.libraryGet();
  if (mode === 'ABLITERATED' || (r && r.incognito)) {
    body.appendChild(el('div', 'card', 'Library is off in Abliterated mode. Nothing is recorded and nothing is listed.'));
    return;
  }
  const bots = (r && r.bots) || [];
  const items = (r && r.items) || [];
  const botName = (id) => { const b = bots.find((x) => Number(x.id) === Number(id)); return b ? b.name : 'Rook'; };
  const scoped = items.filter((it) => !libState.botId || Number(it.botId) === Number(libState.botId));

  // Bot filter
  const botRow = el('div', 'lib-chips');
  const allChip = el('button', 'lib-chip' + (libState.botId === 0 ? ' active' : ''), 'All bots');
  allChip.onclick = () => { libState.botId = 0; renderLibrary(); };
  botRow.appendChild(allChip);
  for (const b of bots) {
    const chip = el('button', 'lib-chip' + (Number(libState.botId) === Number(b.id) ? ' active' : ''), b.name);
    chip.onclick = () => { libState.botId = Number(b.id); renderLibrary(); };
    botRow.appendChild(chip);
  }
  body.appendChild(botRow);

  // Search by title or bot name
  const searchRow = el('div', 'lib-toolbar');
  const inp = el('input', 'lib-search');
  inp.type = 'text';
  inp.placeholder = 'Search title or bot name';
  inp.value = libState.query || '';
  inp.spellcheck = false;
  const searchBtn = el('button', 'mini-btn', 'Search');
  searchBtn.onclick = () => { libState.query = inp.value.trim(); renderLibrary(); };
  const clearBtn = el('button', 'mini-btn', 'Clear');
  clearBtn.onclick = () => { libState.query = ''; inp.value = ''; renderLibrary(); };
  searchRow.appendChild(inp);
  searchRow.appendChild(searchBtn);
  searchRow.appendChild(clearBtn);
  body.appendChild(searchRow);

  // Type filters with counts
  const counts = window.rook.libraryCounts(scoped);
  const typeRow = el('div', 'lib-chips');
  for (const [k, labelText] of [['all', 'All'], ['file', 'Files'], ['page', 'Pages'], ['image', 'Images'], ['link', 'Links'], ['result', 'Results']]) {
    const chip = el('button', 'lib-chip' + (libState.kind === k ? ' active' : ''), `${labelText} ${counts[k] || 0}`);
    chip.onclick = () => { libState.kind = k; renderLibrary(); };
    typeRow.appendChild(chip);
  }
  body.appendChild(typeRow);

  const scopeName = libState.botId ? botName(libState.botId) : 'All bots';
  body.appendChild(el('div', 'lib-count', `${scopeName}: ${scoped.length} item(s)`));

  const filtered = window.rook.libraryFilter(scoped, libState.kind, libState.query, bots);
  if (!filtered.length) {
    const empty = scoped.length === 0
      ? (libState.botId ? `${scopeName}'s Library is empty.` : 'No Library items yet. Files, images, pages and results appear here after sync.')
      : (libState.query ? `No items match "${libState.query}".` : 'No items match this type filter.');
    body.appendChild(el('div', 'card', empty));
    return;
  }

  const pinned = window.rook.libraryPinned(filtered);
  if (pinned.length) {
    body.appendChild(el('h3', 'lib-heading', 'Pinned'));
    const row = el('div', 'lib-pin-row');
    for (const item of pinned) row.appendChild(libCard(item, botName(item.botId), true));
    body.appendChild(row);
  }
  const now = Date.now();
  for (const [groupName, rows] of window.rook.libraryGrouped(window.rook.libraryUnpinned(filtered), now)) {
    body.appendChild(el('h3', 'lib-heading', groupName));
    for (const item of rows) body.appendChild(libCard(item, botName(item.botId), false));
  }
}
