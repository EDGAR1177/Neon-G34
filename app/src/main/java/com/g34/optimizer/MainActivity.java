package com.g34.optimizer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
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
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    private static final int BACKGROUND = 0xFF07112B;
    private static final int CARD = 0xFF10214A;
    private static final int BLUE = 0xFF2457E6;
    private static final int LIGHT_BLUE = 0xFF5AA9FF;

    private AppState state;
    private Engine engine;
    private TextView shizukuState, activeState, serviceState, readingState, message;
    private Button gameButton, appsButton, serviceButton, autoButton, modeButton, dndButton, closeButton;
    private final Button[] profileButtons = new Button[4];
    private boolean busy;

    private final Shizuku.OnBinderReceivedListener onBinder = this::shizukuReady;
    private final Shizuku.OnBinderDeadListener onDead = this::refresh;
    private final Shizuku.OnRequestPermissionResultListener onPermission = (code, result) -> shizukuReady();

    private static class App {
        final String label, pkg;
        final boolean game;

        App(String label, String pkg, boolean game) {
            this.label = label;
            this.pkg = pkg;
            this.game = game;
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = new AppState(this);
        if (state.game().isEmpty() && getPackageManager().getLaunchIntentForPackage("com.roblox.client") != null) {
            state.prefs.edit().putString("game", "com.roblox.client").apply();
        }
        engine = new Engine(new ShizukuDevice(this), state);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(24));
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);

        TextView title = text(root, "NEON G34");
        title.setTextSize(34);
        title.setTextColor(LIGHT_BLUE);
        title.setLetterSpacing(0.15f);
        title.setShadowLayer(24, 0, 0, BLUE);
        text(root, "G34 Optimizer " + Report.version(this));

        shizukuState = text(root, "");
        button(root, "Autorizar Shizuku", this::askPermission);
        gameButton = button(root, "", this::pickGame);
        appsButton = button(root, "", this::pickApps);

        autoButton = button(root, "", this::toggleAuto);
        modeButton = button(root, "", this::toggleGameMode);
        dndButton = button(root, "", () -> toggleOption("use_dnd", "Não perturbe nos jogos",
                "Só no modo \"Ao abrir o jogo\": Equilibrado e Extreme ligam o Não perturbe para nenhum aviso aparecer sobre o jogo. Os avisos "
                        + "continuam chegando na barra. Volta ao normal ao restaurar."));
        closeButton = button(root, "", () -> toggleOption("close_fully", "Fechar totalmente no Extreme",
                "Os apps escolhidos são fechados de vez, liberando mais memória. Eles NÃO mandam avisos até "
                        + "você abrir cada um de novo."));
        activeState = text(root, "");
        for (int p = Rules.ECONOMY; p <= Rules.EXTREME; p++) {
            int profile = p;
            profileButtons[p] = button(root, Rules.name(p), () -> explain(profile));
            profileButtons[p].setTextSize(18);
            profileButtons[p].setMinHeight(dp(60));
        }

        serviceState = text(root, "");
        serviceButton = button(root, "", this::toggleService);
        readingState = text(root, "");
        button(root, "Restaurar modificações", this::restoreMenu);
        button(root, "Diagnóstico rápido", this::diagnose);
        button(root, "Gerar diagnóstico", this::report);
        message = text(root, "");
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
    }

    @Override
    protected void onResume() {
        super.onResume();
        restoreOrphan();
        int pending = state.prefs.getInt("pending_auto", Rules.NONE);
        if (pending != Rules.NONE && GameWatcher.allowed(this)) enableAuto(pending);
        refresh();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(onBinder);
        Shizuku.removeBinderDeadListener(onDead);
        Shizuku.removeRequestPermissionResultListener(onPermission);
        super.onDestroy();
    }

    private void refresh() {
        shizukuState.setText("Shizuku: " + (!ShizukuDevice.installed(this) ? "não instalado"
                : !ShizukuDevice.connected() ? "instalado, mas não iniciado"
                : ShizukuDevice.authorized() ? "conectado e autorizado" : "conectado, falta autorizar"));
        gameButton.setText(state.game().isEmpty() ? "Escolher jogo" : "Jogo: " + label(state.game()));
        appsButton.setText("Apps a limitar em segundo plano: " + state.backgroundApps().size());
        boolean auto = state.prefs.getBoolean("auto", false);
        autoButton.setText("Aplicar ao abrir o jogo: " + (!auto ? "desligado"
                : GameWatcher.allowed(this) ? "ligado (" + Rules.name(state.prefs.getInt("auto_profile",
                Rules.BALANCED)) + ")" : "sem acesso de uso"));
        modeButton.setText("Game Mode do Android: "
                + (state.prefs.getBoolean("use_game_mode", false) ? "ligado" : "desligado"));
        dndButton.setText("Não perturbe nos jogos: "
                + (state.prefs.getBoolean("use_dnd", false) ? "ligado" : "desligado"));
        closeButton.setText("Fechar apps totalmente (Extreme): "
                + (state.prefs.getBoolean("close_fully", false) ? "ligado" : "desligado"));
        int active = state.profile();
        activeState.setText("Perfil ativo: " + Rules.name(active)
                + (active == Rules.NONE ? "" : "\n" + state.prefs.getString("profile_result", "")));
        for (int p = Rules.ECONOMY; p <= Rules.EXTREME; p++) {
            profileButtons[p].setBackground(card(p == active ? BLUE : CARD, p == active ? LIGHT_BLUE : BLUE));
        }
        boolean interrupted = !MonitorService.running && state.prefs.getBoolean("service_wanted", false);
        serviceState.setText("Serviço: " + (MonitorService.running ? "ativo"
                : interrupted ? "interrompido pelo sistema" : "parado"));
        serviceButton.setText(MonitorService.running ? "Parar serviço" : "Iniciar serviço");
        readingState.setText(MonitorService.read(this).summary());
    }

    private void shizukuReady() {
        restoreOrphan();
        refresh();
    }

    /** Aplicado pelo automatico, mas sem servico (ex.: aparelho reiniciado): restaurar agora. */
    private void restoreOrphan() {
        if (!MonitorService.running && state.prefs.getBoolean("auto_applied", false)
                && ShizukuDevice.authorized()) {
            restoreQueued();
        }
    }

    private void askPermission() {
        if (!ShizukuDevice.connected()) {
            toast("Abra o Shizuku e toque em Iniciar");
        } else if (!Shizuku.isPreV11() && !ShizukuDevice.authorized()) {
            Shizuku.requestPermission(1);
        }
        refresh();
    }

    // Perfis

    private void explain(int profile) {
        // Sem apps escolhidos nao ha o que otimizar: oferecer a lista antes.
        if (state.backgroundApps().isEmpty()) {
            toast("Escolha quais apps o Neon G34 pode limitar");
            pickApps(() -> {
                if (!state.backgroundApps().isEmpty()) explain(profile);
            });
            return;
        }
        String text;
        if (profile == Rules.ECONOMY) {
            text = "Gastar menos: bloqueia o segundo plano e o wake lock dos apps escolhidos e adia bastante "
                    + "as tarefas deles.";
        } else if (profile == Rules.BALANCED) {
            text = "Estabilidade: bloqueia o segundo plano, adia moderadamente as tarefas, encerra o que está "
                    + "em cache e compacta a memória do que continuar aberto.";
        } else {
            text = "Desempenho sustentável: bloqueia segundo plano, wake lock e início de serviços, adia as "
                    + "tarefas, libera e compacta memória, repetindo no jogo se a RAM apertar.";
        }
        text += "\n\nPrecisa do Shizuku. Os apps escolhidos podem atrasar ou perder avisos. O ganho de FPS "
                + "não é garantido.";
        boolean auto = state.prefs.getBoolean("auto", false);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(Rules.name(profile))
                .setMessage(text)
                .setPositiveButton(auto ? "Usar no jogo" : "Ativar agora", (d, w) -> activate(profile))
                .setNegativeButton("Cancelar", null);
        if (!auto) dialog.setNeutralButton("Ao abrir o jogo", (d, w) -> enableAuto(profile));
        dialog.show();
    }

    private void enableAuto(int profile) {
        if (!AppState.supportedModel()) {
            toast("Este app só altera o Moto G34. Modelo atual: " + Build.MODEL);
            return;
        }
        if (!GameWatcher.allowed(this)) {
            state.prefs.edit().putInt("pending_auto", profile).apply(); // liga ao voltar com o acesso
            askUsageAccess();
            return;
        }
        if (state.game().isEmpty()) {
            toast("Escolha o jogo primeiro");
            return;
        }
        state.prefs.edit().putBoolean("auto", true).putInt("auto_profile", profile).remove("pending_auto").apply();
        if (state.profile() != Rules.NONE) restoreQueued();
        if (!MonitorService.running) toggleService();
        message.setText(Rules.name(profile) + " será aplicado quando o jogo abrir.");
        refresh();
    }

    private void activate(int profile) {
        state.prefs.edit().remove("pending_auto").apply();
        if (!AppState.supportedModel()) {
            toast("Este app só altera o Moto G34. Modelo atual: " + Build.MODEL);
            return;
        }
        if (state.prefs.getBoolean("auto", false)) {
            state.prefs.edit().putInt("auto_profile", profile).apply();
            message.setText(Rules.name(profile) + " será aplicado quando o jogo abrir.");
            refresh();
            return;
        }
        if (!ShizukuDevice.authorized()) {
            toast("Autorize o Shizuku antes de ativar um perfil");
            return;
        }
        work("Aplicando " + Rules.name(profile) + "...", () -> {
            Optimizer.Run run = Optimizer.activate(this, profile, false);
            return Rules.name(profile) + "\n" + run.note + details(run.results);
        });
    }

    private String details(List<Engine.Result> results) {
        if (results.isEmpty()) return "Nenhum ajuste a fazer.";
        StringBuilder s = new StringBuilder();
        for (Engine.Result r : results) {
            s.append('\n').append(label(r.pkg)).append(" (").append(r.type.replace('_', ' ')).append("): ")
                    .append(word(r.outcome)).append(". ").append(r.detail);
        }
        return s.toString();
    }

    private static String word(Engine.Outcome outcome) {
        switch (outcome) {
            case APPLIED: return "aplicado";
            case ALREADY: return "sem mudança";
            case RESTORED: return "restaurado";
            case SKIPPED: return "não aplicado";
            case CONFLICT: return "conflito";
            default: return "falhou";
        }
    }

    // Escolha de jogo e apps

    private List<App> apps() {
        PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<App> list = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            ApplicationInfo app = info.activityInfo.applicationInfo;
            if (seen.contains(app.packageName) || app.packageName.equals(getPackageName())
                    || app.packageName.equals(ShizukuDevice.SHIZUKU_PACKAGE)
                    // Apps pesados pre-instalados pela fabrica tambem podem ser escolhidos.
                    || ((app.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && !Suggest.heavy(app.packageName))) {
                continue;
            }
            seen.add(app.packageName);
            list.add(new App(app.loadLabel(pm).toString(), app.packageName,
                    app.category == ApplicationInfo.CATEGORY_GAME));
        }
        Collections.sort(list, (a, b) -> a.game != b.game ? (a.game ? -1 : 1) : a.label.compareToIgnoreCase(b.label));
        return list;
    }

    private void pickGame() {
        List<App> list = apps();
        String[] names = new String[list.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = list.get(i).label + (list.get(i).game ? " (jogo)" : "");
        }
        new AlertDialog.Builder(this).setTitle("Qual é o jogo?")
                .setItems(names, (d, i) -> {
                    state.prefs.edit().putString("game", list.get(i).pkg).apply();
                    selectionChanged();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void pickApps() {
        pickApps(null);
    }

    private void pickApps(Runnable after) {
        List<App> list = new ArrayList<>();
        for (App app : apps()) {
            if (!app.game && !Optimizer.essential(this, app.pkg)) list.add(app);
        }
        Set<String> chosen = state.backgroundApps();
        boolean first = chosen.isEmpty();
        String[] names = new String[list.size()];
        boolean[] marked = new boolean[list.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = list.get(i).label;
            if (first && Suggest.heavy(list.get(i).pkg)) chosen.add(list.get(i).pkg);
            marked[i] = chosen.contains(list.get(i).pkg);
        }
        // Sem setMessage: ele esconderia a lista.
        new AlertDialog.Builder(this).setTitle("Limitar (avisos podem atrasar)")
                .setMultiChoiceItems(names, marked, (d, i, on) -> {
                    if (on) chosen.add(list.get(i).pkg);
                    else chosen.remove(list.get(i).pkg);
                })
                .setPositiveButton("Salvar", (d, w) -> {
                    state.prefs.edit().putStringSet("apps", chosen).apply();
                    selectionChanged();
                    if (after != null) after.run();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void selectionChanged() {
        if (state.profile() != Rules.NONE) {
            state.prefs.edit().putString("profile_result", "Seleção alterada, ainda não aplicada").apply();
        }
        refresh();
        if (state.prefs.getBoolean("auto", false) && state.prefs.getBoolean("auto_applied", false)) {
            restoreQueued(); // o novo ajuste vale na proxima abertura do jogo
        }
        reapply();
    }

    /** Vai direto para a fila: uma mudanca de selecao nao pode ser descartada por "aguarde". */
    private void reapply() {
        if (state.prefs.getBoolean("auto", false) || !ShizukuDevice.authorized()) return;
        AppState.WORKER.execute(() -> {
            if (state.profile() != Rules.NONE) Optimizer.activate(this, state.profile(), false);
            runOnUiThread(this::refresh);
        });
    }

    private String label(String pkg) {
        try {
            return getPackageManager().getApplicationInfo(pkg, 0).loadLabel(getPackageManager()).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    // Restauracao

    private void restoreMenu() {
        String[] options = {"Restaurar tudo", "Voltar ao perfil anterior", "Restaurar um ajuste", "Ver histórico"};
        new AlertDialog.Builder(this).setTitle("Restauração")
                .setItems(options, (d, i) -> {
                    if (i == 0) restoreAll(false);
                    else if (i == 1) previousProfile();
                    else if (i == 2) restoreOne();
                    else message.setText(state.historyLines().isEmpty() ? "Histórico vazio."
                            : String.join("\n", state.historyLines()));
                })
                .show();
    }

    private void restoreAll(boolean force) {
        work("Restaurando...", () -> {
            Optimizer.Run run = Optimizer.restoreAll(this, force);
            return (engine.active().isEmpty() ? "Tudo restaurado." : "Restauração incompleta.")
                    + details(run.results);
        });
    }

    /** Vai para a fila mesmo com outra operacao em andamento; nunca e descartado. */
    private void restoreQueued() {
        AppState.WORKER.execute(() -> {
            Optimizer.restoreAll(this, false);
            runOnUiThread(this::refresh);
        });
    }

    // Automático

    private void toggleAuto() {
        if (state.prefs.getBoolean("auto", false)) {
            state.prefs.edit().putBoolean("auto", false).apply();
            if (state.prefs.getBoolean("auto_applied", false)) restoreQueued();
            refresh();
            return;
        }
        if (state.backgroundApps().isEmpty()) {
            pickApps(() -> {
                if (!state.backgroundApps().isEmpty()) toggleAuto();
            });
            return;
        }
        enableAuto(state.profile() == Rules.NONE ? Rules.BALANCED : state.profile());
    }

    private void toggleOption(String key, String title, String explanation) {
        if (state.prefs.getBoolean(key, false)) {
            state.prefs.edit().putBoolean(key, false).apply();
            selectionChanged();
            return;
        }
        new AlertDialog.Builder(this).setTitle(title).setMessage(explanation)
                .setPositiveButton("Ligar", (d, w) -> {
                    state.prefs.edit().putBoolean(key, true).apply();
                    selectionChanged();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void toggleGameMode() {
        if (state.prefs.getBoolean("use_game_mode", false)) {
            state.prefs.edit().putBoolean("use_game_mode", false).apply();
            selectionChanged();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Usar o Game Mode?")
                .setMessage("Economia pede o modo bateria e Extreme o performance, só se o jogo oferecer. "
                        + "O app não grava resolução, mas o próprio jogo pode mudar gráficos ou FPS nesses modos.")
                .setPositiveButton("Ligar", (d, w) -> {
                    state.prefs.edit().putBoolean("use_game_mode", true).apply();
                    selectionChanged();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void previousProfile() {
        int previous = state.prefs.getInt("previous_profile", Rules.NONE);
        if (previous == Rules.NONE) restoreAll(false);
        else activate(previous);
    }

    private void restoreOne() {
        List<Engine.Entry> entries = engine.active();
        if (entries.isEmpty()) {
            toast("Não há ajustes ativos");
            return;
        }
        String[] names = new String[entries.size()];
        for (int i = 0; i < names.length; i++) {
            Engine.Entry e = entries.get(i);
            names[i] = label(e.pkg) + ": " + e.original + " -> " + e.applied + " (" + e.state + ")";
        }
        new AlertDialog.Builder(this).setTitle("Qual ajuste?")
                .setItems(names, (d, i) -> confirmRestore(entries.get(i)))
                .show();
    }

    private void confirmRestore(Engine.Entry e) {
        String[] options = {"Restaurar para " + e.original, "Forçar (sobrescreve mudanças de fora)",
                "Descartar registro sem restaurar"};
        new AlertDialog.Builder(this).setTitle(label(e.pkg))
                .setItems(options, (d, i) -> {
                    if (i < 2) restoreEntry(e.key(), i == 1);
                    else work("Descartando...", () -> {
                        engine.discard(e.key());
                        if (engine.active().isEmpty()) {
                            state.prefs.edit().putInt("active_profile", Rules.NONE).commit();
                        }
                        return "Registro descartado. O aparelho não foi alterado.";
                    });
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void restoreEntry(String key, boolean force) {
        work("Restaurando...", () -> {
            List<Engine.Result> results = Collections.singletonList(engine.restore(key, force));
            state.evidence(results);
            state.prefs.edit().remove("heat_removed").apply();
            if (engine.active().isEmpty()) state.prefs.edit().putInt("active_profile", Rules.NONE).commit();
            else state.prefs.edit().putString("profile_result", "Alterado por restauração individual").commit();
            return details(results);
        });
    }

    // Servico, diagnostico e relatorio

    private void toggleService() {
        Intent intent = new Intent(this, MonitorService.class);
        boolean start = !MonitorService.running;
        state.prefs.edit().putBoolean("service_wanted", start).remove("service_error").apply();
        if (start) startForegroundService(intent);
        else {
            stopService(intent);
            // Sem o servico o automatico nao restaura sozinho.
            state.prefs.edit().putBoolean("auto", false).apply();
            if (state.prefs.getBoolean("auto_applied", false)) restoreQueued();
        }
        serviceState.postDelayed(this::refresh, 500);
    }

    private void askUsageAccess() {
        new AlertDialog.Builder(this).setTitle("Acesso de uso")
                .setMessage("Para saber quando o jogo abre, permita o \"Acesso de uso\" ao Neon G34 e volte "
                        + "aqui. Se a opção estiver bloqueada, abra as informações do app e, no menu, "
                        + "toque em \"Permitir configurações restritas\".")
                .setPositiveButton("Abrir", (d, w) -> startActivity(
                        new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)))
                .setNegativeButton("Cancelar", null).show();
    }

    private void diagnose() {
        work("Lendo...", () -> {
            MonitorService.Reading r = MonitorService.read(this);
            String text = "Modelo: " + Build.MODEL + "\nAndroid: " + Build.VERSION.RELEASE
                    + "\n" + r.summary() + "\n";
            try {
                return text + new ShizukuDevice(this).service().diagnose(state.game());
            } catch (Exception e) {
                return text + "Shizuku indisponível: " + e.getMessage();
            }
        });
    }

    private void report() {
        work("Gerando relatório...", () -> {
            try {
                File file = Report.write(this);
                runOnUiThread(() -> offer(file));
                return "Relatório gerado: " + file.getName();
            } catch (Exception e) {
                return "Falha ao gerar o relatório: " + e;
            }
        });
    }

    private void offer(File file) {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this).setTitle("Relatório pronto")
                .setMessage("Ele lista os nomes de pacote do jogo e dos apps ajustados.")
                .setPositiveButton("Compartilhar", (d, w) -> share(file))
                .setNeutralButton("Salvar em Downloads", (d, w) -> download(file))
                .setNegativeButton("Fechar", null)
                .show();
    }

    private void share(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file);
            Intent send = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri("relatorio", uri));
            startActivity(Intent.createChooser(send, "Compartilhar relatório"));
        } catch (RuntimeException e) {
            message.setText("Falha ao compartilhar: " + e);
        }
    }

    private void download(File file) {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, file.getName());
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        try {
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                Files.copy(file.toPath(), out);
            }
            toast("Salvo em Downloads");
        } catch (Exception e) {
            message.setText("Falha ao salvar: " + e);
        }
    }

    // Apoio

    private interface Job {
        String run();
    }

    private void work(String waiting, Job job) {
        if (busy) {
            toast("Aguarde a operação atual");
            return;
        }
        busy = true;
        message.setText(waiting);
        AppState.WORKER.execute(() -> {
            String result;
            try {
                result = job.run();
            } catch (RuntimeException e) {
                result = "Erro: " + e;
            }
            String text = result;
            runOnUiThread(() -> {
                busy = false;
                message.setText(text);
                refresh();
            });
        });
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable card(int fill, int border) {
        GradientDrawable shape = new GradientDrawable();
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
