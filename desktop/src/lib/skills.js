'use strict';
// Pure rules for Save as skill: the long-press menu, the prefilled sheet, and the one-time offer.
// Same wording and limits as the phone app (BubbleRules.kt / SkillRules in Bots.kt).

const MAX_NAME = 60;
const MAX_STEPS = 4000;

function orderedCount(reply) {
  const ordered = /^\s*(\d+[.)]|[-*•])\s+\S/;
  return String(reply || '').split(/\r?\n/).filter((line) => ordered.test(line)).length;
}

const SkillRules = {
  MAX_NAME,
  MAX_STEPS,

  /** Menu actions for a bubble: finished Normal reply gets Save as skill, Copy, Delete. */
  actionsFor({ role = 'agent', isError = false, text = '', isNormal = true } = {}) {
    if (role === 'user') return ['copy', 'share', 'delete'];
    if (role !== 'agent') return [];
    if (isError || !String(text || '').trim()) return ['copy', 'delete'];
    if (!isNormal) return ['copy', 'delete'];
    return ['save_skill', 'share', 'copy', 'delete'];
  },

  label(action) {
    return action === 'save_skill' ? 'Save as skill' : action === 'copy' ? 'Copy' : action === 'delete' ? 'Delete' : action === 'share' ? 'Share' : '';
  },

  validate(name, steps, existing = [], editingId = -1) {
    const n = String(name || '').trim();
    const s = String(steps || '').trim();
    if (!n) return 'A skill needs a name.';
    if (n.length > MAX_NAME) return `Keep the skill name to ${MAX_NAME} letters or less.`;
    if (!s) return 'A skill needs steps.';
    if (s.length > MAX_STEPS) return 'The steps are too long.';
    if ((existing || []).some((x) => Number(x.id) !== Number(editingId) && String(x.name || '').trim().toLowerCase() === n.toLowerCase())) {
      return `This bot already has a skill named ${n}.`;
    }
    return null;
  },

  /** Name from what the job was; steps from the turn (real tool steps when present, else the reply). */
  prefill(job, turnSteps = [], reply = '') {
    const cleanJob = String(job || '').trim().replace(/\s+/g, ' ');
    const firstReply = String(reply || '').trim().split(/\r?\n/)[0].trim()
      .replace(/^\s*(\d+[.)]|[-*•])\s+/, '');
    const name = (cleanJob || firstReply || 'New skill')
      .replace(/[\u0000-\u001f\u007f]/g, '').slice(0, MAX_NAME).trim() || 'New skill';
    const steps = (Array.isArray(turnSteps) && turnSteps.length)
      ? turnSteps.map((s, i) => `${i + 1}. ${String(s || '').trim()}`).join('\n').slice(0, MAX_STEPS).trim()
      : String(reply || '').trim().slice(0, MAX_STEPS);
    return { name, steps };
  },

  /** A reply with three or more ordered steps is a repeatable method. */
  looksLikeMethod(reply) {
    return orderedCount(reply) >= 3;
  },

  /** One-time offer only on a worked method in Normal mode; never on chat, question or failed turns. */
  shouldOfferSkill({ isNormal = true, isError = false, text = '', offerSkill = false, turnSteps = [], alreadyOffered = false } = {}) {
    if (!isNormal || isError || alreadyOffered) return false;
    if (!String(text || '').trim() || offerSkill !== true) return false;
    const steps = Array.isArray(turnSteps) ? turnSteps : [];
    if (steps.some((s) => s && (s.ok === false || s.status === 'failed' || s.state === 'failed'))) return false;
    const worked = steps.length >= 2 && steps.every((s) => s && (s.ok === true || s.status === 'done' || s.state === 'done'));
    return worked || SkillRules.looksLikeMethod(text);
  },

  /** Builds the prefilled draft from a stored turn {job, steps, reply}. */
  draftFromTurn(turn = {}) {
    const job = String(turn.job || '');
    const turnSteps = Array.isArray(turn.steps) ? turn.steps : [];
    const reply = String(turn.reply || '');
    const p = SkillRules.prefill(job, turnSteps, reply);
    return { job, turnSteps, reply, name: p.name, steps: p.steps };
  }
};

module.exports = SkillRules;
