const { app, BrowserWindow, dialog, Menu, ipcMain } = require('electron');
const path = require('path');
const fs = require('fs');
const { pathToFileURL } = require('url');
const { startRuntime } = require('./runtime-manager');

const APP_VERSION = app.getVersion() || '2.0.0';
let mainWindow = null;
let splashWindow = null;
let runtime = null;

ipcMain.handle('officeocr:get-diagnostics', () => ({
  version: APP_VERSION,
  java: runtime ? 'ready' : 'not-started',
  python: runtime ? 'ready' : 'not-started',
  dataDir: localDataDir(),
}));

function localDataDir() {
  const root = process.env.LOCALAPPDATA || app.getPath('appData');
  return path.join(root, 'OfficeOCR');
}

function resourcePath(name) {
  return path.join(process.resourcesPath || __dirname, name);
}

function resolveIconPath() {
  const packaged = resourcePath('branding/office-ocr-icon.ico');
  return fs.existsSync(packaged) ? packaged : path.join(__dirname, '..', 'assets', 'branding', 'office-ocr-icon.ico');
}

function resolveFrontendIndex() {
  const packaged = resourcePath('frontend-dist/index.html');
  return fs.existsSync(packaged) ? packaged : path.join(__dirname, '..', 'frontend', 'dist', 'index.html');
}

function updateSplash(message) {
  if (!splashWindow || splashWindow.isDestroyed()) return;
  splashWindow.webContents.executeJavaScript(
    `window.setStartupStatus && window.setStartupStatus(${JSON.stringify(message)})`,
    true,
  ).catch(() => {});
}

function createSplash() {
  splashWindow = new BrowserWindow({
    width: 480,
    height: 360,
    frame: false,
    resizable: false,
    alwaysOnTop: true,
    icon: resolveIconPath(),
    backgroundColor: '#ffffff',
    webPreferences: { contextIsolation: true, nodeIntegration: false, sandbox: true },
  });
  splashWindow.loadFile(path.join(__dirname, 'splash.html'));
}

function createMainWindow(javaUrl) {
  mainWindow = new BrowserWindow({
    width: 1360,
    height: 860,
    minWidth: 1024,
    minHeight: 700,
    show: false,
    title: 'Office OCR — Document Extraction & Data Capture',
    icon: resolveIconPath(),
    backgroundColor: '#f8fafc',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      webSecurity: true,
    },
  });
  Menu.setApplicationMenu(null);
  mainWindow.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  mainWindow.webContents.on('will-navigate', (event, targetUrl) => {
    if (!targetUrl.startsWith('file://')) event.preventDefault();
  });
  const index = resolveFrontendIndex();
  const indexUrl = pathToFileURL(index);
  indexUrl.search = `?apiBase=${encodeURIComponent(javaUrl)}`;
  mainWindow.loadURL(indexUrl.toString());
  mainWindow.once('ready-to-show', () => {
    if (splashWindow && !splashWindow.isDestroyed()) splashWindow.close();
    splashWindow = null;
    mainWindow.show();
  });
}

async function boot() {
  createSplash();
  updateSplash('Starting Office OCR');
  try {
    const dataDir = localDataDir();
    const packagedBundle = path.join(process.resourcesPath || '', 'standalone-bundle');
    const resourcesDir = fs.existsSync(packagedBundle)
      ? process.resourcesPath
      : path.join(__dirname, '..', 'build-stage');
    runtime = await startRuntime({
      resourcesDir,
      dataDir,
      logsDir: path.join(dataDir, 'logs'),
      onStatus: updateSplash,
    });
    createMainWindow(runtime.javaUrl);
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    updateSplash(`Startup failed: ${message}`);
    const choice = await dialog.showMessageBox({
      type: 'error',
      title: 'Office OCR could not start',
      message: 'Office OCR could not start its local processing engine.',
      detail: message,
      buttons: ['Retry', 'Quit'],
      defaultId: 0,
      cancelId: 1,
    });
    if (choice.response === 0) {
      if (runtime) runtime.stop();
      return boot();
    }
    app.quit();
  }
}

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (mainWindow) {
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.focus();
    }
  });
  app.whenReady().then(boot);
}

app.on('before-quit', () => {
  if (runtime) runtime.stop();
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
