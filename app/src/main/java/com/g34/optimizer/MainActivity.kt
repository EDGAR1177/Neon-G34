package com.g34.optimizer

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var bolt: BoltView
    private lateinit var targetButton: Button
    private lateinit var appsButton: Button
    private lateinit var scaleText: TextView
    private lateinit var status: TextView
    private lateinit var output: TextView
    private val actions = mutableListOf<Button>()

    private val prefs by lazy { getSharedPreferences("neon", Context.MODE_PRIVATE) }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }
    private val onBinder = Shizuku.OnBinderReceivedListener { refresh() }

    private var target: String
        get() = prefs.getString("target", "") ?: ""
        set(value) = prefs.edit().putString("target", value).apply()

    /** 0.70 a 1.00, em passos de 0.05. */
    private var downscale: Float
        get() = prefs.getFloat("downscale", 1.0f)
        set(value) = prefs.edit().putFloat("downscale", value).apply()

    private var background: Set<String>
        get() = prefs.getStringSet("background", Profile.DEFAULT_BACKGROUND.toSet())!!.toSet()
        set(value) = prefs.edit().putStringSet("background", value).apply()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(24))
        }
        text(root, "NEON X").apply {
            textSize = 34f
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(LIGHT)
        }
        bolt = BoltView(this)
        bolt.setOnClickListener { optimize() }
        root.addView(bolt, LinearLayout.LayoutParams(dp(160), dp(160)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        action(root, "Otimizar Agora") { optimize() }
        status = text(root, "")
        targetButton = action(root, "") { pickTarget() }
        scaleText = text(root, "")
        val seek = SeekBar(this).apply {
            max = 6
            progress = Math.round((downscale - 0.70f) / 0.05f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    downscale = (70 + value * 5) / 100f
                    refresh()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        root.addView(seek)
        appsButton = action(root, "") { pickBackground() }
        action(root, "Abrir jogo") { openGame() }
        action(root, "Restaurar Padrão") { restore() }
        action(root, "Copiar Relatório de Prova") { copyReport() }
        action(root, "Checar Permissões") { checkPermissions() }
        action(root, "Diagnóstico térmico") { diagnose() }
        action(root, "Manutenção opcional") { maintenance() }
        output = text(root, prefs.getString("report", "") ?: "").apply {
            textSize = 12f
            setTextIsSelectable(true)
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            addView(root)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setContentView(scroll)
        Shizuku.addRequestPermissionResultListener(onPermission)
        Shizuku.addBinderReceivedListenerSticky(onBinder)
    }

    override fun onResume() {
        super.onResume()
        current = this
        refresh()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(onPermission)
        Shizuku.removeBinderReceivedListener(onBinder)
        if (current === this) current = null
        super.onDestroy()
    }

    // ---------------- acoes ----------------

    private fun optimize() {
        if (busy) return
        if (!ShizukuExecutor.authorized()) {
            requestShizuku()
            return
        }
        if (target.isEmpty() || !installed(target)) {
            pickTarget()
            return
        }
        bolt.setActive(true)
        bolt.countdown()
        val profile = Profile(target, downscale, background.toList(), essentials(this))
        work("OTIMIZAÇÃO") { engine -> engine.optimize(profile) }
    }

    private fun restore() {
        if (busy) return
        if (!ShizukuExecutor.authorized()) {
            requestShizuku()
            return
        }
        work("RESTAURAÇÃO") { engine -> engine.restoreProfile() }
    }

    /** Roda no escopo do processo: sair da tela nao interrompe uma escrita no meio. */
    private fun work(title: String, block: (OptimizationEngine) -> List<Change>) {
        val app = application
        val chosen = target
        val scale = downscale
        setBusy(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        scope.launch {
            val report = withContext(Dispatchers.IO) {
                try {
                    val changes = block(engine(app) { message ->
                        scope.launch { current?.status?.text = message }
                    })
                    ProofReportBuilder.build(
                        "RELATÓRIO DE PROVA ($title)", header(app, chosen, scale), changes, telemetry(app)
                    )
                } catch (e: Exception) {
                    "NEON G34 - $title\nERRO_REAL: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            app.getSharedPreferences("neon", Context.MODE_PRIVATE).edit().putString("report", report).apply()
            busy = false
            current?.let {
                it.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                it.setBusy(false)
                it.output.text = report
                it.refresh()
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        actions.forEach { it.isEnabled = !value }
        bolt.isEnabled = !value
    }

    private fun requestShizuku() {
        if (!ShizukuExecutor.running()) show("Shizuku", "Abra o Shizuku, toque em Iniciar e volte aqui.")
        else runCatching { Shizuku.requestPermission(1) }
    }

    private fun openGame() {
        val intent = packageManager.getLaunchIntentForPackage(target)
        if (intent == null) show("Jogo", "Escolha um jogo primeiro.") else startActivity(intent)
    }

    private fun apps(): List<Pair<String, String>> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != packageName }
            .sortedWith(
                compareByDescending<ApplicationInfo> { it.category == ApplicationInfo.CATEGORY_GAME }
                    .thenBy { packageManager.getApplicationLabel(it).toString().lowercase() })
            .map { packageManager.getApplicationLabel(it).toString() to it.packageName }
    }

    private fun pickTarget() {
        val list = apps()
        AlertDialog.Builder(this).setTitle("Qual jogo otimizar?")
            .setItems(list.map { "${it.first}\n${it.second}" }.toTypedArray()) { _, i ->
                target = list[i].second
                refresh()
            }.show()
    }

    private fun pickBackground() {
        val keep = essentials(this)
        val list = apps().filter { it.second != target && it.second != Profile.OPENNOW && it.second !in keep }
        val chosen = background.toMutableSet()
        AlertDialog.Builder(this).setTitle("Apps limitados em segundo plano")
            .setMultiChoiceItems(
                list.map { it.first }.toTypedArray(),
                list.map { it.second in chosen }.toBooleanArray()
            ) { _, i, on -> if (on) chosen.add(list[i].second) else chosen.remove(list[i].second) }
            .setPositiveButton("Salvar") { _, _ ->
                background = chosen
                refresh()
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun copyReport() {
        val report = prefs.getString("report", "") ?: ""
        if (report.isEmpty()) {
            show("Relatório", "Ainda não há relatório. Toque em Otimizar Agora.")
            return
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("NEON G34", report))
        show("Relatório", "Relatório copiado. Cole onde quiser.")
    }

    private fun checkPermissions() {
        val write = Settings.System.canWrite(this)
        val message = "Shizuku em execução: ${yes(ShizukuExecutor.running())}\n" +
            "Shizuku autorizado: ${yes(ShizukuExecutor.authorized())}\n" +
            "Modificar configurações do sistema: ${yes(write)}\n\n" +
            "Pelo computador, em vez do botão:\nadb shell appops set $packageName WRITE_SETTINGS allow"
        val dialog = AlertDialog.Builder(this).setTitle("Permissões").setMessage(message)
            .setPositiveButton("Fechar", null)
        if (!write) dialog.setNeutralButton("Liberar configurações") { _, _ ->
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }
        if (!ShizukuExecutor.authorized()) dialog.setNegativeButton("Autorizar Shizuku") { _, _ -> requestShizuku() }
        dialog.show()
    }

    private fun diagnose() {
        val app = application
        status.text = "Lendo temperatura..."
        scope.launch {
            val lines = withContext(Dispatchers.IO) { telemetry(app) }
            current?.let {
                it.output.text = "TELEMETRIA (nada foi alterado)\n" + lines.joinToString("\n")
                it.refresh()
            }
        }
    }

    private fun maintenance() {
        if (busy) return
        if (!ShizukuExecutor.authorized()) {
            requestShizuku()
            return
        }
        AlertDialog.Builder(this).setTitle("Manutenção opcional (sem jogo aberto)")
            .setItems(arrayOf("Otimização de apps do Android (bg-dexopt-job)", "Limpar caches de todos os apps")) { _, i ->
                setBusy(true)
                status.text = "Executando manutenção, pode demorar..."
                val app = application
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        val engine = engine(app)
                        if (i == 0) engine.backgroundDexopt() else engine.trimCaches()
                    }
                    busy = false
                    current?.let {
                        it.setBusy(false)
                        it.output.text = "MANUTENÇÃO: " + if (r.ok) "concluída. ${r.stdout}" else "falhou. ${r.error}"
                        it.refresh()
                    }
                }
            }.show()
    }

    private fun refresh() {
        if (!::status.isInitialized) return
        val pending = engine(application).pendingCount()
        targetButton.text = "Jogo: " + if (target.isEmpty()) "escolher" else label(target)
        val s = downscale
        scaleText.text = if (s >= 0.999f) "Resolução do jogo: original (1.00)"
        else "Resolução do jogo: %.0f%% (%.2f). Pode borrar.".format(Locale.ROOT, s * 100, s)
        appsButton.text = "Apps limitados em segundo plano (${background.size})"
        bolt.setActive(pending > 0 || busy)
        if (!busy) {
            status.text = "Shizuku: " + (if (ShizukuExecutor.authorized()) "autorizado"
            else if (ShizukuExecutor.running()) "falta autorizar" else "não iniciado") +
                "\nAjustes aplicados pendentes de restauração: $pending"
        }
    }

    private fun show(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
    }

    private fun label(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun installed(pkg: String) = installed(application, pkg)

    private fun yes(value: Boolean) = if (value) "sim" else "não"

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun text(parent: LinearLayout, value: String) = TextView(this).apply {
        text = value
        textSize = 15f
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(0, dp(8), 0, dp(4))
        parent.addView(this)
    }

    private fun action(parent: LinearLayout, value: String, run: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        setOnClickListener { run() }
        parent.addView(this)
        actions.add(this)
    }

    companion object {
        private const val BG = 0xFF07112B.toInt()
        private const val LIGHT = 0xFF5AA9FF.toInt()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var busy = false
        private var current: MainActivity? = null

        private fun installed(context: Application, pkg: String) =
            runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess

        /** Sistema essencial: launcher, teclado, telefone, SMS, Shizuku e o proprio app. */
        private fun essentials(context: Context): Set<String> {
            val pm = context.packageManager
            val keep = mutableSetOf(context.packageName, "moe.shizuku.privileged.api", Profile.OPENNOW)
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            pm.queryIntentActivities(home, 0).forEach { keep.add(it.activityInfo.packageName) }
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore("/")?.let { keep.add(it) }
            Telephony.Sms.getDefaultSmsPackage(context)?.let { keep.add(it) }
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { keep.add(it) }
            return keep
        }

        private fun engine(app: Application, progress: (String) -> Unit = {}): OptimizationEngine {
            val prefs = app.getSharedPreferences("rollback", Context.MODE_PRIVATE)
            val store = object : Store {
                override fun read() = prefs.getString("snapshot", "") ?: ""
                override fun write(value: String) {
                    check(prefs.edit().putString("snapshot", value).commit()) { "nao salvou o estado original" }
                }
            }
            val settings = object : AppSettings {
                override fun canWrite() = Settings.System.canWrite(app)
                override fun brightnessMode() = runCatching {
                    Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
                }.getOrNull()

                override fun setBrightnessMode(mode: Int) = runCatching {
                    Settings.System.putInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, mode)
                }.getOrDefault(false)
            }
            return OptimizationEngine(ShizukuExecutor(), store, settings, { installed(app, it) }, progress)
        }

        private fun header(app: Application, target: String, downscale: Float) = listOf(
            "Aparelho" to "${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
            "Versao" to "4.0",
            "Data" to SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ROOT).format(Date()),
            "Jogo alvo" to target,
            "Escala escolhida" to "%.2f".format(Locale.ROOT, downscale)
        )

        private fun telemetry(app: Application): List<String> {
            val dump = ShizukuExecutor().run(listOf("dumpsys", "thermalservice"), 15_000).stdout
            var thermal = Parsers.thermal(dump)
            if (thermal.batteryC == null) {
                val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val value = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
                if (value > 0) thermal = thermal.copy(batteryC = value / 10f)
            }
            val memory = ActivityManager.MemoryInfo()
            app.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
            return ProofReportBuilder.telemetry(thermal, listOf("RAM disponivel: ${memory.availMem / 1_048_576} MB"))
        }
    }
}
