'use strict';
// "What's new" after an update (piece 26). Notes are bundled with the app, so the card
// works with no network. It is shown once per version, Normal mode only.

const fs = require('node:fs');
const path = require('node:path');

const NOTES = {
  '0.12.0': [
    'Workflows tab: build and edit workflows from plain steps, with daily, every-N-hours, on-open or manual triggers. First money loop is the default and editable the same way.',
    'Visual mesh view: rounded nodes, curved links with arrows, live waiting/running/done/failed/skipped states, tap a node for its detail card and step link.',
    'Tray mode: closing the window hides Rook to the tray and the daily Local Reach Workshop run keeps going. New Start with Windows switch in Settings starts Rook hidden in the tray.',
    'Leads with no public email now carry the real contact route (contact form URL or listed phone) into the draft and approval card. Never invented.',
  ],
  '0.11.0': [
    'Local Reach Workshop tab: separate memory, plain money view (earned, pending, leads, demos, drafts), daily auto-start with Run now, and workflow steps stored as nodes and links.',
    'Real Tavily web search, Stripe payment links and refunds with an approval card first, and AgentMail inbox, drafts and approval-gated sends.',
    'Four baked keys (Stripe, AgentMail, Tavily) and masked error text. Abliterated mode turns Stripe, mail and Local Reach Workshop off.',
    'Model fallback from 0.10.1 still carries a run through when a provider fails.',
  ],
  '0.10.1': [
    'If a model does not answer, Rook retries once, then switches to another model (Gemini, then NVIDIA, then Kitani) and keeps going.',
    'Steps now show in plain words, with the model\'s own short thinking above them and a short result line after.',
    'Tap Details on a step to see the technical text for debugging. It stays closed by default.',
    'Rook checks for updates when you open the window or come back to it, and never during a job or a download.',
    'This What\'s new card shows once after an update.',
  ],
  '0.10.0': [
    'Timers and reminders on Windows: set one-shot or repeating timers in chat.',
    'New Timers tab with Pause, Resume, Test now and Delete.',
    'Rook shows a Windows notification when a timer fires.',
  ],
};

const DEFAULT_NOTES = ['Small fixes and improvements.'];

function notesFor(version) {
  const v = String(version || '').trim();
  const list = NOTES[v];
  return Array.isArray(list) && list.length ? list.slice() : DEFAULT_NOTES.slice();
}

/**
 * Show once per version, only in Normal mode. A blank seen version means a fresh install
 * or an upgrade from a build that did not save it, so the card shows once on that first
 * start too and then not again for the same version.
 */
function shouldShow(seenVersion, currentVersion, mode) {
  const seen = String(seenVersion || '').trim();
  const cur = String(currentVersion || '').trim();
  if (!cur) return false;
  if (seen === cur) return false;
  if (String(mode || '').toUpperCase() === 'ABLITERATED') return false;
  return true;
}

function card(seenVersion, currentVersion, mode) {
  const cur = String(currentVersion || '').trim();
  const show = shouldShow(seenVersion, cur, mode);
  return {
    show,
    version: cur,
    title: `What's new in Rook ${cur}`,
    notes: show ? notesFor(cur) : [],
  };
}

function readSeen(file) {
  try {
    const o = JSON.parse(fs.readFileSync(file, 'utf8'));
    return o && typeof o.version === 'string' ? o.version : '';
  } catch (e) {
    return '';
  }
}

function writeSeen(file, version) {
  try {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, JSON.stringify({ version: String(version || '') }) + '\n', 'utf8');
  } catch (e) {
    // The card still works for this run.
  }
}

module.exports = { NOTES, DEFAULT_NOTES, notesFor, shouldShow, card, readSeen, writeSeen };
