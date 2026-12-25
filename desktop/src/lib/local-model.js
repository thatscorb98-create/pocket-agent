'use strict';
// Local OpenAI-compatible model settings for Abliterated mode.
// Stores only the base URL, model name and the last Test result. Never stores chat or memory.

const fs = require('node:fs');
const path = require('node:path');
const Endpoints = require('./endpoints');

const DEFAULT_BASE_URL = 'http://127.0.0.1:11434/v1';
const OFF_LINE = 'Local model is off. Abliterated stays on Kitani.';

function clean(v) {
  return String(v == null ? '' : v).trim();
}

class LocalModelStore {
  constructor(file) {
    this.file = file;
    this.data = this.read();
  }

  read() {
    try {
      const raw = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      return raw && typeof raw === 'object' ? raw : {};
    } catch (e) {
      return {};
    }
  }

  /** The active local endpoint, or null when empty or the last Test failed. */
  endpoint() {
    if (this.data.active !== true) return null;
    return Endpoints.local(this.data.baseUrl, this.data.model);
  }

  save() {
    try {
      fs.mkdirSync(path.dirname(this.file), { recursive: true });
      fs.writeFileSync(this.file, JSON.stringify(this.data, null, 2) + '\n', 'utf8');
    } catch (e) {
      // Settings still work for this run even if the file cannot be written.
    }
  }

  /** Records a Test result. Only a passed Test turns the local model on. */
  setResult({ baseUrl, model, ok, reply, error }) {
    const b = clean(baseUrl);
    const m = clean(model);
    this.data = {
      baseUrl: b || DEFAULT_BASE_URL,
      model: m,
      active: ok === true,
      lastTest: {
        ok: ok === true,
        reply: clean(reply),
        error: clean(error),
        at: Date.now(),
      },
    };
    this.save();
  }

  info() {
    const baseUrl = clean(this.data.baseUrl) || DEFAULT_BASE_URL;
    const model = clean(this.data.model);
    const active = !!this.endpoint();
    return {
      baseUrl,
      model,
      active,
      line: active ? `Local model is on. Abliterated uses ${model} instead of Kitani.` : OFF_LINE,
      lastTest: this.data.lastTest || null,
    };
  }
}

module.exports = { LocalModelStore, DEFAULT_BASE_URL, OFF_LINE };
