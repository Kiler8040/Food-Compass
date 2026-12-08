#!/bin/bash
# Starts the Food Compass iPhone (web) version in Docker and prints the address + QR code for visitors.
#   ./start.sh          public HTTPS address through a Cloudflare quick tunnel (phones on any network)
#   ./start.sh --local  only this computer / local network (http://<this Mac's IP>:8080)
set -euo pipefail
cd "$(dirname "$0")"

if ! docker info >/dev/null 2>&1; then
  echo "Docker is not running. Start Docker Desktop and try again."; exit 1
fi

# Both images are public. Pull them without Docker Desktop's keychain helper, which can hang
# while Docker Desktop is still starting.
ANON=$(mktemp -d); echo '{}' > "$ANON/config.json"
HOST=$(docker context inspect --format '{{.Endpoints.docker.Host}}' 2>/dev/null || true)
for img in nginx:1.27-alpine cloudflare/cloudflared:latest; do
  docker image inspect "$img" >/dev/null 2>&1 || DOCKER_CONFIG="$ANON" DOCKER_HOST="$HOST" docker pull -q "$img"
done
rm -rf "$ANON"

if [ "${1:-}" = "--local" ]; then
  docker compose up -d --build web
  IP=$(ipconfig getifaddr en0 2>/dev/null || echo localhost)
  URL="http://$IP:8080"
else
  # Remember when this start began: an old tunnel container keeps the logs (and addresses) of
  # earlier runs, and only the address from this run is valid.
  SINCE=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  docker compose --profile public up -d --build --force-recreate tunnel
  echo "Waiting for the public address…"
  URL=""
  for _ in $(seq 1 40); do
    URL=$(docker logs --since "$SINCE" foodcompass-tunnel 2>&1 | grep -Eo 'https://[a-z0-9-]+\.trycloudflare\.com' | tail -1 || true)
    [ -n "$URL" ] && break
    sleep 1
  done
  if [ -z "$URL" ]; then
    echo "No public address yet. Check: docker logs foodcompass-tunnel"; exit 1
  fi
  # A new trycloudflare name takes a few seconds to exist. Ask Cloudflare's own DNS until it does:
  # if this Mac (or the network's DNS) asks too early, it remembers "no such name" for a minute.
  HOSTNAME=${URL#https://}
  for _ in $(seq 1 30); do
    [ -n "$(dig +short "$HOSTNAME" @1.1.1.1 2>/dev/null)" ] && break
    sleep 1
  done
  sleep 3
fi

echo
echo "  Food Compass demo is running"
echo "  Visitors:   $URL"
echo "  Projector:  $URL/qr.html"
echo "  This Mac:   http://localhost:8080"
echo
if command -v qrencode >/dev/null; then
  qrencode -t ANSIUTF8 -m 1 "$URL/"
  qrencode -o qr-code.png -s 16 -m 2 "$URL/" && echo "QR code saved as qr-code.png"
fi

# The public address only lives while this Mac is awake and online: if the Mac sleeps, Cloudflare
# drops the quick tunnel and the address (and the QR code) stops working. Keep it awake until
# ./stop.sh. Closing the lid still puts it to sleep.
if [ -f .caffeinate.pid ]; then kill "$(cat .caffeinate.pid)" 2>/dev/null || true; fi
nohup caffeinate -dims >/dev/null 2>&1 &
echo $! > .caffeinate.pid
echo
echo "  This Mac stays awake until ./stop.sh. Keep the lid open and the charger in."
open "$URL/qr.html" 2>/dev/null || true
