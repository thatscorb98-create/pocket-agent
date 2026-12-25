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
  document.getElementById('detailLabel').textContent = data.action === 'run_command' ? 'Exact command' : data.action === 'open_url' ? 'Exact URL' : data.action === 'open_app' ? 'Exact app' : 'Full file path';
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
