package com.g34.optimizer

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

enum class Status { APLICADO_CONFIRMADO, JA_ESTAVA, SKIPPED_UNSUPPORTED, NEEDS_PERMISSION, ERRO_REAL }

data class Change(
    val layer: String, val pkg: String, val before: String, val requested: String,
    val after: String, val status: Status, val detail: String = ""
)

/** Persistencia do estado original (SharedPreferences no app). */
interface Store {
    fun read(): String
    /** Precisa gravar de imediato: e chamado antes de cada escrita. */
    fun write(value: String)
}

/** Ajustes que o proprio app escreve pela API do Android (exigem WRITE_SETTINGS). */
interface AppSettings {
    fun canWrite(): Boolean
    fun brightnessMode(): Int?
    fun setBrightnessMode(mode: Int): Boolean
}

data class Profile(
    val target: String,
    val downscale: Float = 1.0f,
    val background: List<String> = DEFAULT_BACKGROUND,
    val whitelist: Set<String> = emptySet()
) {
    companion object {
        const val OPENNOW = "com.opencloudgaming.opennow"
        val DEFAULT_BACKGROUND = listOf(
            "com.zhiliaoapp.musically", "com.twitter.android", "com.instagram.android", "com.shopee.br"
        )
    }

    /** Nunca inclui o jogo, a lista protegida ou o OpenNOW. */
    fun backgroundTargets() = background.distinct().filter {
        Parsers.validPackage(it) && it != target && it != OPENNOW && it !in whitelist
    }
}

