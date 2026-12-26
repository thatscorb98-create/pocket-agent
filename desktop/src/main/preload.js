'use strict';
// Safe bridge between the window and the main process. The window never touches Node or files directly.

const { contextBridge, ipcRenderer } = require('electron');
const Skills = require('../lib/skills');

contextBridge.exposeInMainWorld('rook', {
  init: () => ipcRenderer.invoke('rook:init'),
  setMode: (mode) => ipcRenderer.invoke('rook:setMode', { mode }),
  send: (text, attachments, retry) => ipcRenderer.invoke('rook:send', { text, attachments, retry: !!retry }),
  stop: () => ipcRenderer.invoke('rook:stop'),
  memory: () => ipcRenderer.invoke('rook:memory'),
  botChat: (botId) => ipcRenderer.invoke('rook:botChat', { botId }),
  deleteFact: (id) => ipcRenderer.invoke('rook:deleteFact', { id }),
  syncNow: () => ipcRenderer.invoke('rook:syncNow'),
  githubSignIn: () => ipcRenderer.invoke('rook:githubSignIn'),
  controlSet: (enabled) => ipcRenderer.invoke('rook:controlSet', { enabled: !!enabled }),
  controlStop: () => ipcRenderer.invoke('rook:controlStop'),
  settings: () => ipcRenderer.invoke('rook:settings'),
  checkConnection: () => ipcRenderer.invoke('rook:checkConnection'),
  checkUpdate: () => ipcRenderer.invoke('rook:updateCheck'),
  startUpdate: () => ipcRenderer.invoke('rook:updateStart'),
  skipUpdate: () => ipcRenderer.invoke('rook:updateSkip'),
  closeWhatsNew: () => ipcRenderer.invoke('rook:whatsNewClose'),
  testLocalModel: (baseUrl, model) => ipcRenderer.invoke('rook:localModelTest', { baseUrl, model }),
  openFile: (path) => ipcRenderer.invoke('rook:openFile', { path }),
  fileDataUrl: (path) => ipcRenderer.invoke('rook:fileDataUrl', { path }),
  fileView: (path) => ipcRenderer.invoke('rook:fileView', { path }),
  pickAttachments: () => ipcRenderer.invoke('rook:pickAttachments'),
  copy: (text) => ipcRenderer.invoke('rook:copy', { text }),
  openUrl: (url) => ipcRenderer.invoke('rook:openUrl', { url }),
  timers: () => ipcRenderer.invoke('rook:timers'),
  timerToggle: (id) => ipcRenderer.invoke('rook:timerToggle', { id }),
  timerDelete: (id) => ipcRenderer.invoke('rook:timerDelete', { id }),
  timerTest: (id) => ipcRenderer.invoke('rook:timerTest', { id }),
  saveSkill: (payload) => ipcRenderer.invoke('rook:saveSkill', payload),
  lrwGet: () => ipcRenderer.invoke('rook:lrwGet'),
  lrwDashboard: () => ipcRenderer.invoke('rook:lrwDashboard'),
  dashboardDetail: (key) => ipcRenderer.invoke('rook:dashboardDetail', { key }),
  lrwSetSchedule: (time) => ipcRenderer.invoke('rook:lrwSetSchedule', { time }),
  lrwRunNow: () => ipcRenderer.invoke('rook:lrwRunNow'),
  lrwApproveSend: (id) => ipcRenderer.invoke('rook:lrwApproveSend', { id }),
  lrwOpenDemo: (file) => ipcRenderer.invoke('rook:lrwOpenDemo', { file }),
  workflowsGet: () => ipcRenderer.invoke('rook:workflowsGet'),
  workflowSave: (workflow) => ipcRenderer.invoke('rook:workflowSave', { workflow }),
  workflowDelete: (id) => ipcRenderer.invoke('rook:workflowDelete', { id }),
  workflowToggle: (id, enabled) => ipcRenderer.invoke('rook:workflowToggle', { id, enabled: !!enabled }),
  workflowRun: (id) => ipcRenderer.invoke('rook:workflowRun', { id }),
  appSettingsGet: () => ipcRenderer.invoke('rook:appSettingsGet'),
  startWithWindowsSet: (enabled) => ipcRenderer.invoke('rook:startWithWindowsSet', { enabled: !!enabled }),
  workflowLayout: (nodes, width, opts) => require('../lib/lrw').layoutNodes(nodes, width, opts || {}),
  skillActions: (info) => Skills.actionsFor(info || {}),
  skillDraft: (job, turnSteps, reply) => Skills.draftFromTurn({ job, steps: turnSteps || [], reply: reply || '' }),
  onEvent: (fn) => {
    const handler = (_e, ev) => fn(ev);
    ipcRenderer.on('rook:event', handler);
    return () => ipcRenderer.removeListener('rook:event', handler);
  },
});
