#!/usr/bin/env bash
# Dispatch the only luxembourg-radars workflow (PCH / data.public.lu → D1).
# Backend ingest no longer accepts source=luxembourg-radars.
set -euo pipefail
TARGET="${1:-remote}"
REF="${2:-cursor/radar-road-geometry-api-7005}"
exec gh workflow run "Radars seed Luxembourg" -f "target=${TARGET}" --ref "${REF}"
