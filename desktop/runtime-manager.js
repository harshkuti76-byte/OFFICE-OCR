const fs = require('fs');
const net = require('net');
const path = require('path');
const { spawn } = require('child_process');
const http = require('http');

function findFreePort(host = '127.0.0.1') {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.unref();
    server.on('error', reject);
    server.listen(0, host, () => {
      const address = server.address();
      const port = typeof address === 'object' && address ? address.port : null;
      server.close(() => port ? resolve(port) : reject(new Error('OS did not provide a local port')));
    });
  });
}

function httpHealth(url, timeoutMs = 1500) {
  return new Promise((resolve) => {
    const req = http.get(url, { timeout: timeoutMs }, (res) => {
      res.resume();
      resolve(res.statusCode === 200);
    });
    req.on('timeout', () => { req.destroy(); resolve(false); });
    req.on('error', () => resolve(false));
  });
}

function spawnManagedProcess({ command, args, cwd, env, logPath, name }) {
  fs.mkdirSync(path.dirname(logPath), { recursive: true });
  const log = fs.createWriteStream(logPath, { flags: 'a' });
  const child = spawn(command, args, {
    cwd,
    env,
    windowsHide: true,
    detached: false,
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  child.stdout.on('data', (chunk) => log.write(`[${name}] ${chunk}`));
  child.stderr.on('data', (chunk) => log.write(`[${name}] ${chunk}`));
  child.on('close', () => log.end());
  child.on('error', (error) => log.write(`[${name}] process error: ${error.message}\n`));
  return child;
}

async function waitFor(check, label, timeoutMs, processRef) {
  const started = Date.now();
  let lastError = '';
  while (Date.now() - started < timeoutMs) {
    if (processRef && processRef.exitCode !== null) {
      throw new Error(`${label} stopped before readiness (exit code ${processRef.exitCode})`);
    }
    try {
      if (await check()) return;
    } catch (error) {
      lastError = error instanceof Error ? error.message : String(error);
    }
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
  throw new Error(`${label} readiness timeout${lastError ? `: ${lastError}` : ''}`);
}

function safeEnvPath(...parts) {
  return path.join(...parts);
}

async function startRuntime({ resourcesDir, dataDir, logsDir, onStatus }) {
  const bundle = safeEnvPath(resourcesDir, 'standalone-bundle');
  const python = safeEnvPath(bundle, 'python', 'python.exe');
  const java = safeEnvPath(bundle, 'jre', 'bin', 'java.exe');
  const jar = safeEnvPath(bundle, 'backend', 'office-ocr-backend-0.1.0.jar');
  const ocrRoot = safeEnvPath(bundle, 'ocr-service');
  const tesseract = safeEnvPath(bundle, 'tesseract', 'tesseract.exe');
  const models = safeEnvPath(bundle, 'paddlex');
  const required = [[python, 'bundled Python runtime'], [java, 'bundled Java runtime'], [jar, 'backend JAR'], [ocrRoot, 'OCR service']];
  for (const [target, label] of required) {
    if (!fs.existsSync(target)) throw new Error(`Missing ${label}: ${target}`);
  }

  fs.mkdirSync(dataDir, { recursive: true });
  fs.mkdirSync(logsDir, { recursive: true });
  const env = { ...process.env, OFFICE_OCR_STORAGE_DIR: dataDir, OFFICE_OCR_BIND_ADDRESS: '127.0.0.1', OFFICE_OCR_VERSION: '2.0.0' };
  const children = [];
  const stop = () => children.forEach((child) => {
    if (!child || child.exitCode !== null) return;
    if (process.platform === 'win32') {
      spawn('taskkill', ['/PID', String(child.pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
    } else {
      child.kill('SIGTERM');
    }
  });

  onStatus('Loading OCR Engine');
  const pythonPort = await findFreePort();
  const pythonEnv = {
    ...env,
    PYTHONHOME: safeEnvPath(bundle, 'python'),
    PYTHONPATH: ocrRoot,
    PADDLE_PDX_CACHE_HOME: models,
    TESSERACT_CMD: tesseract,
    TESSDATA_PREFIX: safeEnvPath(bundle, 'tesseract', 'tessdata'),
    PYTHONUNBUFFERED: '1',
  };
  const pythonProcess = spawnManagedProcess({
    command: python,
    args: ['-m', 'uvicorn', 'app.main:app', '--host', '127.0.0.1', '--port', String(pythonPort)],
    cwd: ocrRoot,
    env: pythonEnv,
    logPath: safeEnvPath(logsDir, 'python.log'),
    name: 'python',
  });
  children.push(pythonProcess);
  const pythonUrl = `http://127.0.0.1:${pythonPort}`;
  await waitFor(() => httpHealth(`${pythonUrl}/internal/health`), 'OCR engine', 120000, pythonProcess);

  onStatus('Initializing Database');
  const javaEnv = { ...env, OFFICE_OCR_PYTHON_URL: pythonUrl };
  const javaProcess = spawnManagedProcess({
    command: java,
    args: ['-jar', jar, '--server.address=127.0.0.1', '--server.port=0'],
    cwd: bundle,
    env: javaEnv,
    logPath: safeEnvPath(logsDir, 'java.log'),
    name: 'java',
  });
  children.push(javaProcess);

  let javaPort = null;
  let javaOutput = '';
  const captureJavaPort = (chunk) => {
    javaOutput = `${javaOutput}${chunk}`.slice(-16000);
    const match = javaOutput.match(/Tomcat started on port (\d+)/i) || javaOutput.match(/local\.server\.port[=: ]+(\d+)/i);
    if (match) javaPort = Number(match[1]);
  };
  javaProcess.stdout.on('data', captureJavaPort);
  javaProcess.stderr.on('data', captureJavaPort);
  await waitFor(() => javaPort ? httpHealth(`http://127.0.0.1:${javaPort}/api/health`) : false, 'Java backend', 120000, javaProcess);

  onStatus('Ready');
  return {
    javaUrl: `http://127.0.0.1:${javaPort}`,
    pythonUrl,
    children,
    stop,
  };
}

module.exports = { findFreePort, httpHealth, startRuntime };