class OptimizationEngine(
    private val shell: Shell,
    private val store: Store,
    private val settings: AppSettings,
    private val installed: (String) -> Boolean,
    private val progress: (String) -> Unit = {}
) {
    companion object {
        private const val OP = "RUN_ANY_IN_BACKGROUND"
        private val APPOP_MODES = setOf("allow", "ignore", "deny", "foreground", "default")
    }

    // ---------------- snapshot ----------------

    private fun snapshot(): JSONObject {
        val text = store.read()
        return if (text.isBlank()) JSONObject().put("entries", JSONObject())
        else runCatching { JSONObject(text) }.getOrElse { JSONObject().put("entries", JSONObject()) }
    }

    fun savedTarget(): String = snapshot().optString("target")

    fun pendingCount(): Int = snapshot().getJSONObject("entries").length()

    /** Guarda o original uma unica vez; reaplicar nao o sobrescreve. */
    private fun remember(target: String, key: String, original: String, requested: String) {
        val data = snapshot()
        data.put("target", target)
        val entries = data.getJSONObject("entries")
        val entry = entries.optJSONObject(key) ?: JSONObject().put("original", original)
        entry.put("applied", requested)
        entries.put(key, entry)
        store.write(data.toString())
    }

    private fun forget(key: String) {
        val data = snapshot()
        data.getJSONObject("entries").remove(key)
        store.write(data.toString())
    }

    // ---------------- otimizacao ----------------

    fun optimize(profile: Profile): List<Change> {
        require(Parsers.validPackage(profile.target)) { "pacote invalido" }
        val changes = mutableListOf<Change>()
        // Trocar de jogo: primeiro desfaz o perfil anterior.
        if (pendingCount() > 0 && savedTarget() != profile.target) changes += restoreProfile()
        if (!installed(profile.target)) {
            changes += Change("alvo", profile.target, "-", "-", "-", Status.ERRO_REAL, "jogo nao instalado")
            return changes
        }
        for (app in profile.backgroundTargets()) {
            if (!installed(app)) {
                changes += Change("appops", app, "-", "ignore", "-", Status.SKIPPED_UNSUPPORTED, "nao instalado")
                continue
            }
            progress("Segundo plano: $app")
            changes += safely("appops", app) { appOps(profile.target, app) }
            changes += safely("standby", app) { standby(profile.target, app) }
        }
        progress("Game Overlay e Game Mode")
        changes += safely("game_overlay", profile.target) { overlay(profile.target, profile.downscale) }
        changes += safely("game_mode", profile.target) { gameMode(profile.target) }
        progress("Tela em 60 Hz")
        changes += safely("peak_refresh_rate", "sistema") { refresh(profile.target, "peak_refresh_rate") }
        changes += safely("min_refresh_rate", "sistema") { refresh(profile.target, "min_refresh_rate") }
        changes += safely("brilho_automatico", "sistema") { brightness(profile.target) }
        progress("Compilando o jogo (pode levar alguns minutos)")
        changes += safely("compilacao_art", profile.target) { compile(profile.target) }
        return changes
    }

    /** Uma camada com erro nunca interrompe as outras. */
    private fun safely(layer: String, pkg: String, block: () -> Change): Change = try {
        block()
    } catch (e: Exception) {
        Change(layer, pkg, "?", "-", "?", Status.ERRO_REAL, e.message ?: e.javaClass.simpleName)
    }

    private fun readAppOp(pkg: String): Pair<String?, CmdResult> {
        val r = shell.run("cmd", "appops", "get", pkg, OP)
        return (if (r.ok) Parsers.appOp(r.stdout, OP) else null) to r
    }

    private fun appOps(target: String, pkg: String): Change {
        val (before, read) = readAppOp(pkg)
        if (before == null) return Change("appops", pkg, "?", "ignore", "?", Status.ERRO_REAL, "leitura: ${read.error}")
        if (before == "ignore") return Change("appops", pkg, before, "ignore", before, Status.JA_ESTAVA)
        remember(target, "appops|$pkg", before, "ignore")
        val write = shell.run("cmd", "appops", "set", pkg, OP, "ignore")
        val after = readAppOp(pkg).first ?: "?"
        return if (after == "ignore") Change("appops", pkg, before, "ignore", after, Status.APLICADO_CONFIRMADO)
        else {
            forget("appops|$pkg")
            Change("appops", pkg, before, "ignore", after, Status.ERRO_REAL, write.error)
        }
    }

    private fun readBucket(pkg: String): Int? {
        val r = shell.run("am", "get-standby-bucket", pkg)
        return if (r.ok) Parsers.bucket(r.stdout) else null
    }

    private fun standby(target: String, pkg: String): Change {
        val before = readBucket(pkg)
            ?: return Change("standby", pkg, "?", "rare", "?", Status.SKIPPED_UNSUPPORTED, "leitura indisponivel")
        // 40 = rare, 45 = restricted: ja e igual ou mais restrito.
        if (before >= 40) return Change("standby", pkg, "$before", "rare", "$before", Status.JA_ESTAVA)
        remember(target, "standby|$pkg", "$before", "40")
        val write = shell.run("am", "set-standby-bucket", pkg, "rare")
        val after = readBucket(pkg)
        return if (after == 40) Change("standby", pkg, "$before", "rare", "$after", Status.APLICADO_CONFIRMADO)
        else {
            forget("standby|$pkg")
            Change("standby", pkg, "$before", "rare", "${after ?: "?"}", Status.SKIPPED_UNSUPPORTED,
                "o sistema nao aceitou" + if (write.ok) "" else " (${write.error})")
        }
    }

    private fun deviceConfig(pkg: String): String? {
        val r = shell.run("device_config", "get", "game_overlay", pkg)
        return if (r.ok) r.stdout.trim().ifEmpty { "null" } else null
    }

    private fun writeDeviceConfig(pkg: String, value: String): CmdResult =
        if (value == "null") shell.run("device_config", "delete", "game_overlay", pkg)
        else shell.run("device_config", "put", "game_overlay", pkg, value)

    private fun performanceConfig(pkg: String): Parsers.ModeConfig? {
        val r = shell.run("cmd", "game", "list-configs", pkg)
        return if (r.ok) Parsers.modeConfig(r.stdout, 2) else null
    }

    private fun scaleArg(scaling: Float) =
        if (scaling <= 0f || scaling >= 0.999f) "disable" else String.format(Locale.ROOT, "%.2f", scaling)

    private fun matches(config: Parsers.ModeConfig?, downscale: Float): Boolean {
        if (config == null || config.fps != 60) return false
        return if (downscale >= 0.999f) config.scaling < 0f || config.scaling >= 0.999f
        else abs(config.scaling - downscale) < 0.01f
    }

    private fun describe(config: Parsers.ModeConfig?) =
        if (config == null) "sem ajuste" else "escala=${config.scaling} fps=${config.fps}"

    private fun setPerformance(pkg: String, scaling: Float, fps: Int) = shell.run(
        "cmd", "game", "set", "--mode", "2", "--downscale", scaleArg(scaling),
        "--fps", if (fps <= 0) "disable" else "$fps", pkg
    )

    private fun overlay(target: String, downscale: Float): Change {
        val layer = "game_overlay"
        val wanted = "fps=60 escala=" + if (downscale >= 0.999f) "original" else scaleArg(downscale)
        val oldValue = deviceConfig(target)
            ?: return Change(layer, target, "?", wanted, "?", Status.SKIPPED_UNSUPPORTED, "device_config indisponivel")
        val oldEffective = performanceConfig(target)
        if (matches(oldEffective, downscale)) {
            return Change(layer, target, describe(oldEffective), wanted, describe(oldEffective), Status.JA_ESTAVA)
        }
        // Mantem os outros modos que ja existiam no overlay.
        val mine = "mode=2," + (if (downscale < 0.999f) "downscaleFactor=${scaleArg(downscale)}," else "") + "fps=60"
        val others = if (oldValue == "null") emptyList()
        else oldValue.split(":").filterNot { it.split(",").contains("mode=2") }
        val newValue = (listOf(mine) + others).joinToString(":")
        val original = JSONObject().put("config", oldValue)
            .put("scaling", (oldEffective?.scaling ?: -1f).toDouble())
            .put("fps", oldEffective?.fps ?: 0)
            .put("had", oldEffective != null).toString()
        remember(target, "overlay|$target", original, newValue)

        val write = writeDeviceConfig(target, newValue)
        var effective = performanceConfig(target)
        var how = "device_config"
        if (!matches(effective, downscale)) {
            // Um ajuste de usuario tem prioridade sobre o overlay: usa o "cmd game set".
            setPerformance(target, downscale, 60)
            effective = performanceConfig(target)
            how = "cmd game set"
        }
        return if (matches(effective, downscale)) {
            Change(layer, target, describe(oldEffective), wanted, describe(effective), Status.APLICADO_CONFIRMADO, how)
        } else {
            restoreOne("overlay|$target")
            Change(layer, target, describe(oldEffective), wanted, describe(effective), Status.SKIPPED_UNSUPPORTED,
                "o firmware rejeitou" + if (write.ok) "" else " (${write.error})")
        }
    }

    private fun listModes(pkg: String): String {
        val r = shell.run("cmd", "game", "list-modes", pkg)
        return if (r.ok) r.stdout else ""
    }

    private fun gameMode(target: String): Change {
        val layer = "game_mode"
        val modes = listModes(target)
        val before = Parsers.currentMode(modes)
            ?: return Change(layer, target, "?", "performance", "?", Status.SKIPPED_UNSUPPORTED, "Game Mode indisponivel")
        if (before == "performance") return Change(layer, target, before, "performance", before, Status.JA_ESTAVA)
        if ("performance" !in Parsers.availableModes(modes)) {
            return Change(layer, target, before, "performance", before, Status.SKIPPED_UNSUPPORTED,
                "o jogo nao oferece o modo performance")
        }
        remember(target, "mode|$target", before, "performance")
        val write = shell.run("cmd", "game", "mode", "performance", target)
        val after = Parsers.currentMode(listModes(target)) ?: "?"
        return if (after == "performance") Change(layer, target, before, "performance", after, Status.APLICADO_CONFIRMADO)
        else {
            forget("mode|$target")
            Change(layer, target, before, "performance", after, Status.SKIPPED_UNSUPPORTED, write.error)
        }
    }

    private fun readSetting(name: String): String? {
        val r = shell.run("settings", "get", "system", name)
        return if (r.ok) r.stdout.trim().ifEmpty { "null" } else null
    }

    private fun writeSetting(name: String, value: String): CmdResult =
        if (value == "null") shell.run("settings", "delete", "system", name)
        else shell.run("settings", "put", "system", name, value)

    private fun sameNumber(a: String?, b: String) =
        a == b || (a?.toFloatOrNull() != null && a.toFloatOrNull() == b.toFloatOrNull())

    private fun refresh(target: String, name: String): Change {
        val before = readSetting(name)
            ?: return Change(name, "sistema", "?", "60.0", "?", Status.ERRO_REAL, "leitura falhou")
        if (sameNumber(before, "60.0")) return Change(name, "sistema", before, "60.0", before, Status.JA_ESTAVA)
        remember(target, "setting|$name", before, "60.0")
        val write = writeSetting(name, "60.0")
        val after = readSetting(name) ?: "?"
        return if (sameNumber(after, "60.0")) Change(name, "sistema", before, "60.0", after, Status.APLICADO_CONFIRMADO)
        else {
            forget("setting|$name")
            Change(name, "sistema", before, "60.0", after, Status.ERRO_REAL, write.error)
        }
    }

    /** Desliga o brilho automatico durante o jogo, sem mudar o nivel atual. */
    private fun brightness(target: String): Change {
        val layer = "brilho_automatico"
        val before = settings.brightnessMode()
            ?: return Change(layer, "sistema", "?", "0", "?", Status.SKIPPED_UNSUPPORTED, "leitura indisponivel")
        if (before == 0) return Change(layer, "sistema", "0", "0", "0", Status.JA_ESTAVA)
        if (!settings.canWrite()) {
            return Change(layer, "sistema", "$before", "0", "$before", Status.NEEDS_PERMISSION,
                "libere 'Modificar configuracoes do sistema' em Checar Permissoes")
        }
        remember(target, "brightness", "$before", "0")
        val ok = settings.setBrightnessMode(0)
        val after = settings.brightnessMode()
        return if (ok && after == 0) Change(layer, "sistema", "$before", "0", "0", Status.APLICADO_CONFIRMADO)
        else {
            forget("brightness")
            Change(layer, "sistema", "$before", "0", "${after ?: "?"}", Status.ERRO_REAL, "escrita recusada")
        }
    }

    private fun compileStatus(pkg: String): String {
        val r = shell.run(listOf("dumpsys", "package", pkg), 30_000)
        return Parsers.compileStatus(r.stdout.substringAfter("Dexopt state:", "")) ?: "desconhecido"
    }

    private fun compile(target: String): Change {
        val layer = "compilacao_art"
        val before = compileStatus(target)
        val r = shell.run(listOf("cmd", "package", "compile", "-m", "speed-profile", "-f", target), 600_000)
        val after = compileStatus(target)
        val success = r.ok && r.stdout.contains("Success")
        val status = when {
            !success -> Status.ERRO_REAL
            after == "speed-profile" && before == after -> Status.JA_ESTAVA
            after == "speed-profile" -> Status.APLICADO_CONFIRMADO
            else -> Status.SKIPPED_UNSUPPORTED
        }
        val detail = when (status) {
            Status.ERRO_REAL -> r.error
            Status.SKIPPED_UNSUPPORTED -> "sem perfil de uso ainda: jogue algumas partidas e otimize de novo"
            else -> ""
        }
        return Change(layer, target, before, "speed-profile", after, status, detail)
    }

    /** Manutencao opcional, fora da contagem de otimizacoes. */
    fun backgroundDexopt(): CmdResult = shell.run(listOf("cmd", "package", "bg-dexopt-job"), 900_000)

    fun trimCaches(): CmdResult = shell.run(listOf("pm", "trim-caches", "999G"), 120_000)

    // ---------------- restauracao ----------------

    fun restoreProfile(): List<Change> {
        val keys = snapshot().getJSONObject("entries").keys().asSequence().toList()
        // Game Mode volta antes do overlay (o modo performance depende dele).
        return keys.sortedBy { if (it.startsWith("mode|")) 0 else 1 }.map { key ->
            progress("Restaurando $key")
            try {
                restoreOne(key)
            } catch (e: Exception) {
                Change(layerOf(key), pkgOf(key), "?", "-", "?", Status.ERRO_REAL, e.message ?: "falha")
            }
        }
    }

    private fun layerOf(key: String) = when {
        key.startsWith("setting|") -> key.substringAfter("|")
        key == "brightness" -> "brilho_automatico"
        key.startsWith("mode|") -> "game_mode"
        key.startsWith("overlay|") -> "game_overlay"
        else -> key.substringBefore("|")
    }

    private fun pkgOf(key: String) =
        if (key.startsWith("setting|") || key == "brightness") "sistema" else key.substringAfter("|")

    private fun restoreOne(key: String): Change {
        val layer = layerOf(key)
        val pkg = pkgOf(key)
        val entry = snapshot().getJSONObject("entries").getJSONObject(key)
        val original = entry.getString("original")
        val applied = entry.getString("applied")

        fun result(before: String, after: String, ok: Boolean, detail: String): Change {
            if (ok) forget(key)
            return Change(layer, pkg, before, original, after,
                if (ok) Status.APLICADO_CONFIRMADO else Status.ERRO_REAL, detail)
        }

        fun simple(read: () -> String?, write: (String) -> Unit): Change {
            val current = read() ?: return result("?", "?", false, "leitura falhou; continua pendente")
            if (sameNumber(current, original)) {
                forget(key)
                return Change(layer, pkg, current, original, current, Status.JA_ESTAVA)
            }
            if (!sameNumber(current, applied)) {
                forget(key)
                return Change(layer, pkg, current, original, current, Status.JA_ESTAVA,
                    "alterado por fora depois da otimizacao: mantido")
            }
            write(original)
            val after = read() ?: "?"
            return result(current, after, sameNumber(after, original), "")
        }

        if (!Parsers.validPackage(pkg) && pkg != "sistema") return result("?", "?", false, "registro invalido")
        // App desinstalado: nao ha o que restaurar.
        if (pkg != "sistema" && !installed(pkg)) {
            forget(key)
            return Change(layer, pkg, "-", original, "-", Status.SKIPPED_UNSUPPORTED, "app desinstalado")
        }
        return when {
            key.startsWith("appops|") && original in APPOP_MODES ->
                simple({ readAppOp(pkg).first }) { shell.run("cmd", "appops", "set", pkg, OP, it) }
            key.startsWith("standby|") ->
                simple({ readBucket(pkg)?.toString() }) { shell.run("am", "set-standby-bucket", pkg, it) }
            key.startsWith("setting|") ->
                simple({ readSetting(layer) }) { writeSetting(layer, it) }
            key.startsWith("mode|") ->
                simple({ Parsers.currentMode(listModes(pkg)) }) { shell.run("cmd", "game", "mode", it, pkg) }
            key == "brightness" -> {
                if (!settings.canWrite()) {
                    Change(layer, pkg, "?", original, "?", Status.NEEDS_PERMISSION, "continua pendente")
                } else simple({ settings.brightnessMode()?.toString() }) { settings.setBrightnessMode(it.toInt()) }
            }
            key.startsWith("overlay|") -> {
                val saved = JSONObject(original)
                val config = saved.getString("config")
                writeDeviceConfig(pkg, config)
                val had = saved.getBoolean("had")
                val old = Parsers.ModeConfig(saved.getDouble("scaling").toFloat(), saved.getInt("fps"))
                if (performanceConfig(pkg) != (if (had) old else null)) {
                    if (had) setPerformance(pkg, old.scaling, old.fps)
                    else shell.run("cmd", "game", "reset", "--mode", "2", pkg)
                }
                val after = performanceConfig(pkg)
                val ok = deviceConfig(pkg) == config && after == (if (had) old else null)
                if (ok) forget(key)
                Change(layer, pkg, "perfil NEON", describe(if (had) old else null), describe(after),
                    if (ok) Status.APLICADO_CONFIRMADO else Status.ERRO_REAL, "")
            }
            else -> result("?", "?", false, "registro desconhecido")
        }
    }
}
