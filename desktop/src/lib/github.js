'use strict';
// GitHub device flow and token storage for Rook desktop.
// Copied from GitHubConnector.kt: same public client ID, same scope, same endpoints, no secret.
// The user taps "Sign in to GitHub", the browser opens, and the code is approved there. No token typing.

const fs = require('node:fs');
const path = require('node:path');

const CLIENT_ID = 'Ov23li3oZlZx3H6k8bEl';
const SCOPE = 'repo workflow';
const DEVICE_CODE_URL = 'https://github.com/login/device/code';
const TOKEN_URL = 'https://github.com/login/oauth/access_token';
const DEVICE_PAGE = 'https://github.com/login/device';

function defaultPost() {
  return async (url, body) => {
    try {
      const res = await fetch(url, {
        method: 'POST',
        headers: { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded', 'User-Agent': 'Rook-Desktop/0.2.0' },
        body,
        signal: AbortSignal.timeout(30000),
      });
      return { code: res.status, body: await res.text() };
    } catch (e) {
      return { code: 0, body: '' };
    }
  };
}

class GitHubDeviceFlow {
  constructor({ clientId = CLIENT_ID, post = defaultPost(), clock = () => Date.now() } = {}) {
    this.clientId = clientId;
    this.post = post;
    this.clock = clock;
  }
  async start(scope = SCOPE) {
    const body = new URLSearchParams({ client_id: this.clientId, scope }).toString();
    const res = await this.post(DEVICE_CODE_URL, body);
    if (!res || res.code < 200 || res.code > 299) {
      return { ok: false, error: `GitHub did not answer the code request (${res ? res.code : 0}): ${shortError(res && res.body)}` };
    }
    let json;
    try { json = JSON.parse(res.body || '{}'); } catch (e) { return { ok: false, error: 'GitHub sent a reply Rook could not read.' }; }
    const device = String(json.device_code || '');
    const user = String(json.user_code || '');
    if (!device || !user) {
      return { ok: false, error: 'GitHub said: ' + (json.error_description || json.error || 'no code returned') };
    }
    const uri = String(json.verification_uri || DEVICE_PAGE);
    return {
      ok: true,
      code: {
        deviceCode: device,
        userCode: user,
        verificationUri: uri,
        expiresIn: Number(json.expires_in) || 900,
        interval: Math.max(1, Number(json.interval) || 5),
        startedAt: this.clock(),
      },
    };
  }
  async poll(code, now = this.clock()) {
    if (now - code.startedAt > code.expiresIn * 1000) return { state: 'expired' };
    const body = new URLSearchParams({
      client_id: this.clientId,
      device_code: code.deviceCode,
      grant_type: 'urn:ietf:params:oauth:grant-type:device_code',
    }).toString();
    const res = await this.post(TOKEN_URL, body);
    if (!res || res.code < 200 || res.code > 299) {
      return { state: 'error', message: `GitHub did not answer the token request (${res ? res.code : 0}): ${shortError(res && res.body)}` };
    }
    let json;
    try { json = JSON.parse(res.body || '{}'); } catch (e) { return { state: 'error', message: 'GitHub sent a reply Rook could not read.' }; }
    if (json.access_token) return { state: 'token', token: String(json.access_token) };
    switch (json.error) {
      case 'authorization_pending': return { state: 'pending' };
      case 'slow_down': return { state: 'slow_down' };
      case 'expired_token': return { state: 'expired' };
      case 'access_denied': return { state: 'denied' };
      default: return { state: 'error', message: json.error_description || json.error || 'unknown reply' };
    }
  }
}

function shortError(body) {
  let t = '';
  try { const o = JSON.parse(body || '{}'); t = o.error_description || o.error || ''; } catch (e) { /* ignore */ }
  return String(t || body || '').replace(/\s+/g, ' ').slice(0, 140);
}

/** Token and login saved on this laptop only, in %APPDATA%/Rook/github.json. */
class GitHubAuth {
  constructor(file) {
    this.file = file;
    this.data = null;
  }
  load() {
    if (this.data) return this.data;
    try {
      const o = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      this.data = { token: String(o.token || ''), login: String(o.login || '') };
    } catch (e) {
      this.data = { token: '', login: '' };
    }
    return this.data;
  }
  save() {
    const dir = path.dirname(this.file);
    fs.mkdirSync(dir, { recursive: true });
    const tmp = this.file + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2), { encoding: 'utf8', mode: 0o600 });
    fs.renameSync(tmp, this.file);
  }
  token() { return this.load().token || ''; }
  login() { return this.load().login || ''; }
  signedIn() { return !!this.token(); }
  saveToken(token) { this.load().token = String(token || ''); this.save(); }
  saveLogin(login) { this.load().login = String(login || ''); this.save(); }
  clear() { this.data = { token: '', login: '' }; try { fs.unlinkSync(this.file); } catch (e) { /* ignore */ } }
  async loginFromApi(base = 'https://api.github.com', http = null) {
    const token = this.token();
    if (!token) return '';
    try {
      let r;
      if (http) r = await http('GET', String(base).replace(/\/+$/, '') + '/user', null, { Authorization: 'Bearer ' + token, Accept: 'application/vnd.github+json' });
      else {
        const res = await fetch(String(base).replace(/\/+$/, '') + '/user', { headers: { Authorization: 'Bearer ' + token, Accept: 'application/vnd.github+json', 'User-Agent': 'Rook-Desktop/0.2.0' }, signal: AbortSignal.timeout(20000) });
        r = { code: res.status, body: await res.text() };
      }
      if (r.code < 200 || r.code > 299) return '';
      const login = String(JSON.parse(r.body || '{}').login || '');
      if (login) this.saveLogin(login);
      return login;
    } catch (e) { return ''; }
  }
}

