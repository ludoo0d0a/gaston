#!/usr/bin/env bash
# Play release guard: fail fast when GASTON_API_KEY is blank, malformed, or rejected by the Worker.
# Does not print the secret value. Safe to call from release-play.yml only —
# PR / debug CI must still build without the key.
set -euo pipefail

DEFAULT_BASE_URL="https://gaston-api.ludovic-valente.workers.dev"

if [ -z "${GASTON_API_KEY:-}" ]; then
  echo "::error::GASTON_API_KEY is missing or empty."
  echo "Set the repository GitHub Actions secret GASTON_API_KEY to the Worker APP_API_KEY."
  echo "Without it, Play builds ship with blank BuildConfig and Zone de danger corridors stay empty."
  exit 1
fi

# Trim surrounding whitespace (spaces, tabs, CR/LF) without echoing the value.
GASTON_API_KEY="$(printf '%s' "$GASTON_API_KEY" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')"
if [ -z "$GASTON_API_KEY" ]; then
  echo "::error::GASTON_API_KEY is blank after trimming whitespace."
  exit 1
fi

# Visible ASCII only (0x21-0x7E = '!' through '~'). Reject spaces, control chars, Unicode.
# LC_ALL=C required — otherwise locale collation makes the range match incorrectly.
if printf '%s' "$GASTON_API_KEY" | LC_ALL=C grep -q '[^!-~]'; then
  echo "::error::GASTON_API_KEY contains characters outside visible ASCII (0x21-0x7E)."
  echo "HTTP Authorization headers reject control chars, spaces, and non-ASCII (e.g. masked bullets)."
  echo "Re-set the GitHub secret with a clean key value (value not shown)."
  exit 1
fi

BASE_URL="${GASTON_API_BASE_URL:-}"
BASE_URL="$(printf '%s' "$BASE_URL" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')"
if [ -z "$BASE_URL" ]; then
  BASE_URL="$DEFAULT_BASE_URL"
  echo "GASTON_API_BASE_URL blank — using default Worker URL (value not a secret)."
fi
BASE_URL="${BASE_URL%/}"
MANIFEST_URL="${BASE_URL}/v1/tiles/manifest"

echo "GASTON_API_KEY is present and visible-ASCII (value not shown)."
echo "Checking Worker acceptance via GET /v1/tiles/manifest …"

# Probe the Worker. Never print the Authorization header or response body (may echo auth errors).
# Temporary network / 5xx: retry then warn without blocking the release.
# 401/403: fail the release — key is not accepted by APP_API_KEY on the Worker.
probe_manifest() {
  local http_code
  # curl -w still prints 000 on connect failure; do not append another 000 via || echo.
  http_code="$(
    curl -sS -o /dev/null -w '%{http_code}' \
      --connect-timeout 10 --max-time 30 \
      -H "Authorization: Bearer ${GASTON_API_KEY}" \
      "$MANIFEST_URL" 2>/dev/null
  )" || true
  if [ -z "$http_code" ]; then
    http_code="000"
  fi
  printf '%s' "$http_code"
}

MAX_ATTEMPTS=3
code="000"
attempt=1
while [ "$attempt" -le "$MAX_ATTEMPTS" ]; do
  code="$(probe_manifest)"
  case "$code" in
    401|403)
      echo "Worker rejected GASTON_API_KEY (HTTP ${code}) on /v1/tiles/manifest."
      if [ "${GASTON_SYNC_WORKER_APP_API_KEY:-}" = "1" ]; then
        echo "GASTON_SYNC_WORKER_APP_API_KEY=1 — syncing GitHub secret → Worker APP_API_KEY, then rechecking."
        SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
        # shellcheck disable=SC1091
        bash "$SCRIPT_DIR/sync-gaston-api-key-to-worker.sh"
        exit $?
      fi
      echo "::error::Worker rejected GASTON_API_KEY (HTTP ${code}) on /v1/tiles/manifest."
      echo "The GitHub secret is non-empty but does not match the Worker secret APP_API_KEY"
      echo "(or the Worker is misconfigured). Fix the key before releasing — corridors would stay empty."
      echo "Do not paste the key into logs. Enable sync via GASTON_SYNC_WORKER_APP_API_KEY=1"
      echo "(release-play.yml) to copy GASTON_API_KEY → Worker APP_API_KEY with existing CF secrets."
      exit 1
      ;;
    200|204|304)
      echo "Worker accepted the key (HTTP ${code})."
      exit 0
      ;;
    000|500|501|502|503|504|505|506|507|508|509|510|511)
      echo "Transient Worker probe failure (HTTP ${code}), attempt ${attempt}/${MAX_ATTEMPTS}."
      if [ "$attempt" -lt "$MAX_ATTEMPTS" ]; then
        sleep $((attempt * 2))
      fi
      ;;
    *)
      # Other 4xx (e.g. 404 if route missing) — treat as hard failure for release safety.
      if [ "$code" -ge 400 ] 2>/dev/null && [ "$code" -lt 500 ] 2>/dev/null; then
        echo "::error::Unexpected Worker response HTTP ${code} on /v1/tiles/manifest."
        echo "Check GASTON_API_BASE_URL and that the gaston-api Worker is deployed."
        exit 1
      fi
      # Treat other statuses (incl. empty) as transient.
      echo "Transient Worker probe failure (HTTP ${code}), attempt ${attempt}/${MAX_ATTEMPTS}."
      if [ "$attempt" -lt "$MAX_ATTEMPTS" ]; then
        sleep $((attempt * 2))
      fi
      ;;
  esac
  attempt=$((attempt + 1))
done

echo "::warning::Could not verify GASTON_API_KEY against the Worker after ${MAX_ATTEMPTS} attempts (last HTTP ${code})."
echo "Continuing release — network/5xx may be transient. Corridors may fail on device if the key is wrong."
exit 0
