package com.g34.optimizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val GAME = "com.example.game"
private const val APP = "com.zhiliaoapp.musically"

/** Android de mentira, com as saidas no formato real do Android 15. */
private class FakeAndroid : Shell {
    val appops = mutableMapOf<String, String>()
    val buckets = mutableMapOf(APP to 10)
    val settings = mutableMapOf<String, String>()
    var overlay: String? = null
    var mode = "standard"
    var userConfig: Pair<String, String>? = null // escala, fps definidos por "cmd game set"
    var rejectOverlay = false
    var broken = false
    val log = mutableListOf<String>()

    private fun ok(out: String = "") = CmdResult(0, out, "")

    override fun run(args: List<String>, timeoutMs: Long): CmdResult {
        val c = args.joinToString(" ")
        log += c
        if (broken) return CmdResult(-1, "", "Shizuku sem conexao")
        return when {
            c.startsWith("cmd appops get") -> ok(appops[args[3]]?.let { "RUN_ANY_IN_BACKGROUND: $it" }
                ?: "No operations.\nDefault mode: allow")
            c.startsWith("cmd appops set") -> ok().also { if (args[5] == "default") appops.remove(args[3]) else appops[args[3]] = args[5] }
            c.startsWith("am get-standby-bucket") -> ok("${buckets[args[2]] ?: 10}")
            c.startsWith("am set-standby-bucket") -> ok().also { buckets[args[2]] = if (args[3] == "rare") 40 else args[3].toInt() }
            c.startsWith("device_config get") -> ok(overlay ?: "null")
            c.startsWith("device_config put") -> ok().also { overlay = args[4] }
            c.startsWith("device_config delete") -> ok().also { overlay = null }
            c.startsWith("cmd game list-modes") -> ok("$GAME current mode: $mode, available game modes: [standard,performance]")
            c.startsWith("cmd game list-configs") -> ok(configs())
            c.startsWith("cmd game mode") -> ok().also { mode = args[3] }
            c.startsWith("cmd game set") -> ok().also {
                if (!rejectOverlay) userConfig = (if (args[6] == "disable") "-1.0" else args[6].toFloat().toString()) to args[8]
            }
            c.startsWith("cmd game reset") -> ok().also { userConfig = null }
            c.startsWith("settings get") -> ok(settings[args[3]] ?: "null")
            c.startsWith("settings put") -> ok().also { settings[args[3]] = args[4] }
            c.startsWith("settings delete") -> ok().also { settings.remove(args[3]) }
            c.startsWith("dumpsys package") -> ok("Dexopt state:\n  [status=speed-profile]")
            c.startsWith("cmd package compile") -> ok("Success")
            else -> CmdResult(1, "", "desconhecido")
        }
    }

    private fun configs(): String {
        val fromOverlay = overlay?.split(":")?.firstOrNull { it.startsWith("mode=2,") }?.takeUnless { rejectOverlay }?.let { s ->
            val scale = Regex("downscaleFactor=([0-9.]+)").find(s)?.groupValues?.get(1)?.toFloat()?.toString() ?: "-1.0"
            scale to Regex("fps=([0-9]+)").find(s)!!.groupValues[1]
        }
        val effective = userConfig ?: fromOverlay ?: return "No intervention found for package $GAME"
        return "Modes: {2=[Game Mode:2,Scaling:${effective.first},Use Angle:false,Fps:${effective.second},Loading Boost Duration:-1]}"
    }
}

class OptimizationEngineTest {
    private val android = FakeAndroid()
    private var saved = ""
    private var canWrite = true
    private var brightness = 1
    private val engine = OptimizationEngine(android, object : Store {
        override fun read() = saved
        override fun write(value: String) { saved = value }
    }, object : AppSettings {
        override fun canWrite() = canWrite
        override fun brightnessMode() = brightness
        override fun setBrightnessMode(mode: Int) = true.also { brightness = mode }
    }, { it == GAME || it == APP || it == "com.example.other" })

    private fun status(list: List<Change>, layer: String) = list.first { it.layer == layer }.status

