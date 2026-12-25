#!/usr/bin/env bash
# Cloudflare Access for https://gaston-radars.geoking.fr
#
# Mirrors Scora analytics (analytics.scorawatch.com):
#   - Same Zero Trust org / team domain (scora.cloudflareaccess.com)
#   - Same allowlist email(s) / Access group when present
#   - No app-level login — Access is the security boundary
#
# Usage:
#   ./scripts/radar-map/cloudflare_access.sh --check
#   ./scripts/radar-map/cloudflare_access.sh --yes
#
# Needs CLOUDFLARE_RADAR_API_TOKEN (preferred) or CLOUDFLARE_API_TOKEN
# with Access Apps/Policies Edit + CLOUDFLARE_ACCOUNT_ID
# in the environment or local.properties.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
LP="${ROOT}/local.properties"

AUTO_YES=0
CHECK_ONLY=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --yes|-y) AUTO_YES=1; shift ;;
    --check|--check-only) CHECK_ONLY=1; shift ;;
    -h|--help)
      sed -n '2,16p' "$0"
      exit 0
      ;;
    *) echo "Unknown option: $1" >&2; exit 1 ;;
  esac
done

local_prop() {
  local key="$1"
  [[ -f "${LP}" ]] || return 0
  grep "^${key}=" "${LP}" 2>/dev/null | cut -d= -f2- || true
}

log() { printf 'ℹ %s\n' "$*"; }
ok() { printf '✓ %s\n' "$*"; }
warn() { printf '⚠ %s\n' "$*" >&2; }
fail() { printf '❌ %s\n' "$*" >&2; }

CF_ACCOUNT_ID="${CLOUDFLARE_ACCOUNT_ID:-$(local_prop CLOUDFLARE_ACCOUNT_ID)}"
# Prefer dedicated radar token (Access + DNS + Pages); fall back to generic API token.
CF_API_TOKEN="${CLOUDFLARE_RADAR_API_TOKEN:-${CLOUDFLARE_API_TOKEN:-$(local_prop CLOUDFLARE_RADAR_API_TOKEN)}}"
if [[ -z "${CF_API_TOKEN}" ]]; then
  CF_API_TOKEN="$(local_prop CLOUDFLARE_API_TOKEN)"
fi
CF_PROJECT="${RADAR_MAP_PAGES_PROJECT:-gaston-radars}"
SITE_HOST="${RADAR_MAP_HOST:-gaston-radars.geoking.fr}"
SITE_URL="https://${SITE_HOST}"
# Analytics reference app (same account / Zero Trust org).
ANALYTICS_HOST="${ANALYTICS_ACCESS_HOST:-analytics.scorawatch.com}"

# Apex pages.dev is NOT covered by the *.project.pages.dev wildcard — protect both.
ACCESS_HOSTNAMES=(
  "${SITE_HOST}"
  "${CF_PROJECT}.pages.dev"
  "*.${CF_PROJECT}.pages.dev"
)

CF_API_LAST_ERRORS=""

cf_api() {
  local method="$1" path="$2" body="${3:-}" tmp code
  CF_API_LAST_ERRORS=""
  [[ -n "${CF_API_TOKEN}" && -n "${CF_ACCOUNT_ID}" ]] || return 1
  tmp="$(mktemp)"
  if [[ -n "${body}" ]]; then
    code="$(curl -sS -o "${tmp}" -w '%{http_code}' \
      -X "${method}" \
      -H "Authorization: Bearer ${CF_API_TOKEN}" \
      -H "Content-Type: application/json" \
      --data "${body}" \
      "https://api.cloudflare.com/client/v4/${path}" 2>/dev/null || echo "000")"
  else
    code="$(curl -sS -o "${tmp}" -w '%{http_code}' \
      -X "${method}" \
      -H "Authorization: Bearer ${CF_API_TOKEN}" \
      "https://api.cloudflare.com/client/v4/${path}" 2>/dev/null || echo "000")"
  fi
  if [[ ! "${code}" =~ ^2 ]]; then
    if jq -e . >/dev/null 2>&1 <"${tmp}"; then
      CF_API_LAST_ERRORS="$(jq -r '[.errors[]?.message // empty] | join("; ")' <"${tmp}" 2>/dev/null || true)"
      jq -c '.errors // .messages // .' <"${tmp}" >&2 2>/dev/null || cat "${tmp}" >&2
    else
      CF_API_LAST_ERRORS="HTTP ${code}"
    fi
    rm -f "${tmp}"
    return 1
  fi
  cat "${tmp}"
  rm -f "${tmp}"
}

resolve_access_emails() {
  local raw e
  raw="$(local_prop DASHBOARD_ACCESS_EMAILS)"
  [[ -z "${raw}" ]] && raw="$(local_prop RADAR_MAP_ACCESS_EMAILS)"
  [[ -z "${raw}" ]] && raw="ludovic.valente@gmail.com"
  IFS=',' read -ra emails <<< "${raw}"
  for e in "${emails[@]}"; do
    e="$(printf '%s' "${e}" | xargs)"
    [[ -n "${e}" ]] && printf '%s\n' "${e}"
  done
}

