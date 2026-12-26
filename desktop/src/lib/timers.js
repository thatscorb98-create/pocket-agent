'use strict';
// Alarm / timer / reminder rules and service for Rook desktop (piece 25).
// Pure rules are unit tested without Electron. main.js wires the real setTimeout
// scheduler and an Electron Notification for delivery.

const DAYS = ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday'];
const DAY_ALIASES = {
  sun: 0, sunday: 0,
  mon: 1, monday: 1,
  tue: 2, tues: 2, tuesday: 2,
  wed: 3, weds: 3, wednesday: 3,
  thu: 4, thur: 4, thurs: 4, thursday: 4,
  fri: 5, friday: 5,
  sat: 6, saturday: 6,
};

const ABL_REFUSAL = 'Not saved: Abliterated mode never sets timers.';
const ABL_OFF = 'Abliterated mode: timers are off. Nothing was changed.';

function pad(n) { return String(n).padStart(2, '0'); }

/** ISO day of week: 1 = Monday ... 7 = Sunday. */
function isoDay(date) {
  const d = date.getDay();
  return d === 0 ? 7 : d;
}

function parseTimeToken(raw) {
  const m = /^(\d{1,2})(?::(\d{2}))?\s*(am|pm)?$/.exec(String(raw || '').trim());
  if (!m) return null;
  let hour = Number(m[1]);
  const minute = m[2] === undefined ? 0 : Number(m[2]);
  const mer = m[3];
  if (minute < 0 || minute > 59) return null;
  if (mer) {
    if (hour < 1 || hour > 12) return null;
    if (mer === 'am') hour = hour === 12 ? 0 : hour;
    else hour = hour === 12 ? 12 : hour + 12;
  } else if (m[2] === undefined) {
    // "at 15" is accepted as 24-hour; "at 3" without am/pm is not clear enough.
    if (hour < 0 || hour > 23) return null;
    if (raw !== undefined && hour >= 1 && hour <= 12 && !String(raw).trim().includes(' ')) {
      // A bare small number is ambiguous, so treat it as 24-hour only when > 12.
      if (hour <= 12 && !String(raw).includes(':')) return null;
    }
  }
  if (hour < 0 || hour > 23) return null;
  return { hour, minute };
}

function at(now, dayOffset, hour, minute) {
  const d = new Date(now);
  d.setDate(d.getDate() + dayOffset);
  d.setHours(hour, minute, 0, 0);
  return d.getTime();
}

function clockText(hour, minute) {
  return `${pad(hour)}:${pad(minute)}`;
}

