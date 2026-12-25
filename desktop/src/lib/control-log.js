'use strict';
// Laptop control activity log: JSON Lines on disk, last 200 lines kept.
// Reader skips damaged lines; writer trims atomically.

const fs = require('node:fs');
const path = require('node:path');

const LOG_LIMIT = 200;

function readActivity(file, limit = LOG_LIMIT) {
  let text = '';
  try { text = fs.readFileSync(file, 'utf8'); } catch (e) { return []; }
  const out = [];
  for (const line of String(text).split(/\r?\n/)) {
    if (!line.trim()) continue;
    try {
      const o = JSON.parse(line);
      if (o && typeof o === 'object' && !Array.isArray(o)) out.push(o);
    } catch (e) { /* skip a damaged line */ }
  }
  const n = Math.max(1, Number(limit) || LOG_LIMIT);
  return out.slice(-n);
}

function writeActivity(file, entries, limit = LOG_LIMIT) {
  const n = Math.max(1, Number(limit) || LOG_LIMIT);
  const list = (Array.isArray(entries) ? entries : []).slice(-n);
  const lines = list.map((e) => JSON.stringify(e));
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const tmp = file + '.tmp';
  fs.writeFileSync(tmp, lines.length ? lines.join('\n') + '\n' : '', 'utf8');
  fs.renameSync(tmp, file);
  return list;
}

function appendActivity(file, entry, limit = LOG_LIMIT) {
  const cur = readActivity(file, limit);
  cur.push(entry);
  return writeActivity(file, cur, limit);
}

module.exports = { LOG_LIMIT, readActivity, writeActivity, appendActivity };