list_access_apps() {
  cf_api GET "accounts/${CF_ACCOUNT_ID}/access/apps?per_page=100"
}

find_access_app_id() {
  local domain="$1" apps_json
  apps_json="$(list_access_apps 2>/dev/null || true)"
  [[ -n "${apps_json}" ]] || return 1
  jq -r --arg domain "${domain}" '
    .result[]? | select(.domain == $domain) | .id // empty
  ' <<<"${apps_json}" 2>/dev/null | head -1
}

# Prefer Access group(s) already used by the analytics app policy.
resolve_include_from_analytics() {
  local app_id policies
  app_id="$(find_access_app_id "${ANALYTICS_HOST}" 2>/dev/null || true)"
  [[ -n "${app_id}" ]] || return 1
  policies="$(cf_api GET "accounts/${CF_ACCOUNT_ID}/access/apps/${app_id}/policies" 2>/dev/null || true)"
  [[ -n "${policies}" ]] || return 1
  # First allow policy include list (groups and/or emails).
  jq -c '
    [.result[]? | select(.decision == "allow") | .include // []]
    | first // empty
    | select(type == "array" and length > 0)
  ' <<<"${policies}" 2>/dev/null
}

build_email_include_json() {
  jq -nc --args '$ARGS.positional | map({email:{email:.}})' "$@"
}

ensure_access_app() {
  local domain="$1" app_id name
  name="Gaston radars — ${domain}"
  app_id="$(find_access_app_id "${domain}" 2>/dev/null || true)"
  if [[ -n "${app_id}" ]]; then
    ok "Access app exists for ${domain}" >&2
    printf '%s' "${app_id}"
    return 0
  fi
  [[ "${CHECK_ONLY}" -eq 1 ]] && return 1
  log "Creating Access app for ${domain}…" >&2
  app_id="$(cf_api POST "accounts/${CF_ACCOUNT_ID}/access/apps" "$(jq -nc \
    --arg name "${name}" \
    --arg domain "${domain}" \
    '{
      name: $name,
      domain: $domain,
      type: "self_hosted",
      session_duration: "24h"
    }')" | jq -r '.result.id // empty')"
  [[ -n "${app_id}" ]] || return 1
  ok "Created Access app ${app_id} (${domain})" >&2
  printf '%s' "${app_id}"
}

include_matches() {
  local policies_json="$1" expected_include="$2"
  jq -e --argjson expected "${expected_include}" '
    [.result[]? | select(.decision == "allow") | .include // []] as $pols
    | ($pols | length) == 1
    and ($pols[0] | sort_by(tostring)) == ($expected | sort_by(tostring))
  ' <<<"${policies_json}" >/dev/null 2>&1
}

ensure_allow_policy() {
  local app_id="$1" include_json="$2"
  local policies_json body policy_id

  policies_json="$(cf_api GET "accounts/${CF_ACCOUNT_ID}/access/apps/${app_id}/policies" 2>/dev/null || true)"
  if [[ -n "${policies_json}" ]] && include_matches "${policies_json}" "${include_json}"; then
    ok "Allow policy OK (mirrors analytics / allowlist)" >&2
    return 0
  fi

  [[ "${CHECK_ONLY}" -eq 1 ]] && return 1

  body="$(jq -nc \
    --argjson include "${include_json}" \
    '{
      name: "Allow analytics access",
      decision: "allow",
      precedence: 1,
      include: $include
    }')"

  policy_id="$(jq -r '.result[]? | select(.decision == "allow") | .id // empty' <<<"${policies_json}" 2>/dev/null | head -1)"
  if [[ -n "${policy_id}" ]]; then
    log "Updating allow policy on app ${app_id}…" >&2
    cf_api PUT "accounts/${CF_ACCOUNT_ID}/access/apps/${app_id}/policies/${policy_id}" "${body}" >/dev/null
  else
    log "Creating allow policy on app ${app_id}…" >&2
    cf_api POST "accounts/${CF_ACCOUNT_ID}/access/apps/${app_id}/policies" "${body}" >/dev/null
  fi

  while IFS= read -r extra_id; do
    [[ -n "${extra_id}" ]] || continue
    [[ "${extra_id}" == "${policy_id}" ]] && continue
    log "Removing extra allow policy ${extra_id}…" >&2
    cf_api DELETE "accounts/${CF_ACCOUNT_ID}/access/apps/${app_id}/policies/${extra_id}" >/dev/null || true
  done < <(jq -r '.result[]? | select(.decision == "allow") | .id // empty' <<<"${policies_json}" 2>/dev/null)

  ok "Allow policy saved" >&2
}

http_probe_status() {
  local url="$1" code
  code="$(curl -sS -o /dev/null -w '%{http_code}' --max-time 15 "${url}" 2>/dev/null || echo "000")"
  case "${code}" in
    302|401|403) printf 'secured\n' ;;
    000) printf 'unreachable\n' ;;
    *) printf 'open:%s\n' "${code}" ;;
  esac
}