const TimerRules = {
  MIN_INTERVAL_MINUTES: 15,
  ABL_REFUSAL,
  ABL_OFF,

  /** Formats a local time as YYYY-MM-DD HH:mm. */
  formatTime(ms) {
    if (!ms) return '';
    const d = new Date(Number(ms));
    if (Number.isNaN(d.getTime())) return '';
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
  },

  /** Plain repeat text for a timer. */
  describe(timer) {
    if (!timer) return '';
    switch (timer.kind) {
      case 'daily': return `every day at ${clockText(timer.hour, timer.minute)}`;
      case 'weekdays': return `weekdays at ${clockText(timer.hour, timer.minute)}`;
      case 'weekly': return `every ${DAYS[(Number(timer.dayOfWeek) || 1) % 7]} at ${clockText(timer.hour, timer.minute)}`;
      case 'minutes': return `every ${timer.intervalMinutes} minutes`;
      default: return timer.whenText || `once at ${TimerRules.formatTime(timer.fireAt)}`;
    }
  },

  /**
   * Parses a plain when phrase. Returns { ok: true, kind, fireAt, nextFireAt, hour, minute, dayOfWeek, intervalMinutes, whenText }
   * or { ok: false, error }.
   */
  parseWhen(whenText, now, opts = {}) {
    const nowMs = Number(now);
    let raw = String(whenText || '').trim().toLowerCase().replace(/\s+/g, ' ');
    raw = raw.replace(/(\d)\s*(am|pm)\b/g, '$1$2').replace(/\.$/, '');
    if (!raw) return { ok: false, error: 'Say when the timer should fire, for example "in 20 minutes" or "at 3pm".' };
    const minInterval = opts.minIntervalMinutes != null ? opts.minIntervalMinutes : TimerRules.MIN_INTERVAL_MINUTES;

    // in N seconds / minutes / hours
    let m = /^in (\d+) ?(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)$/.exec(raw);
    if (m) {
      const n = Number(m[1]);
      const unit = m[2];
      if (!n || n <= 0) return { ok: false, error: 'Pick a time in the future.' };
      let delayMs;
      let shown;
      if (unit.startsWith('sec')) {
        delayMs = n * 1000;
        shown = `in ${n} second${n === 1 ? '' : 's'}`;
      } else if (unit.startsWith('min')) {
        delayMs = n * 60000;
        shown = `in ${n} minute${n === 1 ? '' : 's'}`;
      } else {
        delayMs = n * 3600000;
        shown = `in ${n} hour${n === 1 ? '' : 's'}`;
      }
      const fireAt = nowMs + delayMs;
      return { ok: true, kind: 'once', fireAt, nextFireAt: fireAt, hour: 0, minute: 0, dayOfWeek: 0, intervalMinutes: 0, whenText: shown };
    }

    // every N minutes
    m = /^every (\d+) ?(minute|minutes|min)$/.exec(raw);
    if (m) {
      const n = Number(m[1]);
      if (!n || n <= 0) return { ok: false, error: 'Pick a time in the future.' };
      if (n < minInterval) return { ok: false, error: `The shortest repeat is every ${minInterval} minutes.` };
      return { ok: true, kind: 'minutes', fireAt: 0, nextFireAt: nowMs + n * 60000, hour: 0, minute: 0, dayOfWeek: 0, intervalMinutes: n, whenText: `every ${n} minutes` };
    }

    // every day / daily at TIME
    m = /^(?:every day|daily)(?: at)? (.+)$/.exec(raw);
    if (m) {
      const t = parseTimeToken(m[1]);
      if (!t) return { ok: false, error: 'That time is not valid. Use a time like 08:00 or 8am.' };
      const next = nextDaily(nowMs, t.hour, t.minute);
      return { ok: true, kind: 'daily', fireAt: 0, nextFireAt: next, hour: t.hour, minute: t.minute, dayOfWeek: 0, intervalMinutes: 0, whenText: `every day at ${clockText(t.hour, t.minute)}` };
    }

    // weekdays at TIME
    m = /^(?:every weekday|weekdays)(?: at)? (.+)$/.exec(raw);
    if (m) {
      const t = parseTimeToken(m[1]);
      if (!t) return { ok: false, error: 'That time is not valid. Use a time like 08:00 or 8am.' };
      const next = nextWeekday(nowMs, t.hour, t.minute);
      return { ok: true, kind: 'weekdays', fireAt: 0, nextFireAt: next, hour: t.hour, minute: t.minute, dayOfWeek: 0, intervalMinutes: 0, whenText: `weekdays at ${clockText(t.hour, t.minute)}` };
    }

    // weekly on DAY at TIME / every DAY at TIME
    m = /^(?:weekly on|every) ([a-z]+)(?: at)? (.+)$/.exec(raw);
    if (m && DAY_ALIASES[m[1]] !== undefined) {
      const jsDay = DAY_ALIASES[m[1]];
      const t = parseTimeToken(m[2]);
      if (!t) return { ok: false, error: 'That time is not valid. Use a time like 09:00 or 9am.' };
      const iso = jsDay === 0 ? 7 : jsDay;
      const next = nextWeekly(nowMs, jsDay, t.hour, t.minute);
      return { ok: true, kind: 'weekly', fireAt: 0, nextFireAt: next, hour: t.hour, minute: t.minute, dayOfWeek: iso, intervalMinutes: 0, whenText: `every ${DAYS[jsDay]} at ${clockText(t.hour, t.minute)}` };
    }

    // today TIME
    m = /^today(?: at)? (.+)$/.exec(raw);
    if (m) {
      const t = parseTimeToken(m[1]);
      if (!t) return { ok: false, error: 'That time is not valid. Use a time like 15:30.' };
      const when = at(nowMs, 0, t.hour, t.minute);
      if (when <= nowMs) return { ok: false, error: 'That time has already passed today. Pick a later time.' };
      return { ok: true, kind: 'once', fireAt: when, nextFireAt: when, hour: t.hour, minute: t.minute, dayOfWeek: 0, intervalMinutes: 0, whenText: `today ${clockText(t.hour, t.minute)}` };
    }

    // tomorrow TIME
    m = /^tomorrow(?: at)? (.+)$/.exec(raw);
    if (m) {
      const t = parseTimeToken(m[1]);
      if (!t) return { ok: false, error: 'That time is not valid. Use a time like 09:00.' };
      const when = at(nowMs, 1, t.hour, t.minute);
      return { ok: true, kind: 'once', fireAt: when, nextFireAt: when, hour: t.hour, minute: t.minute, dayOfWeek: 0, intervalMinutes: 0, whenText: `tomorrow ${clockText(t.hour, t.minute)}` };
    }

    // exact local date and time: 2026-12-26 15:30
    m = /^(\d{4})-(\d{1,2})-(\d{1,2})[ t](\d{1,2}):(\d{2})$/.exec(raw);
    if (m) {
      const y = Number(m[1]), mo = Number(m[2]), d = Number(m[3]), h = Number(m[4]), mi = Number(m[5]);
      if (mo < 1 || mo > 12 || d < 1 || d > 31 || h < 0 || h > 23 || mi < 0 || mi > 59) {
        return { ok: false, error: 'That date or time is not valid. Use 2026-12-26 15:30.' };
      }
      const dt = new Date(y, mo - 1, d, h, mi, 0, 0);
      if (dt.getFullYear() !== y || dt.getMonth() !== mo - 1 || dt.getDate() !== d) {
        return { ok: false, error: 'That date or time is not valid. Use 2026-12-26 15:30.' };
      }
      const when = dt.getTime();
      if (when <= nowMs) return { ok: false, error: 'That time has already passed. Pick a time in the future.' };
      return { ok: true, kind: 'once', fireAt: when, nextFireAt: when, hour: h, minute: mi, dayOfWeek: 0, intervalMinutes: 0, whenText: `${y}-${pad(mo)}-${pad(d)} ${clockText(h, mi)}` };
    }

    // at TIME (next time that clock shows it: today, or tomorrow if passed)
    m = /^(?:at )?(.+)$/.exec(raw);
    if (m) {
      const t = parseTimeToken(m[1]);
      if (t) {
        let when = at(nowMs, 0, t.hour, t.minute);
        if (when <= nowMs) when = at(nowMs, 1, t.hour, t.minute);
        return { ok: true, kind: 'once', fireAt: when, nextFireAt: when, hour: t.hour, minute: t.minute, dayOfWeek: 0, intervalMinutes: 0, whenText: `at ${clockText(t.hour, t.minute)}` };
      }
    }

    return { ok: false, error: 'I could not read that time. Try "in 20 minutes", "at 3pm", "tomorrow 09:00", "every day at 08:00", "weekdays at 08:00", "weekly on monday at 9am" or "every 30 minutes".' };
  },

  /** Next local fire time strictly after `now` for a repeating timer (one-shots keep fireAt). */
  nextFire(timer, now) {
    const nowMs = Number(now);
    if (!timer) return 0;
    switch (timer.kind) {
      case 'daily': return nextDaily(nowMs, timer.hour, timer.minute);
      case 'weekdays': return nextWeekday(nowMs, timer.hour, timer.minute);
      case 'weekly': {
        const jsDay = Number(timer.dayOfWeek) === 7 ? 0 : Number(timer.dayOfWeek) % 7;
        return nextWeekly(nowMs, jsDay, timer.hour, timer.minute);
      }
      case 'minutes': return nowMs + Math.max(TimerRules.MIN_INTERVAL_MINUTES, Number(timer.intervalMinutes) || TimerRules.MIN_INTERVAL_MINUTES) * 60000;
      default: return Number(timer.fireAt) || 0;
    }
  },

  confirmLine(timer) {
    const when = TimerRules.describe(timer);
    const next = TimerRules.formatTime(timer.nextFireAt);
    const repeat = timer.kind === 'once' ? '' : ' It repeats.';
    return `Set timer #${timer.id}: ${timer.text}. It fires ${when} (next: ${next}).${repeat}`;
  },

  oneLine(text, max = 120) {
    const clean = String(text || '').replace(/\s+/g, ' ').trim();
    if (clean.length <= max) return clean;
    return clean.slice(0, max - 1).trimEnd() + '…';
  },
};

