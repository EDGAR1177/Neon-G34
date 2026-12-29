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
    private TextView shizukuState, statusState, readingState, message;
    private Button mainButton, appsButton, dndButton;
    private BoltView bolt;
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
            message.postDelayed(this, 3000);
        }
    };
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
        engine = new Engine(new ShizukuDevice(this), state);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(24));
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);

        TextView title = text(root, "NEON X");
        title.setTextSize(34);
        title.setTextColor(LIGHT_BLUE);
        title.setLetterSpacing(0.15f);
        title.setShadowLayer(24, 0, 0, BLUE);
        text(root, "NEON G34 " + Report.version(this) + " | " + Rules.MODE);
        title.setGravity(android.view.Gravity.CENTER_HORIZONTAL);

        bolt = new BoltView(this);
        bolt.setActive(state.enabled());
        bolt.setOnClickListener(v -> toggleOptimization());
        LinearLayout.LayoutParams round = new LinearLayout.LayoutParams(dp(180), dp(180));
        round.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        root.addView(bolt, round);

        mainButton = button(root, "", this::toggleOptimization);
        mainButton.setTextSize(16);
        statusState = text(root, "");
        LinearLayout more = new LinearLayout(this);
        more.setOrientation(LinearLayout.VERTICAL);
        Button toggle = button(root, "", () -> { });
        Runnable showMore = () -> {
            boolean open = state.prefs.getBoolean("show_more", false);
            more.setVisibility(open ? android.view.View.VISIBLE : android.view.View.GONE);
            toggle.setText(open ? "Menos opções" : "Mais opções");
        };
        toggle.setOnClickListener(v -> {
            state.prefs.edit().putBoolean("show_more", !state.prefs.getBoolean("show_more", false)).apply();
            showMore.run();
        });
        showMore.run();
        root.addView(more);
        shizukuState = text(more, "");
        button(more, "Autorizar Shizuku", this::askPermission);
        readingState = text(more, "");
        appsButton = button(more, "", () -> pickApps(null));
        button(more, "Adicionar jogo não reconhecido", this::addGame);
        dndButton = button(more, "", this::toggleDnd);
        button(more, "Restaurar modificações", this::restoreMenu);
        button(more, "Otimização nativa do jogo", this::storageMaintenance);
        button(more, "Diagnóstico rápido", this::diagnose);
        button(more, "Gerar diagnóstico", this::report);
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
        // O sistema (ou um reinicio) parou o servico com a otimizacao ligada: retomar.
        if (state.enabled() && !MonitorService.running) startService();
        if (state.prefs.getBoolean("pending_enable", false) && GameWatcher.allowed(this)) {
            state.prefs.edit().remove("pending_enable").apply();
            toggleOptimization();
        }
        message.removeCallbacks(ticker);
        message.post(ticker);
    }

    @Override
    protected void onPause() {
        message.removeCallbacks(ticker);
        super.onPause();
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
                : ShizukuDevice.authorized() ? "conectado e autorizado" : "conectado, falta autorizar")
                + "\nAcesso de uso: " + (GameWatcher.allowed(this) ? "permitido" : "falta permitir"));
        boolean enabled = state.enabled();
        bolt.setActive(enabled);
        mainButton.setText(enabled ? "DESATIVAR ESTABILIDADE GAMER" : "ATIVAR ESTABILIDADE GAMER");
        mainButton.setBackground(card(enabled ? BLUE : CARD, LIGHT_BLUE));
        Session open = Session.decode(state.prefs.getString("session_open", ""));
        Session latest = state.latestSession();
        int confirmed = 0;
        if (latest != null) {
            for (String op : state.ops(latest.start)) if (Ops.is(op, Ops.APPLY, Ops.CONFIRMED)) confirmed++;
        }
        statusState.setText("Monitoramento: " + (enabled ? "ativo" : "desativado")
                + "\nJogo detectado: " + (open == null ? "nenhum" : Games.label(this, open.game))
                + "\nOperações em execução: " + (state.prefs.getBoolean("running_ops", false) ? "sim" : "não")
                + "\nOperações confirmadas (" + (open == null ? "última sessão" : "sessão atual") + "): "
                + confirmed + "\nAjustes ativos no aparelho: " + engine.active().size()
                + (state.prefs.getBoolean("restore_waiting", false)
                ? "\nRESTAURAÇÃO PENDENTE: inicie o Shizuku" : ""));
        appsButton.setText("Escolher apps que nunca são limitados");
        dndButton.setText("Não perturbe nos jogos: "
                + (state.prefs.getBoolean("use_dnd", false) ? "ligado" : "desligado"));
        MonitorService.Reading reading = MonitorService.read(this);
        readingState.setText(reading.summary());
        if (reading.hot()) {
            statusState.append("\n\nCELULAR QUENTE: tire a capa, não jogue carregando e deixe esfriar.");
        }
    }

    private void shizukuReady() {
        restoreOrphan();
        refresh();
    }

    /** Sobrou ajuste sem o servico rodando (reinicio, encerramento): restaurar agora. */
    private void restoreOrphan() {
        if (!MonitorService.running && ShizukuDevice.authorized() && Optimizer.pendingRestore(this)) {
            restoreQueued();
        }
    }

    // Modo unico

    private void toggleOptimization() {
        if (state.enabled()) {
            state.prefs.edit().putBoolean("enabled", false).remove("pending_enable").apply();
            stopService(new Intent(this, MonitorService.class));
            restoreQueued();
            message.setText("Desativado. Restaurando o que o app tenha alterado.");
            refresh();
            return;
        }
        if (!AppState.supportedModel()) {
            toast("Este app só altera o Moto G34. Modelo atual: " + Build.MODEL);
            return;
        }
        if (!ShizukuDevice.authorized()) {
            message.setText(ShizukuDevice.connected() ? "Autorize o Neon G34 no Shizuku e toque de novo."
                    : "Instale e inicie o Shizuku, depois toque de novo.");
            askPermission();
            return;
        }
        if (!GameWatcher.allowed(this)) {
            state.prefs.edit().putBoolean("pending_enable", true).apply(); // continua ao voltar
            askUsageAccess();
            return;
        }
        // A lista de apps em segundo plano e opcional. Nao bloquear a ativacao
        // nem exigir que o usuario escolha outros apps para detectar jogos.
        state.prefs.edit().putBoolean("enabled", true).remove("service_error").apply();
        startService();
        bolt.setActive(true);
        bolt.countdown();
        message.setText("Habilitado. Durante jogos reconhecidos, o NEON tentará limitar a tela a 60 Hz e, quando o Android oferecer suporte seguro, o jogo a 60 FPS. Se houver aquecimento elevado e o limite de FPS estiver sob controle do NEON, ele poderá reduzir temporariamente para 45 FPS. A resolução e a qualidade gráfica não são reduzidas. Para menos travamentos, abaixe também o nível de gráficos dentro do Roblox.");
        refresh();
    }

    private void startService() {
        startForegroundService(new Intent(this, MonitorService.class));
    }

    private void askPermission() {
        if (!ShizukuDevice.connected()) {
            toast("Abra o Shizuku e toque em Iniciar");
        } else if (!Shizuku.isPreV11() && !ShizukuDevice.authorized()) {
            Shizuku.requestPermission(1);
        }
        refresh();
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

    private void addGame() {
        List<App> list = apps();
        String[] names = new String[list.size()];
        boolean[] marked = new boolean[list.size()];
        Set<String> chosen = state.extraGames();
        for (int i = 0; i < names.length; i++) {
            App app = list.get(i);
            boolean automatic = Games.isGame(this, state, app.pkg) && !chosen.contains(app.pkg);
            names[i] = app.label + (automatic ? " (já reconhecido)" : "");
            marked[i] = automatic || chosen.contains(app.pkg);
        }
        new AlertDialog.Builder(this).setTitle("Marcar como jogo")
                .setMultiChoiceItems(names, marked, (d, i, on) -> {
                    if (on) chosen.add(list.get(i).pkg);
                    else chosen.remove(list.get(i).pkg);
                })
                .setPositiveButton("Salvar", (d, w) -> {
                    state.prefs.edit().putStringSet("extra_games", chosen).apply();
                    refresh();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void pickApps(Runnable after) {
        List<App> list = new ArrayList<>();
        for (App app : apps()) {
            if (!Games.isGame(this, state, app.pkg) && !Optimizer.essential(this, app.pkg)) list.add(app);
        }
        Set<String> chosen = state.protectedApps();
        String[] names = new String[list.size()];
        boolean[] marked = new boolean[list.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = list.get(i).label;
            marked[i] = chosen.contains(list.get(i).pkg);
        }
        // Sem setMessage: ele esconderia a lista.
        new AlertDialog.Builder(this).setTitle("Marque os apps que nunca devem ser limitados")
                .setMultiChoiceItems(names, marked, (d, i, on) -> {
                    if (on) chosen.add(list.get(i).pkg);
                    else chosen.remove(list.get(i).pkg);
                })
                .setPositiveButton("Salvar", (d, w) -> {
                    state.prefs.edit().putStringSet("protected_apps", chosen).apply();
                    refresh();
                    if (after != null) after.run();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void toggleDnd() {
        if (state.prefs.getBoolean("use_dnd", false)) {
            state.prefs.edit().putBoolean("use_dnd", false).apply();
            refresh();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Não perturbe nos jogos")
                .setMessage("Com o jogo aberto, nenhum aviso aparece por cima dele. Volta ao normal ao sair.")
                .setPositiveButton("Ligar", (d, w) -> {
                    state.prefs.edit().putBoolean("use_dnd", true).apply();
                    refresh();
                })
                .setNegativeButton("Cancelar", null).show();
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
        String[] options = {"Restaurar tudo", "Restaurar um ajuste", "Ver histórico"};
        new AlertDialog.Builder(this).setTitle("Restauração")
                .setItems(options, (d, i) -> {
                    if (i == 0) work("Restaurando...", () -> {
                        List<String> ops = Optimizer.restore(this, false);
                        state.addOps(0, ops);
                        return (engine.active().isEmpty() ? "Nada pendente.\n" : "Restauração incompleta.\n")
                                + readable(ops);
                    });
                    else if (i == 1) restoreOne();
                    else message.setText(state.historyLines().isEmpty() ? "Histórico vazio."
                            : String.join("\n", state.historyLines()));
                })
                .show();
    }

    private static String readable(List<String> ops) {
        return String.join("\n", ops).replace("\t", " | ");
    }

    /** Vai para a fila mesmo com outra operacao em andamento; nunca e descartado. */
    private void restoreQueued() {
        AppState.WORKER.execute(() -> {
            state.addOps(0, Optimizer.restore(this, false));
            runOnUiThread(this::refresh);
        });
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
            names[i] = Games.label(this, e.pkg) + ": " + e.original + " -> " + e.applied + " (" + e.state + ")";
        }
        new AlertDialog.Builder(this).setTitle("Qual ajuste?")
                .setItems(names, (d, i) -> confirmRestore(entries.get(i)))
                .show();
    }

    private void confirmRestore(Engine.Entry e) {
        String[] options = {"Restaurar para " + e.original, "Forçar (sobrescreve mudanças de fora)",
                "Descartar registro sem restaurar"};
        new AlertDialog.Builder(this).setTitle(Games.label(this, e.pkg))
                .setItems(options, (d, i) -> work("Executando...", () -> {
                    if (i == 2) {
                        engine.discard(e.key());
                        return "Registro descartado. O aparelho não foi alterado.";
                    }
                    Engine.Result r = engine.restore(e.key(), i == 1);
                    state.evidence(Collections.singletonList(r));
                    return r.outcome + ": " + r.detail;
                }))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // Servico, diagnostico e relatorio

    private void askUsageAccess() {
        new AlertDialog.Builder(this).setTitle("Acesso de uso")
                .setMessage("Para saber quando o jogo abre, permita o \"Acesso de uso\" ao Neon G34 e volte "
                        + "aqui. Se a opção estiver bloqueada, abra as informações do app e, no menu, "
                        + "toque em \"Permitir configurações restritas\".")
                .setPositiveButton("Abrir", (d, w) -> startActivity(
                        new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)))
                .setNegativeButton("Cancelar", (d, w) -> state.prefs.edit().remove("pending_enable").apply())
                .show();
    }

    private void storageMaintenance() {
        if (!ShizukuDevice.authorized()) { toast("Conecte e autorize o Shizuku primeiro."); return; }
        if (state.enabled() || Session.decode(state.prefs.getString("session_open", "")) != null) {
            toast("Desative o monitoramento e feche o jogo antes da manutenção."); return;
        }
        List<App> games = new ArrayList<>();
        for (App app : apps()) if (Games.isGame(this, state, app.pkg)) games.add(app);
        if (games.isEmpty()) { toast("Nenhum jogo reconhecido instalado."); return; }
        String[] names = new String[games.size()];
        for (int i = 0; i < games.size(); i++) names[i] = games.get(i).label;
        new AlertDialog.Builder(this).setTitle("Escolha o jogo para compilar")
                .setItems(names, (dialog, which) -> new AlertDialog.Builder(this)
                        .setTitle("Confirmar manutenção")
                        .setMessage("O Android vai executar o bg-dexopt-job e compilar " + names[which] + " no modo speed. Pode demorar, consumir energia e aquecer. Não apaga dados pessoais, mas caches serão recriados. O modo speed pode ocupar mais armazenamento e não garante mais FPS. Execute sem jogar.")
                        .setPositiveButton("Executar", (d, w) -> work("Executando manutenção do Android...", () -> {
                            if (state.enabled() || Session.decode(state.prefs.getString("session_open", "")) != null)
                                return "Cancelado: uma sessão de jogo/monitoramento foi iniciada.";
                            try {
                                return new ShizukuDevice(this).service().runStorageMaintenance(games.get(which).pkg);
                            } catch (Exception e) {
                                return "Falha na manutenção: " + e.getMessage();
                            }
                        }))
                        .setNegativeButton("Cancelar", null).show())
                .setNegativeButton("Cancelar", null).show();
    }
    private void diagnose() {
        work("Lendo...", () -> {
            MonitorService.Reading r = MonitorService.read(this);
            String text = "Modelo: " + Build.MODEL + "\nAndroid: " + Build.VERSION.RELEASE
                    + "\n" + r.summary() + "\n";
            try {
                Session latest = state.latestSession();
                return text + new ShizukuDevice(this).service().diagnose(latest == null ? "" : latest.game);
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
