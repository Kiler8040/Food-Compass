#!/bin/bash
# Stops the Food Compass demo site (web server and public tunnel).
cd "$(dirname "$0")"
docker compose --profile public down
# Let the Mac sleep again (start.sh kept it awake).
if [ -f .caffeinate.pid ]; then kill "$(cat .caffeinate.pid)" 2>/dev/null || true; rm -f .caffeinate.pid; fi
