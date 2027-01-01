#!/usr/bin/env bash
set -euo pipefail

mkdir -p .harness/tv-regression
log_file=".harness/tv-regression/fixture-server.log"

ports_ready() {
  python3 - <<'PY'
import socket, sys
for port in (8765, 443):
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=1.0):
            pass
    except OSError:
        sys.exit(1)
sys.exit(0)
PY
}

if ports_ready; then
  exit 0
fi

# Some GitHub-hosted Ubuntu runners have a pre-installed service bound to 443.
# Clear any non-fixture listeners on 443/8765 before starting the isolated fixture.
sudo fuser -k 443/tcp 8765/tcp >/dev/null 2>&1 || true
sleep 0.5

sudo setsid nohup python3 scripts/tv-regression-server.py serve >> "$log_file" 2>&1 < /dev/null &

for _ in $(seq 1 80); do
  if ports_ready; then
    exit 0
  fi
  sleep 0.25
done

echo "[tv-fixture-server] failed to listen on 127.0.0.1:8765 and 127.0.0.1:443" >&2
if [ -f "$log_file" ]; then
  tail -n 60 "$log_file" >&2 || true
fi
exit 1