function nextDaily(now, hour, minute) {
  let t = at(now, 0, hour, minute);
  if (t <= now) t = at(now, 1, hour, minute);
  return t;
}

function nextWeekday(now, hour, minute) {
  for (let i = 0; i <= 8; i++) {
    const d = new Date(now);
    d.setDate(d.getDate() + i);
    const dow = d.getDay();
    if (dow === 0 || dow === 6) continue;
    const t = at(now, i, hour, minute);
    if (t > now) return t;
  }
  return at(now, 8, hour, minute);
}

function nextWeekly(now, jsDay, hour, minute) {
  for (let i = 0; i <= 7; i++) {
    const d = new Date(now);
    d.setDate(d.getDate() + i);
    if (d.getDay() !== jsDay) continue;
    const t = at(now, i, hour, minute);
    if (t > now) return t;
  }
  return at(now, 7, hour, minute);
}

/**
 * Saves timers, arms a timeout for each one and posts a notification when it fires.
 * All side effects are injectable so unit tests can run without Electron.
 */
class TimerService {
  constructor({ store, incognito = () => false, clock = () => Date.now(), setTimer = null, clearTimer = null, notify = () => {} } = {}) {
    this.store = store;
    this.incognito = incognito;
    this.clock = clock;
    this._set = setTimer || ((fn, ms) => setTimeout(fn, ms));
    this._clear = clearTimer || ((h) => clearTimeout(h));
    this.notify = notify;
    this.handles = new Map();
  }

