package com.focusinbox.app

/** Never put unfinished credentials in a Bundle. Keep each editor independent of other pages. */
internal class SettingsDraft {
    var ai: AiEditor? = null
    var delivery: DeliveryEditor? = null
    var filter: FilterEditor? = null
    var watch: WatchEditor? = null
    var enableOnSave = false
    var returnTo = 2
    var presetOrigin = 2
    var reviewDate = java.time.LocalDate.now()
    var widgetId = 0
    var widgetShape = WidgetShape.COMPACT
}

internal class AiEditor(val provider: Provider, val values: Map<Provider,AiConfig>, val expanded: Boolean,
    val test: TestStamp? = null, val unreadable: Set<Provider> = emptySet())
internal class DeliveryEditor(val target: DeliveryTarget, val hook: String, val signing: String,
    val loaded: Boolean, val test: TestStamp? = null, val unreadable: Boolean = false)
internal class FilterEditor(val text: String, val groups: FilterLevel, val mail: FilterLevel)
internal class RetainedScreen(val page: Int, val draft: SettingsDraft, val scrollPositions: Map<Int,Int> = emptyMap(),
    val dimSession: DimFocusDialog.Session? = null)
