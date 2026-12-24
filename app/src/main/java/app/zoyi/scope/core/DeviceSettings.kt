package app.zoyi.scope.core

import app.zoyi.scope.R

/** One of the meter's own settings: its path, its value and choices as OpenOSC writes them (JSON). */
data class DeviceSetting(val path: String, val value: String, val choices: List<String>) {
    val info get() = SettingInfo.of(path)
    val isSwitch get() = value == "true" || value == "false"
    fun label(raw: String): Say = info?.names?.get(raw.trim('"')) ?: info?.number?.let { n -> raw.toIntOrNull()?.let(n) } ?: plain(raw.trim('"'))
}

enum class SettingGroup(val title: Say) { Display(say(R.string.tab_view)), Power(say(R.string.group_power)), Dmm(say(R.string.page_dmm)), Scope(say(R.string.page_scope)), Gen(say(R.string.page_gen)), Usb(plain("USB")) }

/** How a setting is shown. The meter says which ones it has: one without an entry here is left out. */
class SettingInfo(
    val path: String, val group: SettingGroup, val title: Say, val detail: Say? = null,
    val names: Map<String, Say> = emptyMap(), val fixed: List<String> = emptyList(), val range: IntProgression? = null, val number: ((Int) -> Say)? = null,
) {
    companion object {
        /**
         * Left out on purpose: the battery's correction (a calibration), the clock profile (above the chip's rating on
         * some models) and the mask of hidden tips.
         */
        val all = listOf(
            SettingInfo("display.brightness", SettingGroup.Display, say(R.string.set_brightness), range = 10..100 step 5) { say(R.string.percent, it) },
            SettingInfo("display.backlight_timeout_s", SettingGroup.Display, say(R.string.set_dim_after)) { if (it == 0) say(R.string.never) else if (it < 60) say(R.string.seconds, it) else say(R.string.minutes, it / 60) },
            SettingInfo("display.backlight_idle_percent", SettingGroup.Display, say(R.string.set_dim_level)) { if (it == 0) say(R.string.dark) else say(R.string.of_brightness, it) },
            SettingInfo("display.language", SettingGroup.Display, say(R.string.set_language), names = mapOf("en" to say(R.string.lang_en), "es" to say(R.string.lang_es), "de" to say(R.string.lang_de), "fr" to say(R.string.lang_fr),
                "it" to say(R.string.lang_it), "ru" to say(R.string.lang_ru), "uk" to say(R.string.lang_uk), "sk" to say(R.string.lang_sk), "pl" to say(R.string.lang_pl), "nl" to say(R.string.lang_nl), "ko" to say(R.string.lang_ko), "fa" to say(R.string.lang_fa), "zh-CN" to say(R.string.lang_zh))),
            SettingInfo("display.battery", SettingGroup.Display, say(R.string.set_battery_display), names = mapOf("icon" to say(R.string.icon), "volts" to say(R.string.volts), "percent" to say(R.string.percentage))),
            SettingInfo("display.menu_contrast", SettingGroup.Display, say(R.string.set_menu_contrast), names = mapOf("theme" to say(R.string.from_theme), "high" to say(R.string.high))),
            SettingInfo("display.clock_indicator", SettingGroup.Display, say(R.string.set_clock_indicator)),
            SettingInfo("display.menu_left_step", SettingGroup.Display, say(R.string.set_left_step), say(R.string.set_left_step_detail)),
            SettingInfo("power_off_minutes", SettingGroup.Power, say(R.string.set_power_off)) { if (it == 0) say(R.string.never) else say(R.string.minutes, it) },
            SettingInfo("power.wake", SettingGroup.Power, say(R.string.set_wake), names = mapOf("off" to say(R.string.no), "dmm" to say(R.string.page_dmm), "scope" to say(R.string.page_scope), "both" to say(R.string.both))),
            SettingInfo("hold_ms", SettingGroup.Power, say(R.string.set_hold_off)) { say(R.string.seconds, fixed(it / 1000.0, if (it % 1000 == 0) 0 else 1)) },
            SettingInfo("multimeter.large_reading", SettingGroup.Dmm, say(R.string.set_large)),
            SettingInfo("multimeter.remember_function", SettingGroup.Dmm, say(R.string.set_remember)),
            SettingInfo("multimeter.continuity_flash", SettingGroup.Dmm, say(R.string.set_continuity_flash)),
            SettingInfo("multimeter.lead_notice", SettingGroup.Dmm, say(R.string.set_lead_notice), names = mapOf("0" to say(R.string.lead_every), "1" to say(R.string.lead_jack), "2" to say(R.string.never)), fixed = listOf("0", "1", "2")),
            SettingInfo("display.dmm_adjustment_popups", SettingGroup.Dmm, say(R.string.set_popups)),
            SettingInfo("scope.record_points", SettingGroup.Scope, say(R.string.set_record_points)) { say(R.string.thousand, it / 1024) },
            SettingInfo("scope.equivalent_time", SettingGroup.Scope, say(R.string.set_equivalent), say(R.string.set_equivalent_detail), names = mapOf("0" to say(R.string.off), "1" to say(R.string.on))),
            SettingInfo("scope.interleave_mode", SettingGroup.Scope, say(R.string.set_interleave), names = mapOf("0" to say(R.string.off), "1" to say(R.string.on), "2" to say(R.string.automatic))),
            SettingInfo("display.swap_channels", SettingGroup.Scope, say(R.string.set_swap)),
            SettingInfo("display.show_fps", SettingGroup.Scope, say(R.string.set_fps), say(R.string.set_fps_detail)),
            SettingInfo("display.show_sample_rate", SettingGroup.Scope, say(R.string.set_rate), say(R.string.set_rate_detail)),
            SettingInfo("display.pan_moves_waveform", SettingGroup.Scope, say(R.string.set_pan), say(R.string.set_pan_detail)),
            SettingInfo("display.scope_adjustment_popups", SettingGroup.Scope, say(R.string.set_popups)),
            SettingInfo("scope.keys.auto", SettingGroup.Scope, say(R.string.set_auto_key), names = mapOf("quick" to say(R.string.quick), "classic" to say(R.string.classic))),
            SettingInfo("scope.keys.keep_offset", SettingGroup.Scope, say(R.string.set_keep_offset)),
            SettingInfo("scope.keys.keep_zoom", SettingGroup.Scope, say(R.string.set_keep_zoom)),
            SettingInfo("scope.keys.f2_hold", SettingGroup.Scope, say(R.string.set_f2_hold), names = mapOf("home_view" to say(R.string.home_view), "reset_zoom_pan" to say(R.string.zoom_pan))),
            SettingInfo("scope.keys.f4_hold", SettingGroup.Scope, say(R.string.set_f4_hold), names = mapOf("cursor_settings" to say(R.string.tab_cursors), "measurements" to say(R.string.tab_measure), "acquisition" to say(R.string.acquisition), "record_memory" to say(R.string.set_record_points), "interleave_ch1" to say(R.string.interleave))),
            SettingInfo("scope.keys.invert_scale", SettingGroup.Scope, say(R.string.set_invert_scale)),
            SettingInfo("generator.startup_output", SettingGroup.Gen, say(R.string.set_gen_startup), names = mapOf("off" to say(R.string.off_f), "restore" to say(R.string.as_it_was))),
            SettingInfo("generator.reference_output", SettingGroup.Gen, say(R.string.set_reference), say(R.string.set_reference_detail)),
            SettingInfo("usb.controller", SettingGroup.Usb, say(R.string.set_usb), say(R.string.set_usb_detail), names = mapOf("disabled" to say(R.string.off), "enabled" to say(R.string.on), "auto" to say(R.string.automatic))),
        )
        private val byPath = all.associateBy { it.path }
        fun of(path: String) = byPath[path]

        /** `total,count,item,item...`: the total and the items. Null: the firmware does not know the command. */
        fun page(answer: String): Pair<Int, List<String>>? {
            val f = answer.split(',').map { it.trim() }
            val total = f[0].toIntOrNull() ?: return null
            val count = f.getOrNull(1)?.toIntOrNull() ?: return null
            return if (f.size == count + 2) total to f.drop(2) else null
        }
    }
}
