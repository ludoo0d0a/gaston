#!/usr/bin/env bash
# Copy GitHub secret GASTON_API_KEY → Cloudflare Worker secret APP_API_KEY (gaston-api).
# Intended for Play release only, after format validation, and only when the Worker
# rejected the key (401/403). Does not print the key.
#
# Required env (existing repo secrets — no new secrets):
#   GASTON_API_KEY
#   CLOUDFLARE_API_TOKEN   (use CLOUDFLARE_RADAR_API_TOKEN from the workflow)
#   CLOUDFLARE_ACCOUNT_ID
#
# Optional:
#   GASTON_WORKER_NAME   (default: gaston-api)
#   GASTON_API_BASE_URL  (for post-sync recheck; blank → default workers.dev URL)
set -euo pipefail

DEFAULT_BASE_URL="https://gaston-api.ludovic-valente.workers.dev"
WORKER_NAME="${GASTON_WORKER_NAME:-gaston-api}"

if [ -z "${GASTON_API_KEY:-}" ]; then
  echo "::error::GASTON_API_KEY missing — cannot sync Worker APP_API_KEY."
  exit 1
fi
if [ -z "${CLOUDFLARE_API_TOKEN:-}" ]; then
  echo "::error::CLOUDFLARE_API_TOKEN missing — cannot sync Worker APP_API_KEY."
  echo "Pass secrets.CLOUDFLARE_RADAR_API_TOKEN as CLOUDFLARE_API_TOKEN (no new secrets)."
  exit 1
fi
if [ -z "${CLOUDFLARE_ACCOUNT_ID:-}" ]; then
  echo "::error::CLOUDFLARE_ACCOUNT_ID missing — cannot sync Worker APP_API_KEY."
  exit 1
fi

GASTON_API_KEY="$(printf '%s' "$GASTON_API_KEY" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')"
if [ -z "$GASTON_API_KEY" ] || printf '%s' "$GASTON_API_KEY" | LC_ALL=C grep -q '[^!-~]'; then
  echo "::error::Refusing to sync a blank or non-visible-ASCII GASTON_API_KEY."
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
BACKEND_DIR="$ROOT/backend"

if [ ! -f "$BACKEND_DIR/package.json" ]; then
  echo "::error::backend/package.json missing — cannot run wrangler."
  exit 1
fi

echo "Syncing GASTON_API_KEY → Worker ${WORKER_NAME} secret APP_API_KEY (value not shown)…"
echo "Consumers of APP_API_KEY that will see the new value immediately:"
echo "  - Mobile app Bearer auth (BuildConfig.GASTON_API_KEY ↔ this secret)"
echo "  - GET /v1/radar-roads (corridor approaches)"
echo "  - GET /v1/tiles/manifest + /v1/tiles/{cell} (radar tiles)"
echo "  - GET /v1/stations/fuel-fr/* and IRVE tile routes gated by requireAppOrWebDataAccess"
echo "  - Toll estimate backend routes using requireApiKey / hasValidAppApiKey"
echo "  - backend/scripts/ops/smoke-remote.sh and local .dev.vars tooling"
echo "Not affected: admin Access JWT routes, WEB_MAP_API_KEY / public radar-map proxy."

cd "$BACKEND_DIR"
if [ ! -d node_modules/wrangler ]; then
  echo "Installing backend npm deps for wrangler…"
  npm ci --ignore-scripts
fi

# Pipe key without echoing; wrangler reads secret from stdin.
# --name ensures we target the gaston-api Worker even if config drifts.
if ! printf '%s' "$GASTON_API_KEY" | npx wrangler secret put APP_API_KEY --name "$WORKER_NAME"; then
  echo "::error::wrangler secret put APP_API_KEY failed (token permissions or account?)."
  echo "Token needs Workers Scripts:Edit for ${WORKER_NAME}. Key value was not printed."
  exit 1
fi

echo "Worker secret updated. Rechecking GET /v1/tiles/manifest…"
BASE_URL="${GASTON_API_BASE_URL:-}"
BASE_URL="$(printf '%s' "$BASE_URL" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')"
if [ -z "$BASE_URL" ]; then
  BASE_URL="$DEFAULT_BASE_URL"
fi
BASE_URL="${BASE_URL%/}"
MANIFEST_URL="${BASE_URL}/v1/tiles/manifest"

# Secret put can take a short moment to propagate.
sleep 2
code="000"
for attempt in 1 2 3; do
  code="$(
    curl -sS -o /dev/null -w '%{http_code}' \
      --connect-timeout 10 --max-time 30 \
      -H "Authorization: Bearer ${GASTON_API_KEY}" \
      "$MANIFEST_URL" 2>/dev/null
  )" || true
  if [ -z "$code" ]; then code="000"; fi
  case "$code" in
    200|204|304)
      echo "Post-sync probe OK (HTTP ${code})."
      exit 0
      ;;
    401|403)
      echo "Post-sync still rejected (HTTP ${code}), attempt ${attempt}/3…"
      sleep $((attempt * 2))
      ;;
    *)
      echo "Post-sync transient HTTP ${code}, attempt ${attempt}/3…"
      sleep $((attempt * 2))
      ;;
  esac
done

echo "::error::After syncing APP_API_KEY, Worker still did not accept the key (last HTTP ${code})."
echo "Check CLOUDFLARE_RADAR_API_TOKEN scope and that ${WORKER_NAME} is the production Worker."
exit 1
