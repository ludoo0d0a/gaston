package fr.geoking.gaston.ui.map

import android.content.Context
import android.graphics.*
import android.util.LruCache
import kotlin.math.pow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import fr.geoking.gaston.R
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.isChargingStation
import fr.geoking.gaston.poi.MapPoiFilter
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.ui.BrandHelper
import fr.geoking.gaston.ui.ColorHelper

object PoiMarkerHelper {

    private val cache = LruCache<String, Bitmap>(256)

    /**
     * Rasterized vector heads (rounded = circle + logo); keyed by id + bucketed pixel size.
     * Shared across all marker sizes for a given head. Do not recycle evicted entries.
     * Increased from 64 to 150 to accommodate weather POI markers and additional brand icons.
     */
    private val vectorRasterCache = LruCache<String, Bitmap>(150)

    /** Sentinel label: draw a chantier glyph instead of text. */
    internal const val LABEL_CHANTIER = "__chantier__"

    fun clearCache() {
        synchronized(cache) {
            cache.evictAll()
        }
        synchronized(vectorRasterCache) {
            vectorRasterCache.evictAll()
        }
        AmenityIconCatalog.clearCache()
    }

    /** Bump when marker layout changes so [cache] entries are not stale. */
    private const val MARKER_LAYOUT_CACHE_TAG = "pinColumn16"

    /**
     * Occupancy bars on the map pin are EV-only: charging station + electric filter active.
     * Fuel-only mode (and fuel-only hybrids) keep the price pill without bars.
     */
    internal fun shouldShowAvailabilityBars(
        poi: Poi,
        effectiveEnergyTypes: Set<String>,
        availability: StationAvailabilitySummary?,
    ): Boolean {
        return poi.isChargingStation &&
            "electric" in effectiveEnergyTypes &&
            availability != null &&
            availability.totalCount > 0
    }

    private data class MarkerVisualSpec(
        val label: String?,
        val brandInfo: BrandHelper.BrandInfo?,
        val amenityStyle: AmenityIconCatalog.Style?,
        val categoryColor: Int,
        val labelFillColor: Int,
        val showAvailBars: Boolean,
        val imageKey: String,
    )

    private fun resolveMarkerVisualSpec(
        poi: Poi,
        effectiveEnergyTypes: Set<String>,
        effectivePowerLevels: Set<Int>,
        isSelected: Boolean,
        cheapestRank: Int?,
        sizePx: Int,
        availability: StationAvailabilitySummary?,
        markerStyle: MarkerStyle,
    ): MarkerVisualSpec {
        when (markerStyle) {
            MarkerStyle.Circle,
            MarkerStyle.Bubble -> Unit
        }
        val label = getPoiLabel(poi, effectiveEnergyTypes, effectivePowerLevels)
        val brandInfo = BrandHelper.getBrandInfoForPoi(poi)
        val amenityStyle = if (brandInfo == null) {
            AmenityIconCatalog.styleForWeatherPoi(poi)
                ?: AmenityIconCatalog.styleForTrafficPoi(poi)
                ?: AmenityIconCatalog.styleForCategory(poi.poiCategory)
        } else {
            null
        }
        val headDrawableId = if (amenityStyle == null) headDrawableResId(poi, brandInfo) else 0
        val category = poi.poiCategory ?: if (poi.isElectric) PoiCategory.Irve else PoiCategory.Gas
        val categoryColor = getPoiColor(poi, category, effectiveEnergyTypes, effectivePowerLevels)
        // Radar: pin tip + icon stay red; label pill follows VMA / chantier color.
        val labelFillColor = radarLabelFillColorArgb(poi) ?: categoryColor
        val showAvailBars = shouldShowAvailabilityBars(poi, effectiveEnergyTypes, availability)
        val availKey = if (showAvailBars && availability != null) {
            "${availability.availableCount}/${availability.totalCount}"
        } else {
            "na"
        }
        val headKey = if (amenityStyle != null) {
            "amenity_${System.identityHashCode(amenityStyle.icon)}_${amenityStyle.glyphArgb}_${amenityStyle.discFillArgb}"
        } else {
            headDrawableId.toString()
        }
        // Visual-only key (no poi.id) so identical pins share one bitmap / MapLibre image.
        val imageKey =
            "${label}_${headKey}_${categoryColor}_${labelFillColor}_${isSelected}_${cheapestRank}_${sizePx}_${availKey}_$MARKER_LAYOUT_CACHE_TAG"
        return MarkerVisualSpec(
            label = label,
            brandInfo = brandInfo,
            amenityStyle = amenityStyle,
            categoryColor = categoryColor,
            labelFillColor = labelFillColor,
            showAvailBars = showAvailBars,
            imageKey = imageKey,
        )
    }

