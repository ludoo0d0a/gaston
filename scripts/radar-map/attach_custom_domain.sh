#!/usr/bin/env bash
# Attach gaston-radars.geoking.fr to the Cloudflare Pages project.
# Idempotent. Requires CLOUDFLARE_API_TOKEN + CLOUDFLARE_ACCOUNT_ID.
set -euo pipefail

CF_ACCOUNT_ID="${CLOUDFLARE_ACCOUNT_ID:?CLOUDFLARE_ACCOUNT_ID required}"
CF_API_TOKEN="${CLOUDFLARE_API_TOKEN:?CLOUDFLARE_API_TOKEN required}"
PROJECT="${RADAR_MAP_PAGES_PROJECT:-gaston-radars}"
DOMAIN="${RADAR_MAP_HOST:-gaston-radars.geoking.fr}"

api() {
  local method="$1" path="$2" body="${3:-}"
  if [[ -n "${body}" ]]; then
    curl -sS -X "${method}" \
      -H "Authorization: Bearer ${CF_API_TOKEN}" \
      -H "Content-Type: application/json" \
      --data "${body}" \
      "https://api.cloudflare.com/client/v4/${path}"
  else
    curl -sS -X "${method}" \
      -H "Authorization: Bearer ${CF_API_TOKEN}" \
      "https://api.cloudflare.com/client/v4/${path}"
  fi
}

echo "ℹ Pages project=${PROJECT} domain=${DOMAIN}"

existing="$(api GET "accounts/${CF_ACCOUNT_ID}/pages/projects/${PROJECT}/domains")"
if jq -e --arg d "${DOMAIN}" '.result[]? | select(.name == $d)' <<<"${existing}" >/dev/null 2>&1; then
  status="$(jq -r --arg d "${DOMAIN}" '.result[] | select(.name == $d) | .status // "unknown"' <<<"${existing}")"
  echo "✓ Domain already attached (status=${status})"
  exit 0
fi

echo "ℹ Attaching custom domain…"
resp="$(api POST "accounts/${CF_ACCOUNT_ID}/pages/projects/${PROJECT}/domains" \
  "$(jq -nc --arg name "${DOMAIN}" '{name:$name}')")"

if jq -e '.success == true' <<<"${resp}" >/dev/null 2>&1; then
  echo "✓ Domain attached: $(jq -r '.result.name // empty' <<<"${resp}")"
  echo "  Status: $(jq -r '.result.status // empty' <<<"${resp}")"
  echo "  DNS: Cloudflare should CNAME ${DOMAIN} → ${PROJECT}.pages.dev (zone geoking.fr)"
  exit 0
fi

echo "❌ Failed to attach domain:" >&2
jq . <<<"${resp}" >&2 || echo "${resp}" >&2
exit 1
