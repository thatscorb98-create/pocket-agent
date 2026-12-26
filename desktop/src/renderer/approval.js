'use strict';
/* Approval card window for laptop control. Shows the exact command or full path. */

async function initApproval() {
  const deny = document.getElementById('denyBtn');
  const approve = document.getElementById('approveBtn');
  let data = null;
  try { data = await window.rookApproval.get(); } catch (e) { data = null; }
  if (!data) {
    document.getElementById('asked').textContent = 'This request is no longer active.';
    document.getElementById('detail').textContent = '';
    deny.disabled = true;
    approve.disabled = true;
    deny.onclick = () => window.rookApproval.answer(false);
    return;
  }
  document.getElementById('actionLabel').textContent = data.title || 'Action';
  document.getElementById('asked').textContent = data.asked || '';
  const detailLabels = {
    run_command: 'Exact command', open_url: 'Exact URL', open_app: 'Exact app',
    stripe_payment_link: 'Exact amount and what it is for',
    stripe_refund: 'Exact refund amount and payment',
    mail_send: 'Recipient, subject and full message',
  };
  document.getElementById('detailLabel').textContent = detailLabels[data.action] || 'Full file path';
  document.getElementById('detail').textContent = data.detail || '';
  if (data.extra) {
    document.getElementById('extraWrap').classList.remove('hidden');
    document.getElementById('extra').textContent = data.extra;
  }
  deny.onclick = () => { deny.disabled = true; approve.disabled = true; window.rookApproval.answer(false); };
  approve.onclick = () => { deny.disabled = true; approve.disabled = true; window.rookApproval.answer(true); };
  approve.focus();
}

document.addEventListener('DOMContentLoaded', initApproval);