  isOff() { return !!this.incognito(); }

  _clearOne(id) {
    const h = this.handles.get(Number(id));
    if (h != null) {
      try { this._clear(h); } catch (e) { /* ignore */ }
      this.handles.delete(Number(id));
    }
  }

  _clearAll() {
    for (const id of [...this.handles.keys()]) this._clearOne(id);
  }

  _arm(timer) {
    if (!timer) return;
    this._clearOne(timer.id);
    if (!timer.enabled || this.isOff()) return;
    const delay = Math.max(0, Number(timer.nextFireAt) - this.clock());
    const MAX = 2147480000;
    if (delay > MAX) {
      const h = this._set(() => { this.handles.delete(Number(timer.id)); const t = this.store.timer(timer.id); if (t) this._arm(t); }, MAX);
      this.handles.set(Number(timer.id), h);
      return;
    }
    const h = this._set(() => this._due(timer.id), delay);
    this.handles.set(Number(timer.id), h);
  }

  _due(id) {
    this.handles.delete(Number(id));
    if (this.isOff()) return;
    const timer = this.store.timer(id);
    if (!timer || !timer.enabled) return;
    const now = this.clock();
    try { this.notify({ title: 'Rook timer', body: timer.text, timer }); } catch (e) { /* ignore */ }
    timer.lastFiredAt = now;
    if (timer.kind === 'once') {
      timer.enabled = false;
      timer.nextFireAt = 0;
    } else {
      timer.nextFireAt = TimerRules.nextFire(timer, now);
    }
    this.store.updateTimer(timer);
    if (timer.enabled) this._arm(timer);
  }

  /** Clears every pending timeout and arms all enabled timers from the saved store (survives app restart). */
  start() {
    this._clearAll();
    if (this.isOff()) return;
    for (const t of this.store.timers()) this._arm(t);
  }

  stop() {
    this._clearAll();
  }

  /** Abliterated never fires or arms; leaving it re-arms and fires anything due. */
  onModeChange(isNormal) {
    if (isNormal) this.start();
    else this.stop();
  }

