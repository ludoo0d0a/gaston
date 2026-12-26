#!/usr/bin/env bash
# Attach gaston-radars.geoking.fr to the Cloudflare Pages project + ensure DNS CNAME.
# Idempotent. Prefer CLOUDFLARE_RADAR_API_TOKEN (DNS Edit + Pages); else CLOUDFLARE_API_TOKEN.
set -euo pipefail

CF_ACCOUNT_ID="${CLOUDFLARE_ACCOUNT_ID:?CLOUDFLARE_ACCOUNT_ID required}"
CF_API_TOKEN="${CLOUDFLARE_RADAR_API_TOKEN:-${CLOUDFLARE_API_TOKEN:-}}"
if [[ -z "${CF_API_TOKEN}" ]]; then
  echo "error: CLOUDFLARE_RADAR_API_TOKEN or CLOUDFLARE_API_TOKEN required" >&2
  exit 1
fi
PROJECT="${RADAR_MAP_PAGES_PROJECT:-gaston-radars}"
DOMAIN="${RADAR_MAP_HOST:-gaston-radars.geoking.fr}"
ZONE_NAME="${RADAR_MAP_ZONE:-geoking.fr}"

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
else
  echo "ℹ Attaching custom domain…"
  resp="$(api POST "accounts/${CF_ACCOUNT_ID}/pages/projects/${PROJECT}/domains" \
    "$(jq -nc --arg name "${DOMAIN}" '{name:$name}')")"
  if jq -e '.success == true' <<<"${resp}" >/dev/null 2>&1; then
    echo "✓ Domain attached: $(jq -r '.result.name // empty' <<<"${resp}")"
    echo "  Status: $(jq -r '.result.status // empty' <<<"${resp}")"
  else
    echo "❌ Failed to attach domain:" >&2
    jq . <<<"${resp}" >&2 || echo "${resp}" >&2
    exit 1
  fi
fi

# Ensure DNS CNAME (Pages often leaves status=pending until the record exists).
zone_json="$(api GET "zones?name=${ZONE_NAME}&account.id=${CF_ACCOUNT_ID}")"
zone_id="$(jq -r '.result[0].id // empty' <<<"${zone_json}")"
if [[ -z "${zone_id}" ]]; then
  echo "⚠ Could not resolve zone ${ZONE_NAME} — add CNAME manually:"
  echo "  ${DOMAIN} → ${PROJECT}.pages.dev (proxied)"
  exit 0
fi

echo "ℹ Zone ${ZONE_NAME}=${zone_id}"
records="$(api GET "zones/${zone_id}/dns_records?name=${DOMAIN}&type=CNAME")"
rec_id="$(jq -r '.result[0].id // empty' <<<"${records}")"
target="${PROJECT}.pages.dev"
body="$(jq -nc --arg name "${DOMAIN}" --arg content "${target}" \
  '{type:"CNAME",name:$name,content:$content,ttl:1,proxied:true}')"

if [[ -n "${rec_id}" ]]; then
  current="$(jq -r '.result[0].content // empty' <<<"${records}")"
  if [[ "${current}" == "${target}" ]]; then
    echo "✓ DNS CNAME already ${DOMAIN} → ${target}"
  else
    echo "ℹ Updating CNAME ${DOMAIN} → ${target} (was ${current})"
    api PUT "zones/${zone_id}/dns_records/${rec_id}" "${body}" >/dev/null
    echo "✓ DNS updated"
  fi
else
  echo "ℹ Creating CNAME ${DOMAIN} → ${target}"
  create="$(api POST "zones/${zone_id}/dns_records" "${body}")"
  if jq -e '.success == true' <<<"${create}" >/dev/null 2>&1; then
    echo "✓ DNS CNAME created"
  else
    echo "⚠ DNS create failed (token may lack Zone DNS Edit):" >&2
    jq -c '.errors // .' <<<"${create}" >&2 || true
    echo "  Manual: ${DOMAIN} CNAME ${target} (proxied) in zone ${ZONE_NAME}"
  fi
fi