main() {
  command -v jq >/dev/null 2>&1 || { fail "jq required"; exit 1; }
  command -v curl >/dev/null 2>&1 || { fail "curl required"; exit 1; }

  if [[ -z "${CF_ACCOUNT_ID}" || -z "${CF_API_TOKEN}" ]]; then
    fail "CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_RADAR_API_TOKEN (or CLOUDFLARE_API_TOKEN) required"
    echo "  Account: 04efa4000e37d6c1df300af5da041485"
    echo "  Prefer secret CLOUDFLARE_RADAR_API_TOKEN: Access Apps/Policies Edit + DNS Edit + Pages Edit"
    echo "  Manage apps: https://one.dash.cloudflare.com/${CF_ACCOUNT_ID:-ACCOUNT}/access/applications"
    exit 1
  fi

  ACCESS_EMAILS=()
  while IFS= read -r _email; do
    [[ -n "${_email}" ]] && ACCESS_EMAILS+=("${_email}")
  done < <(resolve_access_emails)

  INCLUDE_JSON="$(resolve_include_from_analytics 2>/dev/null || true)"
  if [[ -n "${INCLUDE_JSON}" ]]; then
    ok "Reusing analytics Access include (group/email) from ${ANALYTICS_HOST}"
  else
    warn "Could not read analytics Access policy — falling back to email allowlist"
    INCLUDE_JSON="$(build_email_include_json "${ACCESS_EMAILS[@]}")"
    log "Allowlist: ${ACCESS_EMAILS[*]}"
  fi

  log "Site: ${SITE_URL}"
  log "Zero Trust apps: https://one.dash.cloudflare.com/${CF_ACCOUNT_ID}/access/applications"

  if ! list_access_apps >/dev/null 2>&1; then
    fail "Access API failed (${CF_API_LAST_ERRORS})"
    echo "  Enable Zero Trust if needed, then re-run."
    echo "  https://one.dash.cloudflare.com/${CF_ACCOUNT_ID}/home/onboarding"
    echo "  Or create the app manually (same policy as analytics.scorawatch.com)."
    exit 1
  fi

  local host app_id problems=0
  for host in "${ACCESS_HOSTNAMES[@]}"; do
    app_id="$(ensure_access_app "${host}" 2>/dev/null || true)"
    if [[ -z "${app_id}" ]]; then
      warn "Access app missing for ${host}"
      problems=1
      continue
    fi
    if ! ensure_allow_policy "${app_id}" "${INCLUDE_JSON}"; then
      warn "Allow policy incomplete for ${host}"
      problems=1
    fi
  done

  if [[ "${CHECK_ONLY}" -eq 1 ]]; then
    case "$(http_probe_status "${SITE_URL}/")" in
      secured) ok "Public URL blocked without login (${SITE_URL})" ;;
      unreachable) warn "HTTP probe unreachable — DNS/domain may still be pending" ;;
      open:*) warn "URL may be open without Access — ${SITE_URL}" ;;
    esac
    [[ "${problems}" -eq 0 ]] && ok "Cloudflare Access OK"
    exit "${problems}"
  fi

  if [[ "${problems}" -eq 1 ]]; then
    if [[ "${AUTO_YES}" -ne 1 ]]; then
      fail "Pass --yes to create/update Access apps"
      exit 1
    fi
    for host in "${ACCESS_HOSTNAMES[@]}"; do
      if ! app_id="$(ensure_access_app "${host}")"; then
        if [[ "${CF_API_LAST_ERRORS}" == *forbidden* ]]; then
          fail "Token lacks Access: Apps and Policies Edit (use CLOUDFLARE_RADAR_API_TOKEN)"
          echo "  Manual (mirror analytics.scorawatch.com):"
          echo "  https://one.dash.cloudflare.com/${CF_ACCOUNT_ID}/access/applications"
          echo "  Add self-hosted for: ${ACCESS_HOSTNAMES[*]}"
          echo "  Policy: same group/emails (ludovic.valente@gmail.com) · IdP Google"
          exit 1
        fi
        fail "Could not create Access app for ${host}"
        exit 1
      fi
      ensure_allow_policy "${app_id}" "${INCLUDE_JSON}"
    done
  fi

  ok "Cloudflare Access configured for ${SITE_URL}"
  echo "  Test: private window → Google / Access login as ${ACCESS_EMAILS[*]}"
  echo "  Manage: https://one.dash.cloudflare.com/${CF_ACCOUNT_ID}/access/applications"
}

main "$@"
