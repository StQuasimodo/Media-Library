#!/usr/bin/env bash
# Test-fixture tooling only; never bundled with either application.
set -euo pipefail
if ! command -v ffmpeg >/dev/null 2>&1 || ! command -v ffprobe >/dev/null 2>&1; then
  sudo -n apt-get update -qq
  sudo -n apt-get install -yq --no-install-recommends ffmpeg
fi
ffmpeg -version | sed -n '1p'
encoders=$(ffmpeg -hide_banner -encoders)
for encoder in libx264 libx265 aac mov_text; do
  grep -Eq "[[:space:]]$encoder[[:space:]]" <<< "$encoders"
done
