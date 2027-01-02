package fr.geoking.gaston.radar

import kotlin.math.roundToInt

/**
 * Whether the Worker mobile API key is present in the build.
 * Status only — never carry the key value itself.
 */
enum class WorkerApiKeyStatus {
    Set,
    Missing,
}

/**
 * Full diagnostic payload mirrored by the radar debug screen (phone UI + clipboard dump).
 * Built from the same fields the Compose screen displays.
 */
data class RadarDebugReport(
    val appVersionName: String,
    val appVersionCode: Int,
    val queryLabel: String,
    val gpsLabel: String?,
    val workerApiKeyStatus: WorkerApiKeyStatus,
    val radarSourceError: String?,
    val corridorUnavailableReason: String?,
    val snapshot: RadarDebugSnapshot?,
)

/**
 * Pure plain-text formatter for [RadarDebugReport] — clipboard / chat paste.
 * Never includes secret or API key values (only [WorkerApiKeyStatus]).
 */
object RadarDebugReportFormatter {
    fun format(report: RadarDebugReport): String = buildString {
        appendLine("Debug radar")
        appendLine("app: ${report.appVersionName} (${report.appVersionCode})")
        appendLine()

        appendLine("## Map / query position")
        appendLine(report.queryLabel.ifBlank { "—" })
        report.gpsLabel?.takeIf { it.isNotBlank() }?.let { appendLine("GPS: $it") }
        appendLine()

        appendLine("## Data status")
        appendLine(
            "Worker API key: " + when (report.workerApiKeyStatus) {
                WorkerApiKeyStatus.Set -> "set"
                WorkerApiKeyStatus.Missing -> "MISSING (tiles/corridors disabled)"
            },
        )
        val status = report.snapshot?.dataStatus
        if (status != null) {
            appendLine("version: ${status.datasetVersion ?: "—"}")
            appendLine("source: ${status.source}")
            appendLine(
                "cache age: ${status.cacheAgeMs?.let { "${it / 1000}s" } ?: "—"}" +
                    " · last fetch: ${status.lastFetchAtMs ?: "—"}",
            )
            appendLine(
                "cells net/cache/304: ${status.cellsFromNetwork}/${status.cellsFromCache}/${status.cellsNotModified}" +
                    " · radars ${status.radarCount} · approaches ${status.approachCount}",
            )
            if (status.offline) appendLine("offline / cached fallback")
            status.lastError?.takeIf { it.isNotBlank() }?.let { appendLine("error: $it") }
        } else {
            appendLine("—")
        }
        report.radarSourceError?.takeIf { it.isNotBlank() }?.let {
            appendLine("Source radar: $it")
        }
        report.corridorUnavailableReason?.takeIf { it.isNotBlank() }?.let {
            appendLine(it)
        }
        report.snapshot?.corridorNote?.takeIf { it.isNotBlank() }?.let {
            appendLine(it)
        }
        appendLine()

        appendLine("## Next radar on approach")
        val next = report.snapshot?.nextOnApproach
        if (next == null) {
            appendLine("—")
        } else {
            appendLine(
                "${next.id}: ${next.distanceAlongRoadMeters.roundToInt()} m" +
                    (next.etaSeconds?.let { " · ETA ${it.roundToInt()} s" } ?: "") +
                    (next.vmaKmH?.let { " · VMA $it" } ?: "") +
                    " · ${next.currentSpeedKmH.roundToInt()} km/h" +
                    (next.corridorTier?.let { " · $it" } ?: ""),
            )
        }
        appendLine()

        appendLine("## Nearest out of zone")
        val out = report.snapshot?.nearestOutOfZone
        if (out == null) {
            appendLine("—")
        } else {
            appendLine(
                "${out.id}: ${out.detail ?: out.reason?.name}" +
                    (out.offRoadMeters?.let { " · off-road ${it.roundToInt()} m" } ?: "") +
                    (out.headingDeltaDeg?.let { " · Δh ${it.roundToInt()}°" } ?: ""),
            )
        }
        appendLine()

        appendLine("## Danger-zone tiers")
        val tiers = report.snapshot?.tiers
        if (tiers == null) {
            appendLine("—")
        } else {
            appendLine(
                "radius ${tiers.zoneRadiusMeters.roundToInt()} m · near ${tiers.nearMeters.roundToInt()} m" +
                    " · km ${tiers.kmRemindersMeters.map { it.roundToInt() }}" +
                    " · now ${tiers.currentTier}",
            )
        }
        appendLine()

        appendLine("## Notification that would fire")
        appendLine(report.snapshot?.notification?.summary ?: "—")
        appendLine()

        appendLine("## Radars around")
        val around = report.snapshot?.around.orEmpty()
        if (around.isEmpty()) {
            appendLine("—")
        } else {
            for (row in around) {
                appendLine("${row.id} ${if (row.inZone) "IN" else "OUT"}")
                appendLine(
                    "${row.distanceMeters.roundToInt()} m" +
                        (row.bearingDeg?.let { " · brg ${it.roundToInt()}°" } ?: "") +
                        (row.vmaKmH?.let { " · VMA $it" } ?: "") +
                        " · ${row.directionLabel}",
                )
                appendLine(row.reason)
            }
        }
    }.trimEnd() + "\n"
}
