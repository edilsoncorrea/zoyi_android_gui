package app.zoyi.scope.core

/** One of the meter's own settings: its path, its value and choices as OpenOSC writes them (JSON). */
data class DeviceSetting(val path: String, val value: String, val choices: List<String>) {
    val info get() = SettingInfo.of(path)
    val isSwitch get() = value == "true" || value == "false"
    fun label(raw: String) = info?.names?.get(raw.trim('"')) ?: info?.number?.let { n -> raw.toIntOrNull()?.let(n) } ?: raw.trim('"')
}

enum class SettingGroup(val title: String) { Display("Tela"), Power("Energia"), Dmm("Multímetro"), Scope("Osciloscópio"), Gen("Gerador"), Usb("USB") }

/** How a setting is shown. The meter says which ones it has: one without an entry here is left out. */
class SettingInfo(
    val path: String, val group: SettingGroup, val title: String, val detail: String? = null,
    val names: Map<String, String> = emptyMap(), val fixed: List<String> = emptyList(), val range: IntProgression? = null, val number: ((Int) -> String)? = null,
) {
    companion object {
        /**
         * Left out on purpose: the battery's correction (a calibration), the clock profile (above the chip's rating on
         * some models) and the mask of hidden tips.
         */
        val all = listOf(
            SettingInfo("display.brightness", SettingGroup.Display, "Brilho", range = 10..100 step 5) { "$it %" },
            SettingInfo("display.backlight_timeout_s", SettingGroup.Display, "Reduzir a luz após") { if (it == 0) "Nunca" else if (it < 60) "$it s" else "${it / 60} min" },
            SettingInfo("display.backlight_idle_percent", SettingGroup.Display, "Luz reduzida") { if (it == 0) "Apagada" else "$it % do brilho" },
            SettingInfo("display.language", SettingGroup.Display, "Idioma", names = mapOf("en" to "Inglês", "es" to "Espanhol", "de" to "Alemão", "fr" to "Francês",
                "it" to "Italiano", "ru" to "Russo", "uk" to "Ucraniano", "sk" to "Eslovaco", "pl" to "Polonês", "nl" to "Holandês", "ko" to "Coreano", "fa" to "Persa", "zh-CN" to "Chinês")),
            SettingInfo("display.battery", SettingGroup.Display, "Bateria na tela", names = mapOf("icon" to "Ícone", "volts" to "Volts", "percent" to "Percentual")),
            SettingInfo("display.menu_contrast", SettingGroup.Display, "Contraste do menu", names = mapOf("theme" to "Do tema", "high" to "Alto")),
            SettingInfo("display.clock_indicator", SettingGroup.Display, "Indicador do clock"),
            SettingInfo("display.menu_left_step", SettingGroup.Display, "Seta esquerda muda o valor", "Nos menus. Desligado, ela volta"),
            SettingInfo("power_off_minutes", SettingGroup.Power, "Desligar sozinho após") { if (it == 0) "Nunca" else "$it min" },
            SettingInfo("power.wake", SettingGroup.Power, "Acordar com uma medição", names = mapOf("off" to "Não", "dmm" to "Multímetro", "scope" to "Osciloscópio", "both" to "Os dois")),
            SettingInfo("hold_ms", SettingGroup.Power, "Segurar para desligar") { "${it / 1000.0} s".replace('.', ',').replace(",0", "") },
            SettingInfo("multimeter.large_reading", SettingGroup.Dmm, "Leitura grande"),
            SettingInfo("multimeter.remember_function", SettingGroup.Dmm, "Lembrar a última função"),
            SettingInfo("multimeter.continuity_flash", SettingGroup.Dmm, "Piscar na continuidade"),
            SettingInfo("multimeter.lead_notice", SettingGroup.Dmm, "Aviso das pontas", names = mapOf("0" to "A cada troca de função", "1" to "Só quando muda o borne", "2" to "Nunca"), fixed = listOf("0", "1", "2")),
            SettingInfo("display.dmm_adjustment_popups", SettingGroup.Dmm, "Mostrar os ajustes ao mudar"),
            SettingInfo("scope.record_points", SettingGroup.Scope, "Pontos do registro") { "${it / 1024} mil" },
            SettingInfo("scope.equivalent_time", SettingGroup.Scope, "Tempo equivalente", "Só para sinais repetitivos", names = mapOf("0" to "Desligado", "1" to "Ligado")),
            SettingInfo("scope.interleave_mode", SettingGroup.Scope, "Intercalar os canais", names = mapOf("0" to "Desligado", "1" to "Ligado", "2" to "Automático")),
            SettingInfo("display.swap_channels", SettingGroup.Scope, "Trocar CH1 e CH2"),
            SettingInfo("display.show_fps", SettingGroup.Scope, "Mostrar quadros por segundo", "Ou isto ou a taxa de amostras"),
            SettingInfo("display.show_sample_rate", SettingGroup.Scope, "Mostrar a taxa de amostras", "Ou isto ou os quadros por segundo"),
            SettingInfo("display.pan_moves_waveform", SettingGroup.Scope, "As setas movem a onda", "Desligado, movem a janela"),
            SettingInfo("display.scope_adjustment_popups", SettingGroup.Scope, "Mostrar os ajustes ao mudar"),
            SettingInfo("scope.keys.auto", SettingGroup.Scope, "Tecla AUTO", names = mapOf("quick" to "Rápida", "classic" to "Clássica")),
            SettingInfo("scope.keys.keep_offset", SettingGroup.Scope, "AUTO mantém o 0 V no lugar"),
            SettingInfo("scope.keys.keep_zoom", SettingGroup.Scope, "Manter o zoom"),
            SettingInfo("scope.keys.f2_hold", SettingGroup.Scope, "Segurar F2", names = mapOf("home_view" to "Centraliza tudo", "reset_zoom_pan" to "Só zoom e posição")),
            SettingInfo("scope.keys.f4_hold", SettingGroup.Scope, "Segurar F4", names = mapOf("cursor_settings" to "Cursores", "measurements" to "Medidas", "acquisition" to "Aquisição", "record_memory" to "Pontos do registro", "interleave_ch1" to "Intercalar")),
            SettingInfo("scope.keys.invert_scale", SettingGroup.Scope, "Inverter as teclas de escala"),
            SettingInfo("generator.startup_output", SettingGroup.Gen, "Saída ao entrar no gerador", names = mapOf("off" to "Desligada", "restore" to "Como estava")),
            SettingInfo("generator.reference_output", SettingGroup.Gen, "Referência de 1 kHz", "Para compensar a ponta de prova"),
            SettingInfo("usb.controller", SettingGroup.Usb, "Controlador USB", "No automático, os carregadores USB-C funcionam melhor", names = mapOf("disabled" to "Desligado", "enabled" to "Ligado", "auto" to "Automático")),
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
