package com.g34.optimizer;

import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Relatorio .txt. "FUNCIONANDO" so com prova obtida neste aparelho. Chamar fora da thread principal. */
final class Report {
    private static final String OK = "FUNCIONANDO", FAIL = "FALHOU", PART = "PARCIALMENTE IMPLEMENTADO",
            NONE = "NÃO IMPLEMENTADO", UNTESTED = "NÃO FOI POSSÍVEL TESTAR";

    private Report() { }

    static File write(Context context) throws Exception {
        String text = build(context);
        File folder = new File(context.getFilesDir(), "reports");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new Exception("sem pasta para o relatorio");
        File file = new File(folder, "NeonG34_relatorio_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()) + ".txt");
        try (Writer out = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            out.write(text);
        }
        return file;
    }

    private static String build(Context context) {
        AppState state = new AppState(context);
        ShizukuDevice device = new ShizukuDevice(context);
        StringBuilder s = new StringBuilder("RELATÓRIO NEON G34 (G34 Optimizer)\n");

        section(s, "APARELHO");
        line(s, "Modelo", Build.MODEL + (AppState.supportedModel() ? "" : " (não suportado: nada é alterado)"));
        line(s, "Android", Build.VERSION.RELEASE);
        line(s, "Aplicativo", version(context));
        line(s, "Data", AppState.time(System.currentTimeMillis()));

        String raw = "";
        String shellError = "";
        try {
            raw = device.service().diagnose(state.game());
        } catch (Exception e) {
            shellError = e.getMessage() != null ? e.getMessage() : e.toString();
        }

        section(s, "SHIZUKU");
        line(s, "Instalado", yes(ShizukuDevice.installed(context)));
        line(s, "Conectado", yes(ShizukuDevice.connected()));
        line(s, "Autorizado", yes(ShizukuDevice.authorized()));
        String probe;
        try {
            String answer = device.service().getBackground(context.getPackageName());
            probe = answer.startsWith("0\n") ? OK : FAIL + ": " + answer.replace('\n', ' ');
        } catch (Exception e) {
            probe = FAIL + ": " + e.getMessage();
        }
        line(s, "Execução de comandos", probe);
        line(s, "Último erro", ShizukuDevice.lastError.isEmpty() ? "nenhum" : ShizukuDevice.lastError);

        List<Engine.Entry> active = new Engine(device, state).active();
        section(s, "PERFIS");
        for (int p = Rules.ECONOMY; p <= Rules.EXTREME; p++) {
            String status = state.profile() != p ? UNTESTED + " (não está ativo)"
                    : state.prefs.getString("profile_result", "ativo, sem resultado registrado");
            line(s, Rules.name(p), status);
        }
        line(s, "Perfil ativo", Rules.name(state.profile()));
        line(s, "Jogo escolhido", state.game().isEmpty() ? "nenhum" : state.game());
        line(s, "Apps limitados escolhidos", String.valueOf(state.backgroundApps().size()));

        section(s, "FUNCIONALIDADES");
        line(s, "Limitar apps em segundo plano", evidence(state, Engine.BACKGROUND));
        line(s, "Modo de jogo do Android", evidence(state, Engine.GAME_MODE));
        line(s, "Restauração", evidence(state, "restore"));
        line(s, "Faixa de espera (Economia)", evidence(state, Engine.BUCKET));
        String kill = state.prefs.getString("last_kill", null);
        line(s, "Encerrar processos em cache (Extreme)", kill == null ? UNTESTED
                : PART + " (efeito não verificável; " + kill + ")");
        line(s, "Aplicação automática ao abrir o jogo", proof(state, "ok_auto_apply",
                GameWatcher.allowed(context) ? "" : " (sem acesso de uso)"));
        line(s, "Restauração automática ao sair", proof(state, "ok_auto_restore", ""));
        line(s, "Automático ligado", yes(state.prefs.getBoolean("auto", false)));
        line(s, "Game Mode autorizado", yes(state.prefs.getBoolean("use_game_mode", false)));
        line(s, "Proteção térmica", proof(state, "ok_heat", " (nenhum modo performance precisou ser desfeito)"));
        List<Session> sessions = state.sessions();
        boolean measured = false;
        for (Session session : sessions) measured |= session.measured();
        line(s, "Medição de FPS e travamentos", measured ? OK : sessions.isEmpty() ? UNTESTED
                : FAIL + ": " + sessions.get(sessions.size() - 1).frameNote);
        line(s, "Registro por partida", sessions.isEmpty() ? UNTESTED
                + (GameWatcher.allowed(context) ? "" : " (sem acesso de uso)") : OK);
        line(s, "Efeito na bateria e na temperatura", UNTESTED + " (compare em uso real)");
        line(s, "Resolução, DPI, escala e taxa de atualização", "não são alterados por decisão do projeto");

        section(s, "ÚLTIMA PARTIDA");
        if (state.prefs.contains("session_open")) {
            s.append("Há uma partida ainda aberta: espere 30 s fora do jogo e gere de novo.\n");
        }
        s.append(sessions.isEmpty() ? "nenhuma partida registrada\n"
                : sessions.get(sessions.size() - 1).report());
        section(s, "AVALIAÇÃO (com x sem otimização)");
        s.append(Session.compare(sessions));
        section(s, "PARTIDAS REGISTRADAS");
        for (Session session : sessions) s.append(summary(session)).append('\n');

        section(s, "AJUSTES ATIVOS");
        if (active.isEmpty()) s.append("nenhum\n");
        for (Engine.Entry e : active) {
            String now;
            try {
                now = device.read(e.type, e.pkg);
            } catch (Exception ex) {
                now = "ilegível";
            }
            s.append(now.equals(e.applied) ? "APLICADO E VERIFICADO " : "NÃO CONFERE ");
            s.append(e.type).append(' ').append(e.pkg).append(": original ").append(e.original)
                    .append(", aplicado ").append(e.applied).append(", atual ").append(now)
                    .append(", ").append(e.state).append(", ").append(AppState.time(e.time)).append('\n');
        }

        section(s, "SERVIÇO");
        long tick = state.prefs.getLong("tick", 0);
        boolean recent = System.currentTimeMillis() - tick < 150_000;
        line(s, "Estado", MonitorService.running ? "ativo"
                : state.prefs.getBoolean("service_wanted", false) ? "INTERROMPIDO pelo sistema" : "parado");
        line(s, "Monitoramento", MonitorService.running && recent ? OK : tick == 0 ? UNTESTED : "parado");
        line(s, "Última leitura do serviço", tick == 0 ? "nunca" : AppState.time(tick));
        line(s, "Erro", state.prefs.getString("service_error", "nenhum"));

        section(s, "MEMÓRIA E TEMPERATURA");
        MonitorService.Reading r = MonitorService.read(context);
        line(s, "RAM", OK + ": " + r.freeMb + " MB livres de " + r.totalMb + " MB" + (r.lowMemory ? " (baixa)" : ""));
        line(s, "Temperatura da bateria", Float.isNaN(r.batteryC) ? FAIL : OK + ": " + r.batteryC + " C");
        line(s, "Estado térmico", OK + ": " + MonitorService.thermalName(r.thermal));
        float headroom = context.getSystemService(PowerManager.class).getThermalHeadroom(10);
        line(s, "Folga térmica", Float.isNaN(headroom) ? UNTESTED + " (sem dados agora)" : OK + ": " + headroom);

        section(s, "HISTÓRICO");
        List<String> history = state.historyLines();
        if (history.isEmpty()) s.append("vazio\n");
        for (String item : history) s.append(item).append('\n');

        section(s, "RESPOSTAS DO SISTEMA (para análise)");
        s.append(raw.isEmpty() ? "indisponíveis: " + shellError + "\n" : raw);
        return s.toString();
    }

    private static String proof(AppState state, String key, String why) {
        String when = state.prefs.getString(key, null);
        return when != null ? OK + " (confirmado em " + when + ")" : UNTESTED + why;
    }

    static String summary(Session s) {
        return AppState.time(s.start) + " | " + s.seconds() / 60 + " min | " + s.label() + " | "
                + (s.measured() ? String.format(Locale.ROOT, "%.1f FPS, %.1f%% lentos", s.fps(), s.slowPercent())
                : "FPS não medido") + " | máx. " + Session.degrees(s.tempMax);
    }

    private static String evidence(AppState state, String type) {
        String ok = state.prefs.getString("ok_" + type, null);
        String fail = state.prefs.getString("fail_" + type, null);
        String skip = state.prefs.getString("skip_" + type, null);
        if (ok != null && fail != null) return PART + " (sucesso em " + ok + "; falha: " + fail + ")";
        if (ok != null) return OK + " (valor confirmado em " + ok + ")";
        if (fail != null) return FAIL + ": " + fail;
        return UNTESTED + (skip != null ? " (" + skip + ")" : "");
    }

    static String version(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private static String yes(boolean value) {
        return value ? "sim" : "não";
    }

    private static void section(StringBuilder s, String title) {
        s.append("\n== ").append(title).append(" ==\n");
    }

    private static void line(StringBuilder s, String label, String value) {
        s.append(label).append(": ").append(value).append('\n');
    }
}
