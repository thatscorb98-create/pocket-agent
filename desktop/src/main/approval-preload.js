'use strict';
// Safe bridge for the approval card window. It can only read its one request and answer Approve or Deny.

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('rookApproval', {
  get: () => ipcRenderer.invoke('rookApproval:get'),
  answer: (approve) => ipcRenderer.send('rookApproval:answer', approve === true),
});
