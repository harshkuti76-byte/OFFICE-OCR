"""Local sample replay. Prints field statuses only. Start the two local services first."""
from contextlib import ExitStack
import argparse
import hashlib
from pathlib import Path
import time

import requests


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--name-contains", required=True)
    parser.add_argument("--port", type=int, default=8080)
    args = parser.parse_args()
    paths = {}
    for path in args.directory.rglob("*.pdf"):
        if args.name_contains.casefold() in path.name.casefold():
            paths.setdefault(hashlib.sha256(path.read_bytes()).digest(), path)
    if not paths:
        raise SystemExit("No matching samples")
    client = requests.Session()
    client.trust_env = False
    base = f"http://127.0.0.1:{args.port}/api/sessions"
    response = client.post(base, timeout=60)
    response.raise_for_status()
    session = response.json()
    base += "/" + session["session_id"]
    client.headers["X-Session-Token"] = session["access_token"]
    with ExitStack() as stack:
        files = [("files", (p.name, stack.enter_context(p.open("rb")), "application/pdf")) for p in paths.values()]
        client.post(base + "/documents", files=files, timeout=180).raise_for_status()
    client.post(base + "/process", timeout=60).raise_for_status()
    print("Uploaded", len(paths), "unique PDFs", flush=True)
    deadline = time.monotonic() + 1800
    while time.monotonic() < deadline:
        response = client.get(base + "/progress", timeout=60)
        response.raise_for_status()
        status = response.json()["status"]
        if status in {"FAILED", "CANCELLED"}:
            raise SystemExit(status)
        if status in {"READY_FOR_EXPORT", "REVIEW_REQUIRED", "COMPLETED"}:
            break
        time.sleep(4)
    else:
        raise SystemExit("Timed out waiting for review")
    def result(path):
        response = client.get(base + path, timeout=60)
        response.raise_for_status()
        return response.json()
    print("Review status", status)
    groups = result("/guarantors")
    for field in result("/fields")["fields"] + groups["g1_fields"] + groups["g2_fields"]:
        print(field["fieldCode"], field["status"], "populated" if field["value"] else "empty")


if __name__ == "__main__":
    main()
