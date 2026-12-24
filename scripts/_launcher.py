"""Windows process launcher for Office-OCR (Python OCR :8000 -> Java :8080 -> React :5173)."""

from __future__ import annotations

import os
import shutil
import socket
import subprocess
import sys
import time
import urllib.request
from pathlib import Path


def _is_pid_running(pid: int) -> bool:
    res = subprocess.run(["tasklist", "/FI", f"PID eq {pid}"], capture_output=True, text=True)
    return str(pid) in res.stdout


def _is_port_listening(host: str, port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.settimeout(0.5)
        return sock.connect_ex((host, port)) == 0


def _wait_http(url: str, timeout_sec: int = 30) -> bool:
    deadline = time.time() + timeout_sec
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=2) as r:
                if r.status == 200:
                    return True
        except Exception:
            time.sleep(0.5)
    return False


def _spawn(cmd: list[str], cwd: Path, log_path: Path, pid_path: Path, env: dict[str, str]) -> int:
    flags = subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.DETACHED_PROCESS
    with open(log_path, "ab") as log_file:
        proc = subprocess.Popen(
            cmd,
            cwd=str(cwd),
            stdout=log_file,
            stderr=log_file,
            stdin=subprocess.DEVNULL,
            creationflags=flags,
            env=env,
        )
    pid_path.write_text(str(proc.pid), encoding="utf-8")
    return proc.pid


def _find_java_exe(env: dict[str, str]) -> str | None:
    jh = env.get("JAVA_HOME")
    if jh:
        cand = Path(jh) / "bin" / "java.exe"
        if cand.exists():
            return str(cand)
    found = shutil.which("java")
    if found:
        return found
    for base in [Path(r"C:\Program Files\Java\jdk-21.0.10+7\bin\java.exe"), Path(r"C:\Program Files\Java\jdk-23\bin\java.exe")]:
        if base.exists():
            return str(base)
    return None


def main() -> int:
    root = Path(__file__).resolve().parents[1]
    host = "127.0.0.1"
    ocr_port = 8000
    java_port = 8080
    frontend_port = 5173

    pid_dir = root / "storage" / ".pids"
    pid_dir.mkdir(parents=True, exist_ok=True)
    env = os.environ.copy()

    # 1. Start Python OCR-Service (:8000)
    ocr_pid_file = pid_dir / "ocr.pid"
    venv_python = root / ".venv" / "Scripts" / "python.exe"
    if not (ocr_pid_file.exists() and _is_pid_running(int(ocr_pid_file.read_text().strip()))):
        if not _is_port_listening(host, ocr_port):
            print(f"Starting Python OCR-Service on http://{host}:{ocr_port} ...")
            pid = _spawn(
                [str(venv_python), "-m", "uvicorn", "app.main:app", "--host", host, "--port", str(ocr_port)],
                cwd=root / "OCR-Service",
                log_path=pid_dir / "ocr.log",
                pid_path=ocr_pid_file,
                env=env,
            )
            print(f"OCR-Service started (PID {pid}).")
        if not _wait_http(f"http://{host}:{ocr_port}/internal/health", 60):
            print("[ERROR] Python OCR-Service failed health check.", file=sys.stderr)
            return 1
    else:
        print("[INFO] Python OCR-Service is already running.")

    # 2. Start Java Spring Boot Backend (:8080)
    java_pid_file = pid_dir / "java.pid"
    jar_path = root / "Backend" / "target" / "office-ocr-backend-0.1.0.jar"
    java_exe = _find_java_exe(env)
    if not java_exe:
        print("[ERROR] Java 17+ executable not found.", file=sys.stderr)
        return 1
    if not jar_path.exists():
        print(f"[ERROR] Packaged JAR not found at {jar_path}. Build Backend first.", file=sys.stderr)
        return 1

    if not (java_pid_file.exists() and _is_pid_running(int(java_pid_file.read_text().strip()))):
        if not _is_port_listening(host, java_port):
            print(f"Starting Java Spring Boot Backend on http://{host}:{java_port} ...")
            pid = _spawn(
                [java_exe, "-jar", str(jar_path)],
                cwd=root / "Backend",
                log_path=pid_dir / "java.log",
                pid_path=java_pid_file,
                env=env,
            )
            print(f"Java Backend started (PID {pid}).")
        if not _wait_http(f"http://{host}:{java_port}/api/health", 45):
            print("[ERROR] Java Spring Boot Backend failed health check.", file=sys.stderr)
            return 1
    else:
        print("[INFO] Java Spring Boot Backend is already running.")

    # 3. Start React Vite Frontend (:5173)
    fe_pid_file = pid_dir / "frontend.pid"
    if not (fe_pid_file.exists() and _is_pid_running(int(fe_pid_file.read_text().strip()))):
        if not _is_port_listening(host, frontend_port):
            npm_exe = shutil.which("npm.cmd") or shutil.which("npm")
            if not npm_exe:
                print("[ERROR] npm not found in PATH.", file=sys.stderr)
                return 1
            print(f"Starting React Frontend on http://{host}:{frontend_port} ...")
            pid = _spawn(
                [npm_exe, "run", "dev", "--", "--host", host, "--port", str(frontend_port)],
                cwd=root / "frontend",
                log_path=pid_dir / "frontend.log",
                pid_path=fe_pid_file,
                env=env,
            )
            print(f"Frontend started (PID {pid}).")
    else:
        print("[INFO] React Frontend is already running.")

    print()
    print("=== Office-OCR Started ===")
    print(f"Frontend UI : http://{host}:{frontend_port}")
    print(f"Java API    : http://{host}:{java_port}/api/health")
    print(f"Python OCR  : http://{host}:{ocr_port}/internal/health")
    print(r"Use scripts\stop.bat to stop only Office-OCR processes.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
