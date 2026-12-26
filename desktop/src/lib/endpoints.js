'use strict';
// Copied from app/src/main/java/com/corbin/pocketagent/Endpoints.kt

const GEMINI_BASE = 'https://generativelanguage.googleapis.com/v1beta';
const NVIDIA_BASE = 'https://integrate.api.nvidia.com/v1';
// Kitani free tier: 200 requests/day, 20/min, no card. Model is an abliterated Qwen4 35B.
const KITANI_BASE = 'https://api.kitani.ai/v1';
const KITANI_MODEL = 'qwen/qwen4-35b-a3b-abliterated';
// Pollinations Free API Classic image route: no key, one image per 45 s, sana model, 768x768 max.
const POLLINATIONS_IMAGE_BASE = 'https://image.pollinations.ai/prompt/';
const POLLINATIONS_MODEL = 'sana';

const GEMINI_MODEL = 'gemini-3.5-flash-lite';
const NVIDIA_MODEL = 'qwen/qwen4-35b-a3b';

function gemini(key, model = GEMINI_MODEL) {
  const k = String(key || '').trim();
  if (!k) return null;
  return { provider: 'gemini', displayName: 'Gemini', baseUrl: GEMINI_BASE, key: k, model: String(model || '').trim() || GEMINI_MODEL, supportsImages: true };
}

function modelLooksVision(model) {
  const m = String(model || '').toLowerCase();
  return m.includes('vision') || m.includes('-vl') || m.includes('vl-') || m.includes('multimodal') || m.includes('llava');
}

function nvidia(key, model = NVIDIA_MODEL) {
  const k = String(key || '').trim();
  if (!k) return null;
  const m = String(model || '').trim() || NVIDIA_MODEL;
  return { provider: 'nvidia', displayName: 'NVIDIA', baseUrl: NVIDIA_BASE, key: k, model: m, supportsImages: modelLooksVision(m) };
}

function kitani(key, model = KITANI_MODEL) {
  const k = String(key || '').trim();
  if (!k) return null;
  return { provider: 'kitani', displayName: 'Kitani', baseUrl: KITANI_BASE, key: k, model: String(model || '').trim() || KITANI_MODEL, supportsImages: false };
}

function local(baseUrl, model) {
  const u = String(baseUrl || '').trim().replace(/\/+$/, '');
  const m = String(model || '').trim();
  if (!u || !m) return null;
  if (!/^https?:\/\//i.test(u)) return null;
  return { provider: 'local', displayName: 'Local model', baseUrl: u, key: 'local', model: m, supportsImages: false };
}

function normalAll(geminiKey, nvidiaKey, kitaniKey) {
  return [gemini(geminiKey), nvidia(nvidiaKey), kitani(kitaniKey)].filter(Boolean);
}

function forAttachments(endpoints, hasImages) {
  return hasImages ? endpoints.filter((e) => e.supportsImages) : endpoints;
}

function chatCompletionsUrl(baseUrl) {
  return String(baseUrl).trim().replace(/\/+$/, '') + '/chat/completions';
}

function geminiUrl(baseUrl, model) {
  return String(baseUrl).trim().replace(/\/+$/, '') + '/models/' + String(model).trim() + ':generateContent';
}

function geminiStreamUrl(baseUrl, model) {
  return String(baseUrl).trim().replace(/\/+$/, '') + '/models/' + String(model).trim() + ':streamGenerateContent?alt=sse';
}

function pollinationsImageUrl(prompt, seed, width = 768, height = width) {
  const w = Math.max(256, Math.min(768, Number(width) || 768));
  const h = Math.max(256, Math.min(768, Number(height) || w));
  const encoded = encodeURIComponent(String(prompt).trim()).replace(/%20/g, '%20');
  return POLLINATIONS_IMAGE_BASE + encoded + '?width=' + w + '&height=' + h + '&seed=' + seed + '&nologo=true';
}

module.exports = {
  GEMINI_BASE, NVIDIA_BASE, KITANI_BASE, KITANI_MODEL, POLLINATIONS_IMAGE_BASE, POLLINATIONS_MODEL,
  GEMINI_MODEL, NVIDIA_MODEL,
  gemini, nvidia, kitani, local, modelLooksVision, normalAll, forAttachments,
  chatCompletionsUrl, geminiUrl, geminiStreamUrl, pollinationsImageUrl,
};
