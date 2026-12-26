#!/usr/bin/env bash
# Dispatch the only france-radars workflow (data.gouv → D1).
# Backend ingest no longer accepts source=france-radars.
set -euo pipefail
TARGET="${1:-remote}"
REF="${2:-cursor/radar-road-geometry-api-7005}"
exec gh workflow run "Radars seed France" -f "target=${TARGET}" --ref "${REF}"
