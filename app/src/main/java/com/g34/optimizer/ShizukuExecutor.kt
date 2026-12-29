package com.g34.optimizer

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class CmdResult(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean = false) {
    val ok get() = exitCode == 0 && !timedOut
    val error: String
        get() = if (timedOut) "tempo esgotado" else "exit $exitCode: " + stderr.ifBlank { stdout }.trim().take(160)
}

/** Tudo que o motor executa passa por aqui; os testes usam uma implementacao falsa. */
fun interface Shell {
    fun run(args: List<String>, timeoutMs: Long): CmdResult
}

fun Shell.run(vararg args: String): CmdResult = run(args.toList(), 15_000)

/** Executa como o usuario "shell" pelo Shizuku. Chamar fora da thread principal. */
class ShizukuExecutor : Shell {

    override fun run(args: List<String>, timeoutMs: Long): CmdResult {
        if (!authorized()) return CmdResult(-1, "", "Shizuku sem conexao ou sem autorizacao")
        return try {
            val process = newProcess(args.toTypedArray())
            val out = StringBuilder()
            val err = StringBuilder()
            val outReader = drain(process.inputStream, out)
            val errReader = drain(process.errorStream, err)
            var code = -1
            val waiter = thread { code = runCatching { process.waitFor() }.getOrDefault(-1) }
            waiter.join(TimeUnit.MILLISECONDS.toMillis(timeoutMs))
            val timedOut = waiter.isAlive
            if (timedOut) process.destroy()
            outReader.join(2_000)
            errReader.join(2_000)
            val stdout = synchronized(out) { out.toString() }
            val stderr = synchronized(err) { err.toString() }
            CmdResult(if (timedOut) -1 else code, stdout.trim(), stderr.trim(), timedOut)
        } catch (e: Exception) {
            CmdResult(-1, "", e.cause?.message ?: e.message ?: e.javaClass.simpleName)
        }
    }

    private fun drain(stream: InputStream, into: StringBuilder) = thread {
        runCatching {
            stream.bufferedReader().use { reader ->
                val buffer = CharArray(4096)
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    synchronized(into) { if (into.length < LIMIT) into.append(buffer, 0, n) }
                }
            }
        }
    }

    /** Shizuku.newProcess nao e publico na API 13; o acesso e por reflexao. */
    private fun newProcess(args: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        method.isAccessible = true
        return method.invoke(null, args, null, null) as Process
    }

    companion object {
        private const val LIMIT = 400_000

        fun running(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

        fun authorized(): Boolean = runCatching {
            Shizuku.pingBinder() && !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }
}

/** Leitura das saidas dos comandos (snapshot). Sem Android aqui: testavel. */
object Parsers {
    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

    fun validPackage(name: String) = packageName.matches(name)

    /** Modo do pacote em "cmd appops get"; "default" quando nao ha ajuste proprio. */
    fun appOp(output: String, op: String): String? {
        val own = Regex("(?m)^\\s*$op:\\s*(allow|ignore|deny|foreground|default)").find(output)
        if (own != null) return own.groupValues[1]
        return if (output.contains("No operations") || output.contains("Uid mode")) "default" else null
    }

    fun bucket(output: String): Int? = output.trim().toIntOrNull()

    fun currentMode(listModes: String): String? =
        Regex("current mode:\\s*([a-z_]+)").find(listModes)?.groupValues?.get(1)

    fun availableModes(listModes: String): List<String> =
        Regex("available game modes:\\s*\\[([^\\]]*)]").find(listModes)?.groupValues?.get(1)
            ?.split(",")?.map { it.trim() } ?: emptyList()

    data class ModeConfig(val scaling: Float, val fps: Int)

    /** Bloco de um modo (2 = performance) em "cmd game list-configs". */
    fun modeConfig(listConfigs: String, mode: Int): ModeConfig? {
        val block = Regex("\\[Game Mode:$mode\\b([^\\]]*)]").find(listConfigs)?.groupValues?.get(1) ?: return null
        val scaling = Regex("Scaling:(-?[0-9.]+)").find(block)?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
        val fps = Regex("Fps:([0-9]+)").find(block)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return ModeConfig(scaling, fps)
    }

    fun compileStatus(dumpsys: String): String? = Regex("status=([a-z-]+)").find(dumpsys)?.groupValues?.get(1)

    data class Thermal(val status: Int?, val skinC: Float?, val batteryC: Float?) {
        val throttling get() = (status ?: 0) >= 3 || (skinC ?: 0f) >= 42f
    }

    fun thermal(dump: String): Thermal {
        val status = Regex("Thermal Status:\\s*(\\d)").find(dump)?.groupValues?.get(1)?.toIntOrNull()
        val current = dump.substringAfter("Current temperatures from HAL", dump)
            .substringBefore("Current cooling devices")
        fun value(name: String) = Regex("mValue=([0-9.]+),[^}]*mName=$name\\b", RegexOption.IGNORE_CASE)
            .find(current)?.groupValues?.get(1)?.toFloatOrNull()
        return Thermal(status, value("skin"), value("battery"))
    }
}
