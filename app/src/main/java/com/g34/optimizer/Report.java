package com.g34.optimizer;

import android.content.Context;
import android.os.Build;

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
    private static final String OK = "APROVADA", FAIL = "FALHOU", NONE = "NÃO SUPORTADA",
            UNTESTED = "NÃO TESTADA";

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

        List<Session> sessions = state.sessions();
        Session open = Session.decode(state.prefs.getString("session_open", ""));
        if (open != null) open.end = open.lastSample;
        Session latest = open != null ? open : sessions.isEmpty() ? null : sessions.get(sessions.size() - 1);
        section(s, "ÚLTIMA SESSÃO DE JOGO");
        if (open != null) {
            s.append("Sessão ainda aberta (parcial): para o resultado final, fique 30 s fora do jogo e gere de novo.\n");
        }
        s.append(latest == null ? "CONCLUSÃO: DADOS INSUFICIENTES\nNenhuma sessão registrada (ative a "
                + "Estabilidade Gamer e abra um jogo).\n" : latest.report(state.ops(latest.start)));

        String raw = "";
        String shellError = "";
        try {
            raw = device.service().diagnose(latest == null ? "" : latest.game);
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
        section(s, "FUNCIONALIDADES (neste aparelho)");
        line(s, "Otimização habilitada", yes(state.enabled()));
        line(s, "Detecção de jogo e aplicação automática", proof(state, "ok_auto_apply"));
        line(s, "Restauração automática", proof(state, "ok_auto_restore"));
        line(s, "Modos e intervenções Game Mode do jogo", "durante o jogo o app cria um limite de 60 FPS (45 com aquecimento) e remove ao sair, se o jogo não tiver configuração própria");
        line(s, "Modo Performance do jogo (Android)", "não é ativado automaticamente: pode elevar consumo e aquecimento");
        line(s, "Limitar apps em segundo plano", evidence(state, Engine.BACKGROUND));
        line(s, "Faixa de espera", "não é alterada automaticamente pelo NEON");
        line(s, "Encerrar processos em cache", "removido do produto: não é executado");
        line(s, "Compactar memória", "removido do produto: não é executado");
        line(s, "Não perturbe", evidence(state, Engine.DND));
        line(s, "Controle direto de CPU/GPU", NONE + " (sem interface suportada sem root)");
        boolean measured = false;
        for (Session session : sessions) measured |= session.measured();
        line(s, "Medição de FPS e travamentos", measured ? OK : latest == null ? UNTESTED
                : FAIL + ": " + latest.frameNote);
        line(s, "Efeito na temperatura e no FPS", UNTESTED + " (o app não compara)");
        line(s, "Resolução, DPI e escala", "não são alterados (a tela só é limitada a 60 Hz durante o jogo e depois volta)");

        section(s, "AJUSTES ATIVOS");
        if (active.isEmpty()) s.append("nenhum\n");
        for (Engine.Entry e : active) {
            String now;
            try {
                now = device.read(e.type, e.pkg);
            } catch (Exception ex) {
                now = "ilegível";
            }
            s.append(now.equals(e.applied) ? "CONFIRMADA " : "NÃO CONFERE ");
            s.append(e.type).append(' ').append(e.pkg).append(": original ").append(e.original)
                    .append(", aplicado ").append(e.applied).append(", atual ").append(now)
                    .append(", ").append(e.state).append(", ").append(AppState.time(e.time)).append('\n');
        }

        section(s, "SERVIÇO");
        long tick = state.prefs.getLong("tick", 0);
        boolean recent = System.currentTimeMillis() - tick < 150_000;
        line(s, "Estado", MonitorService.running ? "ativo"
                : state.enabled() ? "INTERROMPIDO pelo sistema" : "parado");
        line(s, "Monitoramento", MonitorService.running && recent ? OK : tick == 0 ? UNTESTED : "parado");
        line(s, "Última leitura do serviço", tick == 0 ? "nunca" : AppState.time(tick));
        line(s, "Erro", state.prefs.getString("service_error", "nenhum"));

        section(s, "MEMÓRIA E TEMPERATURA");
        MonitorService.Reading r = MonitorService.read(context);
        line(s, "RAM", OK + ": " + (r.totalMb - r.freeMb) + " MB usados, " + r.freeMb + " MB disponíveis de " + r.totalMb + " MB" + (r.lowMemory ? " (baixa)" : ""));
        line(s, "Temperatura da bateria", Float.isNaN(r.batteryC) ? FAIL : OK + ": " + r.batteryC + " C");
        line(s, "Estado térmico", OK + ": " + MonitorService.thermalName(r.thermal));
        line(s, "Folga térmica prevista (10 s)", Float.isNaN(r.headroom)
                ? UNTESTED + " (sem dados agora)" : OK + ": " + r.headroom);

        section(s, "HISTÓRICO");
        List<String> history = state.historyLines();
        if (history.isEmpty()) s.append("vazio\n");
        for (String item : history) s.append(item).append('\n');

        section(s, "RESPOSTAS DO SISTEMA (para análise)");
        s.append(raw.isEmpty() ? "indisponíveis: " + shellError + "\n" : raw);
        return s.toString();
    }

    private static String proof(AppState state, String key) {
        String when = state.prefs.getString(key, null);
        return when != null ? OK + " (confirmado em " + when + ")" : UNTESTED;
    }

    private static String evidence(AppState state, String type) {
        String ok = state.prefs.getString("ok_" + type, null);
        String fail = state.prefs.getString("fail_" + type, null);
        String skip = state.prefs.getString("skip_" + type, null);
        if (ok != null) return OK + " (confirmado em " + ok + ")" + (fail != null ? "; houve falha: " + fail : "");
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