  add(when, what) {
    if (this.isOff()) return { ok: false, message: ABL_REFUSAL };
    const text = String(what || '').replace(/\s+/g, ' ').trim();
    if (!text) return { ok: false, message: 'Error: say what the timer is for (what).' };
    if (text.length > 300) return { ok: false, message: 'Error: keep the timer text short (300 letters or less).' };
    const now = this.clock();
    const parsed = TimerRules.parseWhen(when, now);
    if (!parsed.ok) return { ok: false, message: 'Error: ' + parsed.error };
    const timer = {
      text,
      whenText: parsed.whenText,
      kind: parsed.kind,
      intervalMinutes: parsed.intervalMinutes || 0,
      hour: parsed.hour || 0,
      minute: parsed.minute || 0,
      dayOfWeek: parsed.dayOfWeek || 0,
      fireAt: parsed.fireAt || 0,
      nextFireAt: parsed.nextFireAt,
      enabled: true,
      createdAt: now,
      lastFiredAt: 0,
    };
    const saved = this.store.addTimer(timer);
    this._arm(saved);
    return { ok: true, timer: saved, message: TimerRules.confirmLine(saved) };
  }

  list() {
    if (this.isOff()) return [];
    const all = this.store.timers();
    return all.sort((a, b) => {
      const an = a.enabled ? (Number(a.nextFireAt) || Number.MAX_SAFE_INTEGER) : Number.MAX_SAFE_INTEGER;
      const bn = b.enabled ? (Number(b.nextFireAt) || Number.MAX_SAFE_INTEGER) : Number.MAX_SAFE_INTEGER;
      return an - bn || Number(a.id) - Number(b.id);
    });
  }

  uiList() {
    return this.list().map((t) => ({
      id: Number(t.id),
      text: t.text,
      whenText: TimerRules.describe(t),
      kind: t.kind,
      enabled: !!t.enabled,
      nextFireAt: Number(t.nextFireAt) || 0,
      nextText: t.enabled ? TimerRules.formatTime(t.nextFireAt) : '',
      repeat: t.kind !== 'once',
    }));
  }

  listText() {
    if (this.isOff()) return 'Abliterated mode: timers are off. Nothing is read or written.';
    const all = this.list();
    if (all.length === 0) return 'No timers saved.';
    return all.map((t) => {
      const state = t.enabled ? `next ${TimerRules.formatTime(t.nextFireAt)}` : 'paused';
      return `#${t.id}: ${t.text} — ${TimerRules.describe(t)} — ${state}`;
    }).join('\n');
  }

  cancel(id) {
    if (this.isOff()) return { ok: false, message: ABL_OFF };
    const t = this.store.timer(id);
    if (!t) return { ok: false, message: `Error: no timer #${id}.` };
    this._clearOne(t.id);
    this.store.deleteTimer(t.id);
    return { ok: true, message: `Deleted timer #${t.id}: ${TimerRules.oneLine(t.text, 60)}.` };
  }

  pause(id) {
    if (this.isOff()) return { ok: false, message: ABL_OFF };
    const t = this.store.timer(id);
    if (!t) return { ok: false, message: `Error: no timer #${id}.` };
    if (!t.enabled) return { ok: true, message: `Timer #${t.id} is already paused.` };
    this._clearOne(t.id);
    t.enabled = false;
    this.store.updateTimer(t);
    return { ok: true, message: `Paused timer #${t.id}: ${TimerRules.oneLine(t.text, 60)}.` };
  }

  resume(id) {
    if (this.isOff()) return { ok: false, message: ABL_OFF };
    const t = this.store.timer(id);
    if (!t) return { ok: false, message: `Error: no timer #${id}.` };
    const now = this.clock();
    if (t.kind === 'once' && Number(t.fireAt) <= now) {
      return { ok: false, message: `Error: timer #${t.id} was a one-time reminder and its time has passed. Set a new timer.` };
    }
    t.enabled = true;
    t.nextFireAt = TimerRules.nextFire(t, now);
    this.store.updateTimer(t);
    this._arm(t);
    return { ok: true, message: `Resumed timer #${t.id}. Next: ${TimerRules.formatTime(t.nextFireAt)}.` };
  }

  testNow(id) {
    if (this.isOff()) return { ok: false, message: ABL_OFF };
    const t = this.store.timer(id);
    if (!t) return { ok: false, message: `Error: no timer #${id}.` };
    try { this.notify({ title: 'Rook timer', body: t.text, timer: t }); } catch (e) { /* ignore */ }
    return { ok: true, message: `Test notification sent for timer #${t.id}: ${TimerRules.oneLine(t.text, 60)}.` };
  }
}

module.exports = { TimerRules, TimerService, ABL_REFUSAL, ABL_OFF };
