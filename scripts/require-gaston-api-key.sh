#!/usr/bin/env bash
# Play release guard: fail fast when GASTON_API_KEY is blank.
# Does not print the secret value. Safe to call from release-play.yml only —
# PR / debug CI must still build without the key.
set -euo pipefail

if [ -z "${GASTON_API_KEY:-}" ]; then
  echo "::error::GASTON_API_KEY is missing or empty."
  echo "Set the repository GitHub Actions secret GASTON_API_KEY to the Worker APP_API_KEY."
  echo "Without it, Play builds ship with blank BuildConfig and Zone de danger corridors stay empty."
  exit 1
fi

echo "GASTON_API_KEY is present (value not shown)."