    /**
     * Visual identity for a marker bitmap (no POI id).
     * Identical-looking pins share one cache entry and one MapLibre style image.
     */
    fun markerImageKey(
        poi: Poi,
        effectiveEnergyTypes: Set<String>,
        effectivePowerLevels: Set<Int>,
        isSelected: Boolean = false,
        cheapestRank: Int? = null,
        sizePx: Int = 120,
        availability: StationAvailabilitySummary? = null,
        markerStyle: MarkerStyle = MarkerStyle.Circle,
    ): String = resolveMarkerVisualSpec(
        poi = poi,
        effectiveEnergyTypes = effectiveEnergyTypes,
        effectivePowerLevels = effectivePowerLevels,
        isSelected = isSelected,
        cheapestRank = cheapestRank,
        sizePx = sizePx,
        availability = availability,
        markerStyle = markerStyle,
    ).imageKey

    /**
     * Builds a column marker bitmap: optional label pill (top) → rounded head (circle + logo in asset) → triangle pin (bottom).
     * The pin tip is at the bottom center (for default map anchor u=0.5, v=1).
     *
     * @param sizePx base width in px; height is derived from the layout.
     * @param markerStyle reserved for future pin layout variants (does not change rendering yet).
     */
    fun getMarkerBitmap(
        context: Context,
        poi: Poi,
        effectiveEnergyTypes: Set<String>,
        effectivePowerLevels: Set<Int>,
        isSelected: Boolean = false,
        cheapestRank: Int? = null,
        sizePx: Int = 120,
        availability: StationAvailabilitySummary? = null,
        markerStyle: MarkerStyle = MarkerStyle.Circle
    ): Bitmap {
        val spec = resolveMarkerVisualSpec(
            poi = poi,
            effectiveEnergyTypes = effectiveEnergyTypes,
            effectivePowerLevels = effectivePowerLevels,
            isSelected = isSelected,
            cheapestRank = cheapestRank,
            sizePx = sizePx,
            availability = availability,
            markerStyle = markerStyle,
        )
        val label = spec.label
        val brandInfo = spec.brandInfo
        val amenityStyle = spec.amenityStyle
        val categoryColor = spec.categoryColor
        val labelFillColor = spec.labelFillColor
        val showAvailBars = spec.showAvailBars
        val cacheKey = spec.imageKey
        synchronized(cache) {
            cache.get(cacheKey)?.let { return it }
        }

        val w = sizePx.coerceIn(56, 512)
        val fillColor = categoryColor
        val labelFg = contrastingForegroundArgb(labelFillColor)
        val edgeStrokeArgb = when (cheapestRank) {
            1 -> ColorHelper.ColorRank1.toArgb()
            2 -> ColorHelper.ColorRank2.toArgb()
            3 -> ColorHelper.ColorRank3.toArgb()
            else -> contrastingEdgeStrokeArgb(contrastingForegroundArgb(fillColor))
        }
        val labelEdgeStrokeArgb = when (cheapestRank) {
            1 -> ColorHelper.ColorRank1.toArgb()
            2 -> ColorHelper.ColorRank2.toArgb()
            3 -> ColorHelper.ColorRank3.toArgb()
            else -> contrastingEdgeStrokeArgb(labelFg)
        }
        val isAnyCheapest = cheapestRank != null && cheapestRank in 1..3
        val strokeW = if (isAnyCheapest) (w * 0.07f).coerceIn(4f, 10f) else (w * 0.035f).coerceIn(2f, 5f)
        val topMargin = w * 0.03f
        val gapSmall = w * 0.025f

        val labelTextSize = w * 0.38f
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = labelFg
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = labelTextSize
        }

