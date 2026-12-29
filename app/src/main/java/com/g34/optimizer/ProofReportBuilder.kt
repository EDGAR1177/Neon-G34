package com.g34.optimizer

/** Relatorio ANTES -> ESCRITA -> DEPOIS -> VEREDITO. A telemetria nunca entra na contagem. */
object ProofReportBuilder {

    fun build(
        title: String, header: List<Pair<String, String>>, changes: List<Change>, telemetry: List<String>
    ): String = buildString {
        appendLine("NEON G34 - $title")
        header.forEach { (k, v) -> appendLine("$k: $v") }
        appendLine()
        appendLine("== INTERVENCOES (ANTES -> ESCRITA -> DEPOIS) ==")
        if (changes.isEmpty()) appendLine("Nenhuma.")
        changes.forEach { c ->
            appendLine("[${c.status}] ${c.layer} ${c.pkg}")
            appendLine("    antes: ${c.before} | pedido: ${c.requested} | depois: ${c.after}")
            if (c.detail.isNotBlank()) appendLine("    obs: ${c.detail}")
        }
        appendLine()
        appendLine("== RESUMO ==")
        Status.entries.forEach { s -> appendLine("$s: ${changes.count { it.status == s }}") }
        val done = changes.count { it.status == Status.APLICADO_CONFIRMADO }
        appendLine("VEREDITO: $done mudanca(s) comprovada(s) por leitura depois da escrita.")
        appendLine("Uma mudanca comprovada nao garante mais FPS nem menos calor.")
        appendLine()
        appendLine("== TELEMETRIA (nao conta como intervencao) ==")
        telemetry.forEach { appendLine(it) }
    }

    fun telemetry(thermal: Parsers.Thermal, extra: List<String> = emptyList()): List<String> {
        val lines = mutableListOf(
            "thermal status: ${thermal.status ?: "indisponivel"}",
            "skin: ${thermal.skinC?.let { "$it C" } ?: "indisponivel"}",
            "bateria: ${thermal.batteryC?.let { "$it C" } ?: "indisponivel"}"
        )
        if (thermal.throttling) {
            lines += "THERMAL_THROTTLE_ACTIVE: o aparelho esta quente e o hardware esta cortando clock."
            lines += "Tire a capa, nao jogue carregando e espere esfriar."
        }
        return lines + extra
    }
}
