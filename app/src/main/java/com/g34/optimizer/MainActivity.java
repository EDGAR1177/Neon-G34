package com.g34.optimizer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import rikka.shizuku.Shizuku;

/** Interface do otimizador: ativar/restaurar e auditoria. Leituras internas não viram painel de monitoramento. */
public class MainActivity extends Activity {
    private static final int BACKGROUND = 0xFF07112B;
    private static final int CARD = 0xFF10214A;
    private static final int BLUE = 0xFF2457E6;
    private static final int LIGHT_BLUE = 0xFF5AA9FF;

    private AppState state;
    private Engine engine;
    private TextView shizukuState, statusState, message;
    private Button mainButton, diagnosticButton;
    private BoltView bolt;
    private boolean busy;

    private final Shizuku.OnBinderReceivedListener onBinder = this::shizukuReady;
    private final Shizuku.OnBinderDeadListener onDead = this::refresh;
    private final Shizuku.OnRequestPermissionResultListener onPermission = (code, result) -> shizukuReady();

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = new AppState(this);
        engine = new Engine(new ShizukuDevice(this), state);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(24));
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);

        TextView title = text(root, "NEON X");
        title.setTextSize(34);
        title.setTextColor(LIGHT_BLUE);
        title.setLetterSpacing(0.15f);
        title.setShadowLayer(24, 0, 0, BLUE);
        title.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        TextView subtitle = text(root, "OTIMIZADOR GAMER • MOTO G34 5G");
        subtitle.setGravity(android.view.Gravity.CENTER_HORIZONTAL);

        bolt = new BoltView(this);
        bolt.setActive(state.enabled());
        bolt.setOnClickListener(v -> toggleOptimization());
        LinearLayout.LayoutParams round = new LinearLayout.LayoutParams(dp(180), dp(180));
        round.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        root.addView(bolt, round);

        mainButton = button(root, "", this::toggleOptimization);
        mainButton.setTextSize(16);
        statusState = text(root, "");
        statusState.setTextColor(0xFFB9C9E8);
        shizukuState = text(root, "");
        shizukuState.setTextColor(LIGHT_BLUE);
        shizukuState.setOnClickListener(v -> askPermission());
        TextView sessionSettings = text(root, "Configurações de sessão");
        sessionSettings.setTextColor(0xFF8FADE0);
        sessionSettings.setOnClickListener(v -> toggleDnd());
        diagnosticButton = button(root, "DIAGNÓSTICO", this::diagnose);
        message = text(root, "Ative o Shizuku e permita o Acesso de uso para detectar os jogos.");
        message.setTextIsSelectable(true);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(BACKGROUND);
        screen.addView(new ParticlesView(this));
        screen.addView(scroll);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        setContentView(screen);

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        Shizuku.addBinderReceivedListenerSticky(onBinder);
        Shizuku.addBinderDeadListener(onDead);
        Shizuku.addRequestPermissionResultListener(onPermission);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        restoreOrphan();
        if (state.enabled() && !MonitorService.running) startService();
        if (state.prefs.getBoolean("pending_enable", false) && GameWatcher.allowed(this)) {
            state.prefs.edit().remove("pending_enable").apply();
            enableNow();
        }
        refresh();
    }

    @Override protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(onBinder);
        Shizuku.removeBinderDeadListener(onDead);
        Shizuku.removeRequestPermissionResultListener(onPermission);
        super.onDestroy();
    }

    private void refresh() {
        if (state == null) return;
        boolean enabled = state.enabled();
        bolt.setActive(enabled);
        mainButton.setText(enabled ? "RESTAURAR E DESATIVAR" : "OTIMIZAR AUTOMATICAMENTE");
        mainButton.setBackground(card(enabled ? BLUE : CARD, LIGHT_BLUE));
        Session open = Session.decode(state.prefs.getString("session_open", ""));
        statusState.setText("Motor de otimização: " + (enabled ? "ATIVO" : "DESATIVADO")
                + "\nJogo em sessão: " + (open == null ? "aguardando detecção" : Games.label(this, open.game))
                + "\nIntervenções registradas: " + engine.active().size()
                + (state.prefs.getBoolean("restore_waiting", false)
                ? "\nRESTAURAÇÃO PENDENTE — inicie o Shizuku" : ""));
        shizukuState.setText("Shizuku: " + (!ShizukuDevice.installed(this) ? "não instalado"
                : !ShizukuDevice.connected() ? "não iniciado"
                : ShizukuDevice.authorized() ? "autorizado ✓" : "aguardando autorização")
                + "  •  Acesso de uso: " + (GameWatcher.allowed(this) ? "permitido" : "necessário")
                + "  (toque para configurar)");
        diagnosticButton.setEnabled(!busy);
    }

    private void shizukuReady() {
        restoreOrphan();
        refresh();
    }

    private void toggleOptimization() {
        if (state.enabled()) {
            state.prefs.edit().putBoolean("enabled", false).remove("pending_enable").apply();
            stopService(new Intent(this, MonitorService.class));
            restoreQueued();
            message.setText("Desativado. Restaurando os valores originais salvos no snapshot.");
            refresh();
            return;
        }
        if (!AppState.supportedModel()) {
            toast("Este perfil é exclusivo do Moto G34. Modelo detectado: " + Build.MODEL);
            return;
        }
        if (!ShizukuDevice.authorized()) {
            message.setText("Inicie o Shizuku e autorize o NEON X.");
            askPermission();
            return;
        }
        if (!GameWatcher.allowed(this)) {
            state.prefs.edit().putBoolean("pending_enable", true).apply();
            new AlertDialog.Builder(this).setTitle("Permitir detecção de jogos")
                    .setMessage("O Acesso de uso permite detectar quando um jogo entra em primeiro plano. Sem ele, o NEON não aplica ajustes às cegas.")
                    .setPositiveButton("Abrir configurações", (d,w) ->
                            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)))
                    .setNegativeButton("Cancelar", (d,w) -> state.prefs.edit().remove("pending_enable").apply())
                    .show();
            return;
        }
        enableNow();
    }

    private void enableNow() {
        state.prefs.edit().putBoolean("enabled", true).remove("service_error").apply();
        startService();
        bolt.setActive(true);
        bolt.countdown();
        message.setText("Otimizador ativado. Ao abrir um jogo reconhecido, o NEON executará as camadas compatíveis e verificará cada alteração. Ao sair do jogo, restaurará os valores originais.");
        refresh();
    }

    private void startService() {
        startForegroundService(new Intent(this, MonitorService.class));
    }

    private void askPermission() {
        if (!ShizukuDevice.connected()) {
            toast("Abra o Shizuku e toque em Iniciar.");
        } else if (!Shizuku.isPreV11() && !ShizukuDevice.authorized()) {
            Shizuku.requestPermission(1);
        } else if (!GameWatcher.allowed(this)) {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        }
        refresh();
    }

    private void restoreOrphan() {
        if (!MonitorService.running && ShizukuDevice.authorized() && Optimizer.pendingRestore(this)) {
            restoreQueued();
        }
    }

    private void restoreQueued() {
        AppState.WORKER.execute(() -> {
            state.addOps(0, Optimizer.restore(this, false));
            runOnUiThread(this::refresh);
        });
    }

    private void toggleDnd() {
        boolean enabled = state.prefs.getBoolean("use_dnd", false);
        if (enabled) {
            state.prefs.edit().putBoolean("use_dnd", false).apply();
            message.setText("Não Perturbe desativado para as próximas sessões.");
            refresh();
            return;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && !manager.isNotificationPolicyAccessGranted()) {
            new AlertDialog.Builder(this).setTitle("Permitir Não Perturbe")
                    .setMessage("O NEON só ativará Não Perturbe durante jogos se você conceder acesso especial. A configuração original será restaurada ao sair.")
                    .setPositiveButton("Abrir acesso especial", (d,w) ->
                            startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)))
                    .setNegativeButton("Cancelar", null).show();
            return;
        }
        state.prefs.edit().putBoolean("use_dnd", true).apply();
        message.setText("Não Perturbe será aplicado somente durante as sessões de jogo.");
        refresh();
    }

    private void diagnose() {
        if (!ShizukuDevice.authorized()) {
            toast("Autorize o Shizuku para executar a auditoria real.");
            askPermission();
            return;
        }
        work("Executando diagnóstico das intervenções...", () -> {
            Session session = state.latestSession();
            String game = session == null ? "com.roblox.client" : session.game;
            String report = new DiagnosticProbe(this).export(game);
            File reports = new File(getFilesDir(), "reports");
            if (!reports.exists() && !reports.mkdirs()) throw new IllegalStateException("não foi possível criar a pasta de relatórios");
            File file = new File(reports, "NEON_G34_diagnostico.txt");
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(report.getBytes(StandardCharsets.UTF_8));
            }
            runOnUiThread(() -> showDiagnostic(file, report));
            return "Auditoria concluída. O resultado mostra somente estados lidos novamente do Android.";
        });
    }

    private void showDiagnostic(File file, String report) {
        if (isFinishing() || isDestroyed()) return;
        TextView body = new TextView(this);
        body.setText(report);
        body.setTextColor(Color.WHITE);
        body.setTextIsSelectable(true);
        body.setPadding(dp(12), dp(12), dp(12), dp(12));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        new AlertDialog.Builder(this).setTitle("Diagnóstico de otimização")
                .setView(scroll)
                .setPositiveButton("Compartilhar TXT", (d,w) -> share(file))
                .setNegativeButton("Fechar", null).show();
    }

    private void share(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file);
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri("diagnostico", uri));
            startActivity(Intent.createChooser(send, "Compartilhar diagnóstico NEON"));
        } catch (RuntimeException e) {
            message.setText("Falha ao compartilhar diagnóstico: " + e);
        }
    }

    private interface Job { String run() throws Exception; }

    private void work(String waiting, Job job) {
        if (busy) { toast("Aguarde a operação atual."); return; }
        busy = true;
        message.setText(waiting);
        refresh();
        AppState.WORKER.execute(() -> {
            String result;
            try { result = job.run(); }
            catch (Exception e) { result = "Falha: " + e; }
            String finalResult = result;
            runOnUiThread(() -> {
                busy = false;
                message.setText(finalResult);
                refresh();
            });
        });
    }

    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }
    private int dp(int value) { return (int)(value * getResources().getDisplayMetrics().density); }

    private android.graphics.drawable.GradientDrawable card(int fill, int border) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(16));
        shape.setStroke(dp(2), border);
        return shape;
    }

    private TextView text(LinearLayout parent, String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.WHITE);
        view.setPadding(0, dp(8), 0, dp(4));
        parent.addView(view);
        return view;
    }

    private Button button(LinearLayout parent, String label, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setOnClickListener(v -> action.run());
        view.setTextColor(Color.WHITE);
        view.setAllCaps(false);
        view.setBackground(card(CARD, LIGHT_BLUE));
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        space.setMargins(0, dp(6), 0, dp(6));
        parent.addView(view, space);
        return view;
    }
}