        val barRowH = if (showAvailBars) w * 0.07f else 0f
        val barRowGap = if (showAvailBars) w * 0.025f else 0f

        var labelBlockH = 0f
        var labelRect = RectF()
        var labelBaseline = 0f
        val hasLabel = !label.isNullOrEmpty()
        val isCrossLabel = label == "❌"
        val isChantierLabel = label == LABEL_CHANTIER

        if (hasLabel || showAvailBars) {
            val labelText = if (isChantierLabel) null else label
            val textH = if (isChantierLabel) {
                (labelTextSize * 0.95f)
            } else if (labelText != null) {
                var ts = labelTextSize
                for (i in 0 until 12) {
                    textPaint.textSize = ts
                    if (textPaint.measureText(labelText) <= w - w * 0.10f) break
                    ts *= 0.88f
                }
                val fm = textPaint.fontMetrics
                fm.descent - fm.ascent
            } else 0f

            val padH = w * 0.08f
            val padV = if (hasLabel) (textH * 0.22f).coerceIn(w * 0.04f, w * 0.12f) else w * 0.04f
            val tw = when {
                isCrossLabel || isChantierLabel -> w * 0.28f
                labelText != null -> textPaint.measureText(labelText)
                else -> w * 0.40f
            }
            val rw = (tw + padH * 2).coerceAtMost(w - w * 0.06f)
            val rh = textH + padV * 2 + (if (hasLabel && showAvailBars) barRowGap else 0f) + barRowH
            val rx = (w - rw) / 2f
            val ry = topMargin
            labelRect = RectF(rx, ry, rx + rw, ry + rh)
            val fm = textPaint.fontMetrics
            labelBaseline = ry + padV - fm.ascent
            labelBlockH = topMargin + rh + gapSmall
        } else {
            labelBlockH = topMargin
        }

        val circleR = w * 0.42f
        val circleCx = w / 2f
        val circleCy = labelBlockH + circleR
        val triH = w * 0.30f
        val overlap = circleR * 0.14f
        val triTopY = circleCy
        // Triangle base width bounded by circle diameter so the pin tapers smoothly like a location icon.
        val triHalfW = circleR * 0.85f

