package fr.geoking.gaston.auto.settings.developer

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.model.Toggle
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.FeatureFlagOverridesStore
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.auto.safeCarTemplate

/**
 * Android Auto Feature flags (developer). Groups match the phone screen; list content is
 * paginated with [ConstraintManager] limits and group switching via [invalidate] (refresh,
 * not an extra template step) so the 5-step host quota stays intact.
 *
 * Reachable from More → Developer → Feature flags when [fr.geoking.gaston.BuildConfig.DEBUG_DEV].
 */
class AutoFeatureFlagsScreen(
    carContext: CarContext,
    private val settingsManager: SettingsManager,
) : Screen(carContext) {

    private var group: FeatureFlag.Group = AutoFeatureFlagsModels.groupsInDisplayOrder.first()
    private var pageIndex: Int = 0

    override fun onGetTemplate(): Template = safeCarTemplate(carContext, "AutoFeatureFlagsScreen", "ListTemplate") {
        val listLimit = listContentLimit()
        val overrides = FeatureFlag.overrides.value
        val firstGroup = AutoFeatureFlagsModels.groupsInDisplayOrder.first()
        // Reset occupies one list slot on page 0 of the first group — shrink paging budget first.
        val showReset = overrides.isNotEmpty() && pageIndex == 0 && group == firstGroup
        val pagingLimit = if (showReset) (listLimit - 1).coerceAtLeast(2) else listLimit
        val page = AutoFeatureFlagsModels.pageFor(group, pageIndex, pagingLimit, overrides)
        group = page.group
        pageIndex = page.pageIndex

        val listBuilder = ItemList.Builder()
        if (showReset) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.dev_feature_flags_reset))
                    .addText(carContext.getString(R.string.dev_feature_flags_subtitle))
                    .setOnClickListener {
                        FeatureFlag.clearOverrides()
                        FeatureFlagOverridesStore.persist(carContext)
                        // Re-coerce map backends / gated layers against stock flags.
                        settingsManager.saveSettings(settingsManager.settings.value)
                        pageIndex = 0
                        group = firstGroup
                        invalidate()
                    }
                    .build(),
            )
        }
        page.flags.forEach { flag ->
            listBuilder.addItem(flagToggleRow(flag))
        }
        if (page.showNextRow) {
            val nextLabel = when {
                page.hasNextPage -> carContext.getString(R.string.action_next)
                else -> carContext.getString(R.string.dev_feature_flags_next_group)
            }
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(nextLabel)
                    .addText(
                        carContext.getString(
                            R.string.dev_feature_flags_page_format,
                            page.groupIndex + 1,
                            page.groupCount,
                            page.pageIndex + 1,
                            page.pageCount,
                        ),
                    )
                    .setOnClickListener {
                        val (nextGroup, nextPage) = AutoFeatureFlagsModels.advance(group, pageIndex, pagingLimit)
                        group = nextGroup
                        pageIndex = nextPage
                        invalidate()
                    }
                    .build(),
            )
        }

        ListTemplate.Builder()
            .setSingleList(listBuilder.build())
            .setHeader(
                Header.Builder()
                    .setTitle(groupTitle(page.group))
                    .setStartHeaderAction(Action.BACK)
                    .build(),
            )
            .build()
    }

    private fun flagToggleRow(flag: AutoFeatureFlagsModels.FlagRow): Row {
        val statusParts = buildList {
            if (flag.overridden) add(carContext.getString(R.string.dev_feature_flags_overridden))
            if (flag.needsMapReopenHint) add(carContext.getString(R.string.dev_feature_flags_reopen_map))
        }
        val builder = Row.Builder()
            .setTitle(AutoFeatureFlagsModels.shortLabel(flag.key))
        if (statusParts.isNotEmpty()) {
            builder.addText(statusParts.joinToString(" · "))
        }
        return builder
            .setToggle(
                Toggle.Builder { checked ->
                    FeatureFlag.setResolved(flag.key, checked)
                    FeatureFlagOverridesStore.persist(carContext)
                    settingsManager.saveSettings(settingsManager.settings.value)
                    invalidate()
                }.setChecked(flag.enabled).build(),
            )
            .build()
    }

    private fun groupTitle(group: FeatureFlag.Group): String = when (group) {
        FeatureFlag.Group.Country -> carContext.getString(R.string.dev_feature_flags_group_countries)
        FeatureFlag.Group.Layer -> carContext.getString(R.string.dev_feature_flags_group_layers)
        FeatureFlag.Group.Feature -> carContext.getString(R.string.dev_feature_flags_group_features)
        FeatureFlag.Group.PhoneMap -> carContext.getString(R.string.dev_feature_flags_group_phone_map)
        FeatureFlag.Group.AaMap -> carContext.getString(R.string.dev_feature_flags_group_aa_map)
    }

    private fun listContentLimit(): Int = try {
        carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
    } catch (_: Exception) {
        6
    }
}