    @Test
    fun appliesAndRestoresEverything() {
        val applied = engine.optimize(Profile(GAME, 0.8f))
        for (layer in listOf("appops", "standby", "game_overlay", "game_mode", "peak_refresh_rate", "brilho_automatico")) {
            assertEquals(layer, Status.APLICADO_CONFIRMADO, status(applied.filter { it.pkg != "com.twitter.android" }, layer))
        }
        assertEquals("mode=2,downscaleFactor=0.80,fps=60", android.overlay)
        val restored = engine.restoreProfile()
        assertTrue(restored.all { it.status == Status.APLICADO_CONFIRMADO })
        assertEquals(0, engine.pendingCount())
        assertEquals(null, android.appops[APP])
        assertEquals(10, android.buckets[APP])
        assertEquals(null, android.overlay)
        assertEquals("standard", android.mode)
        assertTrue(android.settings.isEmpty())
        assertEquals(1, brightness)
    }

    @Test
    fun secondRunKeepsTheFirstOriginal() {
        engine.optimize(Profile(GAME))
        val again = engine.optimize(Profile(GAME))
        assertEquals(Status.JA_ESTAVA, status(again, "game_mode"))
        engine.restoreProfile()
        assertEquals("standard", android.mode)
        assertEquals(10, android.buckets[APP])
    }

    @Test
    fun userOverrideIsReplacedAndGivenBack() {
        android.userConfig = "0.9" to "120"
        engine.optimize(Profile(GAME, 1.0f))
        assertEquals("-1.0" to "60", android.userConfig)
        engine.restoreProfile()
        assertEquals("0.9" to "120", android.userConfig)
        assertEquals(null, android.overlay)
    }

    @Test
    fun rejectedOverlayIsUnsupportedAndTheRestContinues() {
        android.rejectOverlay = true
        val result = engine.optimize(Profile(GAME, 0.7f))
        assertEquals(Status.SKIPPED_UNSUPPORTED, status(result, "game_overlay"))
        assertEquals(Status.APLICADO_CONFIRMADO, status(result, "peak_refresh_rate"))
        assertEquals(null, android.overlay)
    }

    @Test
    fun missingPermissionIsReported() {
        canWrite = false
        assertEquals(Status.NEEDS_PERMISSION, status(engine.optimize(Profile(GAME)), "brilho_automatico"))
        assertEquals(1, brightness)
    }

    @Test
    fun gameAndOpenNowAreNeverLimited() {
        val profile = Profile(APP, background = listOf(APP, Profile.OPENNOW, "com.example.other"))
        assertEquals(listOf("com.example.other"), profile.backgroundTargets())
    }

    @Test
    fun externalChangeIsKept() {
        engine.optimize(Profile(GAME))
        android.mode = "battery"
        engine.restoreProfile()
        assertEquals("battery", android.mode)
    }

    @Test
    fun shizukuFailureKeepsThePendingState() {
        engine.optimize(Profile(GAME))
        val pending = engine.pendingCount()
        android.broken = true
        assertTrue(engine.restoreProfile().any { it.status == Status.ERRO_REAL })
        assertTrue(engine.pendingCount() > 0 && engine.pendingCount() <= pending)
    }

    @Test
    fun parsesThermalAndReport() {
        val thermal = Parsers.thermal(
            "Thermal Status: 3\nCached temperatures:\n Temperature{mValue=31.7, mType=2, mName=battery, mStatus=0}\n" +
                "Current temperatures from HAL:\n Temperature{mValue=39.7, mType=2, mName=battery, mStatus=0}\n" +
                " Temperature{mValue=43.776, mType=3, mName=skin, mStatus=3}\nCurrent cooling devices from HAL:")
        assertEquals(3, thermal.status)
        assertEquals(39.7f, thermal.batteryC)
        assertTrue(thermal.throttling)
        val report = ProofReportBuilder.build("X", emptyList(), emptyList(), ProofReportBuilder.telemetry(thermal))
        assertTrue(report.contains("APLICADO_CONFIRMADO: 0"))
        assertTrue(report.contains("THERMAL_THROTTLE_ACTIVE"))
        assertFalse(Parsers.validPackage("a; rm -rf /"))
    }
}