        val h = (circleCy + circleR - overlap + triH + 2f).toInt().coerceAtLeast(w)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            isDither = true
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeW
            this.color = edgeStrokeArgb
            isDither = true
        }

        // 1) Triangle pin (behind head)
        val tipX = w / 2f
        val tipY = h - 1f
        val triPath = Path().apply {
            moveTo(tipX, tipY)
            lineTo(tipX - triHalfW, triTopY)
            lineTo(tipX + triHalfW, triTopY)
            close()
        }
        fillPaint.color = fillColor
        canvas.drawPath(triPath, fillPaint)
        canvas.drawPath(triPath, strokePaint)

        // 2) Pin head
        val headSizePx = (2f * circleR).toInt().coerceAtLeast(16)
        val headBitmap = if (amenityStyle != null) {
            AmenityIconCatalog.headBitmap(amenityStyle, headSizePx)
        } else {
            getPoiHeadBitmap(context, poi, brandInfo, headSizePx, categoryColor)
        }
        if (headBitmap != null) {
            val left = circleCx - headBitmap.width / 2f
            val top = circleCy - headBitmap.height / 2f
            canvas.drawBitmap(headBitmap, left, top, null)
        }

        // 3) Label pill (optional, on top). Radar: VMA-colored pill; otherwise same fill as pin tip.
        if ((hasLabel || showAvailBars) && labelRect.width() > 0f) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = labelFillColor
            }
            val labelStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW * 0.75f
                color = labelEdgeStrokeArgb
            }
            val corner = w * 0.08f
            canvas.drawRoundRect(labelRect, corner, corner, bgPaint)
            canvas.drawRoundRect(labelRect, corner, corner, labelStroke)
            if (label != null) {
                when {
                    isCrossLabel -> {
                        val cx = labelRect.centerX()
                        val cy = labelRect.centerY()
                        val size = (labelRect.height() * 0.52f).coerceAtLeast(8f)
                        val half = size / 2f
                        val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.RED
                            style = Paint.Style.STROKE
                            strokeWidth = (size * 0.28f).coerceAtLeast(3f)
                            strokeCap = Paint.Cap.ROUND
                        }
                        canvas.drawLine(cx - half, cy - half, cx + half, cy + half, crossPaint)
                        canvas.drawLine(cx + half, cy - half, cx - half, cy + half, crossPaint)
                    }
                    isChantierLabel -> {
                        val glyphSize = (labelRect.height() * 0.72f).toInt().coerceAtLeast(10)
                        val glyph = AmenityIconCatalog.glyphBitmap(
                            Icons.Rounded.Construction,
                            glyphSize,
                            labelFg,
                        )
                        val left = labelRect.centerX() - glyph.width / 2f
                        val top = labelRect.centerY() - glyph.height / 2f
                        canvas.drawBitmap(glyph, left, top, null)
                    }
                    else -> {
                        canvas.drawText(label, labelRect.centerX(), labelBaseline, textPaint)
                    }
                }
            }
            if (showAvailBars && availability != null) {
                val barRowTop = if (hasLabel) {
                    labelBaseline + textPaint.fontMetrics.descent + barRowGap
                } else {
                    labelRect.top + (labelRect.height() - barRowH) / 2f
                }
                drawAvailabilityBars(
                    canvas = canvas,
                    summary = availability,
                    pillRect = labelRect,
                    barRowTop = barRowTop,
                    barHeight = barRowH,
                    markerWidthPx = w,
                )
            }
        }

        synchronized(cache) {
            cache.put(cacheKey, bitmap)
        }
        return bitmap
    }

    /** WCAG-style relative luminance (sRGB), 0..1. */
    private fun relativeLuminance(argb: Int): Double {
        fun channel(c: Int): Double {
            val cs = c / 255.0
            return if (cs <= 0.03928) cs / 12.92 else ((cs + 0.055) / 1.055).pow(2.4)
        }
        val r = channel(Color.red(argb))
        val g = channel(Color.green(argb))
        val b = channel(Color.blue(argb))
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** Black or white for readable text on [backgroundArgb] (opaque). */
    private fun contrastingForegroundArgb(backgroundArgb: Int): Int {
        return if (relativeLuminance(backgroundArgb) > 0.45) Color.BLACK else Color.WHITE
    }

    private fun drawAvailabilityBars(
        canvas: Canvas,
        summary: StationAvailabilitySummary,
        pillRect: RectF,
        barRowTop: Float,
        barHeight: Float,
        markerWidthPx: Int,
    ) {
        val states = AvailabilityBarLayout.barStates(summary.availableCount, summary.totalCount)
        if (states.isEmpty() || barHeight <= 0f) return

        val statusColor = AvailabilityBarLayout.availabilityColor(summary.availableCount, summary.totalCount)

        val barGap = markerWidthPx * 0.015f
        val innerPad = markerWidthPx * 0.06f
        val innerWidth = pillRect.width() - innerPad * 2
        if (innerWidth <= 0f) return

        val barWidth = ((innerWidth - barGap * (states.size - 1)) / states.size)
            .coerceAtLeast(markerWidthPx * 0.025f)
        val totalBarsWidth = barWidth * states.size + barGap * (states.size - 1)
        var x = pillRect.centerX() - totalBarsWidth / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        states.forEach { available ->
            fillPaint.color = AvailabilityBarLayout.barColor(available, statusColor)
            canvas.drawRect(x, barRowTop, x + barWidth, barRowTop + barHeight, fillPaint)
            x += barWidth + barGap
        }
    }

    /** Outline that reads on top of the category fill (pairs with [contrastingForegroundArgb]). */
    private fun contrastingEdgeStrokeArgb(foregroundArgb: Int): Int {
        return if (foregroundArgb == Color.WHITE) {
            Color.argb(235, 255, 255, 255)
        } else {
            Color.argb(215, 28, 30, 34)
        }
    }

    private fun formatIrvePowerLabel(powerKw: Double): String {
        val k = powerKw.toInt()
        return "${k}kW"
    }

    internal fun getPoiLabel(
        poi: Poi,
        effectiveEnergyTypes: Set<String>,
        effectivePowerLevels: Set<Int>
    ): String? {
        val category = poi.poiCategory ?: if (poi.isElectric) PoiCategory.Irve else PoiCategory.Gas
        val hasElectricInFilter = effectiveEnergyTypes.contains("electric")
        val hasPowerFilter = effectivePowerLevels.isNotEmpty()
        val fuelIds = effectiveEnergyTypes - "electric"
        val hasFuelFilter = fuelIds.isNotEmpty()

        val isHybrid = poi.isElectric && !poi.fuelPrices.isNullOrEmpty()
        val hasAnyIrveFilter = hasElectricInFilter || hasPowerFilter

        // When in Electric-only filter mode (electric selected, no fuel selected),
        // any electric/hybrid station shows ONLY electric info (power kW or null, no fuel price).
        if (hasAnyIrveFilter && !hasFuelFilter && (poi.isElectric || category == PoiCategory.Irve)) {
            val power = poi.powerKw
            if (power != null) {
                val matches = !hasPowerFilter || MapPoiFilter.powerMatchesAnyLevel(power, effectivePowerLevels)
                if (matches) {
                    return formatIrvePowerLabel(power)
                }
            }
            return null
        }

        // Priority 1: Fuel
        if (category == PoiCategory.Gas || (isHybrid && (hasFuelFilter || !hasAnyIrveFilter))) {
            val prices = poi.fuelPrices
            if (!prices.isNullOrEmpty()) {
                if (hasFuelFilter) {
                    val matchingFuels = prices.filter { MapPoiFilter.fuelNameToId(it.fuelName) in fuelIds }
                    if (matchingFuels.isNotEmpty()) {
                        val availableMatching = matchingFuels.filter { !it.outOfStock && it.price > 0.0 }
                        val bestPrice = availableMatching.minByOrNull { it.price }?.price
                        if (bestPrice != null) return "€%.3f".format(bestPrice)
                        if (matchingFuels.any { it.outOfStock }) return "❌"
                    }
                } else {
                    val availablePrices = prices.filter { !it.outOfStock && it.price > 0.0 }
                    val bestPrice = availablePrices.minByOrNull { it.price }?.price
                    if (bestPrice != null) return "€%.3f".format(bestPrice)
                }
            }
        }

        // Priority 2: IRVE
        if (hasAnyIrveFilter && (category == PoiCategory.Irve || isHybrid || poi.isElectric)) {
            val power = poi.powerKw
            if (power != null) {
                val matches = (hasElectricInFilter && !hasPowerFilter) || (hasPowerFilter && MapPoiFilter.powerMatchesAnyLevel(power, effectivePowerLevels))
                if (matches) {
                    return formatIrvePowerLabel(power)
                }
            }
        }

        return when (category) {
            PoiCategory.Radar -> {
                val vma = radarSpeedLimitKmH(poi)
                when {
                    vma != null -> "$vma"
                    isChantierRadar(poi) -> LABEL_CHANTIER
                    else -> null
                }
            }
            else -> null
        }
    }

    /** Lufop type 154 / name or type containing "chantier". */
    fun isChantierRadar(poi: Poi): Boolean {
        if (poi.poiCategory != PoiCategory.Radar) return false
        val type = poi.rawSourceData?.get("type").orEmpty()
        if (type == "154") return true
        if (type.contains("chantier", ignoreCase = true)) return true
        return poi.name.contains("chantier", ignoreCase = true)
    }

    fun radarSpeedLimitKmH(poi: Poi): Int? {
        if (poi.poiCategory != PoiCategory.Radar) return null
        val fromRaw = poi.rawSourceData?.get("vma")?.toIntOrNull()?.takeIf { it > 0 }
        if (fromRaw != null) return fromRaw
        return Regex("""(\d+)""").find(poi.name)?.value?.toIntOrNull()?.takeIf { it in 20..160 }
    }

    /**
     * Label pill fill for radar markers: chantier yellow, else VMA color, or null when unknown
     * (caller keeps category / pin color). Icon disc stays red via [AmenityIconCatalog].
     */
    fun radarLabelFillColorArgb(poi: Poi): Int? {
        if (poi.poiCategory != PoiCategory.Radar) return null
        if (isChantierRadar(poi)) return ColorHelper.ColorChantier.toArgb()
        val vma = radarSpeedLimitKmH(poi) ?: return null
        return ColorHelper.getSpeedLimitColor(vma).toArgb()
    }

    fun getPoiColor(
        poi: Poi,
        category: PoiCategory,
        effectiveEnergyTypes: Set<String>,
        effectivePowerLevels: Set<Int>
    ): Int {
        val hasElectricInFilter = effectiveEnergyTypes.contains("electric")
        val hasPowerFilter = effectivePowerLevels.isNotEmpty()
        val fuelIds = effectiveEnergyTypes - "electric"
        val hasFuelFilter = fuelIds.isNotEmpty()

        val isHybrid = poi.isElectric && !poi.fuelPrices.isNullOrEmpty()
        val hasAnyIrveFilter = hasElectricInFilter || hasPowerFilter

        // When in Electric-only filter mode (electric selected, no fuel selected),
        // any electric/hybrid station uses IRVE color coding.
        if (hasAnyIrveFilter && !hasFuelFilter && (poi.isElectric || category == PoiCategory.Irve)) {
            val power = poi.powerKw
            if (power != null) {
                val matches = !hasPowerFilter || MapPoiFilter.powerMatchesAnyLevel(power, effectivePowerLevels)
                if (matches) {
                    return ColorHelper.getPowerColor(power).toArgb()
                }
            }
            return 0xFF28A745.toInt() // Default IRVE green
        }

        // Priority 1: Fuel
        if (category == PoiCategory.Gas || (isHybrid && hasFuelFilter)) {
            if (fuelIds.size == 1) {
                val color = ColorHelper.getFuelColor(fuelIds.first())
                if (color != null) return color.toArgb()
            }
            if (category == PoiCategory.Gas) return 0xFF007BFF.toInt() // Default Gas blue
        }

        // Priority 2: IRVE
        if (category == PoiCategory.Irve || (isHybrid && hasAnyIrveFilter) || (poi.isElectric && hasAnyIrveFilter)) {
            val power = poi.powerKw
            if (power != null) {
                val matches = (hasElectricInFilter && !hasPowerFilter) || (hasPowerFilter && MapPoiFilter.powerMatchesAnyLevel(power, effectivePowerLevels))
                if (matches) {
                    return ColorHelper.getPowerColor(power).toArgb()
                }
            }
            return 0xFF28A745.toInt() // Default IRVE green
        }

        return when (category) {
            PoiCategory.Radar -> 0xFFDC3545.toInt()
            PoiCategory.Parking -> 0xFF007BFF.toInt() // Parking blue
            PoiCategory.Viewpoint -> 0xFF6C757D.toInt() // Viewpoint gray
            PoiCategory.PostBox -> 0xFFF59E0B.toInt()
            PoiCategory.WaterBody -> 0xFF0284C7.toInt()
            PoiCategory.Cafe -> 0xFF78350F.toInt()
            PoiCategory.Supermarket -> 0xFF8B5CF6.toInt()
            PoiCategory.Weather -> AmenityIconCatalog.styleForWeatherPoi(poi)?.discFillArgb
                ?: 0xFFFBBF24.toInt()
            PoiCategory.Traffic -> AmenityIconCatalog.styleForTrafficPoi(poi)?.discFillArgb
                ?: trafficSeverityColorArgb(poi)
            else -> 0xFF17A2B8.toInt()
        }
    }

    private fun trafficSeverityColorArgb(poi: Poi): Int {
        val severity = poi.rawSourceData?.get(fr.geoking.gaston.api.traffic.RAW_SEVERITY)
        return when (severity) {
            "Normal" -> 0xFF4CAF50.toInt()
            "Congestion" -> 0xFFFF9800.toInt()
            "Closure", "Accident", "Roadworks" -> 0xFFE53935.toInt()
            else -> 0xFFFFC107.toInt()
        }
    }

    /**
     * Layer-list drawables with built-in disc ([BrandHelper.BrandInfo.roundedIconResId] or [ic_poi_*_rounded]).
     * @deprecated Use [getPoiHeadBitmap] for better control over contrast and sizing.
     */
    internal fun headDrawableResId(poi: Poi, brandInfo: BrandHelper.BrandInfo?): Int {
        if (brandInfo != null) return brandInfo.roundedIconResId
        return when (poi.poiCategory) {
            PoiCategory.Toilet -> R.drawable.ic_poi_toilet_rounded
            PoiCategory.DrinkingWater -> R.drawable.ic_poi_water_rounded
            PoiCategory.Camping -> R.drawable.ic_poi_camping_rounded
            PoiCategory.CaravanSite -> R.drawable.ic_poi_caravan_rounded
            PoiCategory.PicnicSite -> R.drawable.ic_poi_picnic_rounded
            PoiCategory.Radar -> R.drawable.ic_poi_radar_rounded
            PoiCategory.Parking -> R.drawable.ic_poi_parking_rounded
            PoiCategory.Viewpoint -> R.drawable.ic_poi_viewpoint_rounded
            PoiCategory.PostBox -> R.drawable.ic_poi_post_box_rounded
            PoiCategory.WaterBody -> R.drawable.ic_poi_water_body_rounded
            PoiCategory.Cafe -> R.drawable.ic_poi_cafe_rounded
            PoiCategory.Supermarket -> R.drawable.ic_poi_supermarket_rounded
            PoiCategory.Restaurant -> R.drawable.ic_poi_restaurant_rounded
            PoiCategory.FastFood -> R.drawable.ic_poi_fast_food_rounded
            PoiCategory.TruckStop -> R.drawable.ic_poi_truck_rounded
            PoiCategory.RestArea -> R.drawable.ic_poi_rest_area_rounded
            PoiCategory.Traffic -> {
                val severity = poi.rawSourceData?.get("traffic_severity")
                when (severity) {
                    "Accident" -> R.drawable.ic_poi_traffic_accident
                    "Closure" -> R.drawable.ic_poi_traffic_closure
                    "Roadworks" -> R.drawable.ic_poi_traffic_roadworks
                    "Congestion" -> R.drawable.ic_poi_traffic_congestion
                    else -> R.drawable.ic_poi_traffic_hazard
                }
            }
            else -> if (poi.isElectric) R.drawable.ic_poi_electric_rounded else R.drawable.ic_poi_gas_rounded
        }
    }

    fun getPoiHeadBitmap(
        context: Context,
        poi: Poi,
        brandInfo: BrandHelper.BrandInfo?,
        sizePx: Int,
        categoryColor: Int
    ): Bitmap? {
        val visualId = brandInfo?.displayName ?: poi.poiCategory?.name ?: if (poi.isElectric) "irve" else "gas"
        val key = "head_${visualId}_${categoryColor}_$sizePx"
        synchronized(vectorRasterCache) {
            vectorRasterCache.get(key)?.let { return it }
        }

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (brandInfo != null) Color.WHITE else categoryColor
        }
        val center = sizePx / 2f
        // Always use a white background for POI circles as requested.
        circlePaint.color = Color.WHITE
        canvas.drawCircle(center, center, sizePx / 2f, circlePaint)

        // Draw border: category color for non-branded, light gray for branded.
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (sizePx * 0.06f).coerceAtLeast(2f)
            color = if (brandInfo != null) 0xFFDDDDDD.toInt() else categoryColor
        }
        canvas.drawCircle(center, center, (sizePx / 2f) - borderPaint.strokeWidth / 2f, borderPaint)

        val iconResId = if (brandInfo != null) {
            brandInfo.iconResId
        } else {
            when (poi.poiCategory) {
                PoiCategory.Toilet -> R.drawable.ic_poi_toilet
                PoiCategory.DrinkingWater -> R.drawable.ic_poi_water
                PoiCategory.Camping -> R.drawable.ic_poi_camping
                PoiCategory.CaravanSite -> R.drawable.ic_poi_caravan
                PoiCategory.PicnicSite -> R.drawable.ic_poi_picnic
                PoiCategory.Radar -> R.drawable.ic_poi_radar
                PoiCategory.Parking -> R.drawable.ic_poi_parking
                PoiCategory.Viewpoint -> R.drawable.ic_poi_viewpoint
                PoiCategory.PostBox -> R.drawable.ic_poi_post_box
                PoiCategory.WaterBody -> R.drawable.ic_poi_water_body
                PoiCategory.Cafe -> R.drawable.ic_poi_cafe
                PoiCategory.Supermarket -> R.drawable.ic_poi_supermarket
                PoiCategory.Restaurant -> R.drawable.ic_poi_restaurant
                PoiCategory.FastFood -> R.drawable.ic_poi_fast_food
                PoiCategory.TruckStop -> R.drawable.ic_poi_truck
                PoiCategory.RestArea -> R.drawable.ic_poi_rest_area
                PoiCategory.Traffic -> {
                    val severity = poi.rawSourceData?.get("traffic_severity")
                    when (severity) {
                        "Accident" -> R.drawable.ic_poi_traffic_accident
                        "Closure" -> R.drawable.ic_poi_traffic_closure
                        "Roadworks" -> R.drawable.ic_poi_traffic_roadworks
                        "Congestion" -> R.drawable.ic_poi_traffic_congestion
                        else -> R.drawable.ic_poi_traffic_hazard
                    }
                }
                else -> if (poi.isElectric) R.drawable.ic_poi_electric else R.drawable.ic_poi_gas
            }
        }

        // Previous was 4.8dp on each side for a 48dp circle. So 9.6dp total padding on 48dp = 20%.
        // Let's use 4% on each side for a bigger image (8% total).
        val innerPadding = sizePx * 0.04f
        val iconSize = (sizePx - 2 * innerPadding).toInt()

        val iconDrawable = ContextCompat.getDrawable(context, iconResId)?.mutate() ?: return null
        if (brandInfo == null) {
            // Non-branded icons should be black on white background for high contrast.
            iconDrawable.setTint(Color.BLACK)
        }

        val left = innerPadding.toInt()
        val top = innerPadding.toInt()
        iconDrawable.setBounds(left, top, left + iconSize, top + iconSize)
        iconDrawable.draw(canvas)

        synchronized(vectorRasterCache) {
            vectorRasterCache.put(key, bitmap)
        }
        return bitmap
    }

    internal fun vectorToBitmapCached(context: Context, drawableId: Int, size: Int): Bitmap? {
        val bucket = (size + 7) / 8 * 8
        val key = "$drawableId-$bucket"
        synchronized(vectorRasterCache) {
            vectorRasterCache.get(key)?.let { return it }
        }
        val created = vectorToBitmap(context, drawableId, bucket) ?: return null
        synchronized(vectorRasterCache) {
            vectorRasterCache.get(key)?.let { return it }
            vectorRasterCache.put(key, created)
        }
        return created
    }

    private fun vectorToBitmap(context: Context, drawableId: Int, size: Int): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, drawableId)?.mutate() ?: return null
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }
}
