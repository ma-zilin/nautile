package io.github.mazilin.nautile.data.ai

import org.json.JSONObject

internal fun JSONObject.needsTimeSelection(): Boolean {
    if (!has("needs_time_selection")) return false
    return opt("needs_time_selection") as? Boolean ?: throw BusinessInput("请选择是否需要确认日程时段。")
}
