const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('officeOcr', {
  appVersion: '2.0.0',
  getDiagnostics: () => ipcRenderer.invoke('officeocr:get-diagnostics'),
});