/**
 * One-tap sign-in: start device flow, open the browser at the verification page, poll until the
 * user approves. Returns { ok: true, login } or { ok: false, error }.
 */
async function signInWithDeviceFlow({ flow, auth, http = null, apiBase = 'https://api.github.com', openUrl = null, onCode = null, onWaiting = null, sleep = null, maxWaitMs = 900000 } = {}) {
  const started = await flow.start();
  if (!started.ok) return { ok: false, error: started.error };
  if (onCode) { try { onCode(started.code); } catch (e) { /* ignore */ } }
  if (openUrl) { try { await openUrl(started.code.verificationUri); } catch (e) { /* ignore */ } }
  const wait = sleep || ((ms) => new Promise((resolve) => setTimeout(resolve, ms)));
  const startedAt = Date.now();
  let interval = started.code.interval;
  for (;;) {
    if (Date.now() - startedAt > maxWaitMs) return { ok: false, error: 'The GitHub code expired. Tap Sign in to GitHub again to get a new code.' };
    if (onWaiting) { try { onWaiting(started.code); } catch (e) { /* ignore */ } }
    const r = await flow.poll(started.code);
    if (r.state === 'pending') { await wait(interval * 1000); continue; }
    if (r.state === 'slow_down') { interval = Math.min(60, interval + 2); await wait(interval * 1000); continue; }
    if (r.state === 'expired') return { ok: false, error: 'The GitHub code expired. Tap Sign in to GitHub again to get a new code.' };
    if (r.state === 'denied') return { ok: false, error: 'GitHub access was denied. Tap Sign in to GitHub to try again.' };
    if (r.state === 'error') return { ok: false, error: r.message || 'GitHub sign-in failed.' };
    if (r.state === 'token') {
      auth.saveToken(r.token);
      await auth.loginFromApi(apiBase, http);
      return { ok: true, login: auth.login() };
    }
  }
}

module.exports = {
  CLIENT_ID, SCOPE, DEVICE_CODE_URL, TOKEN_URL, DEVICE_PAGE,
  GitHubDeviceFlow, GitHubAuth, signInWithDeviceFlow, shortError,
};
