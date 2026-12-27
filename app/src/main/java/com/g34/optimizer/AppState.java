package com.g34.optimizer;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Preferencias, registro persistente e a unica fila que altera o aparelho. */
public class AppState implements Engine.Store {
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final int HISTORY_LIMIT = 200;

    final SharedPreferences prefs;

    AppState(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("app", Context.MODE_PRIVATE);
    }

    static boolean supportedModel() {
        return Build.MODEL.toLowerCase(Locale.ROOT).contains("g34");
    }

    static String time(long millis) {
        return new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ROOT).format(new Date(millis));
    }

    int profile() {
        return prefs.getInt("active_profile", Rules.NONE);
    }

    String game() {
        return prefs.getString("game", "");
    }

    Set<String> backgroundApps() {
        return new HashSet<>(prefs.getStringSet("apps", new HashSet<>()));
    }

    @Override
    public List<String> entries() {
        String all = prefs.getString("journal", "");
        return all.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(all.split("\n")));
    }

    @Override
    public boolean save(List<String> entries) {
        return prefs.edit().putString("journal", String.join("\n", entries)).commit();
    }

    @Override
    public void history(String line) {
        synchronized (AppState.class) {
            String entry = time(System.currentTimeMillis()) + " " + line.replace('\n', ' ');
            append("history", entry, HISTORY_LIMIT);
            if (prefs.contains("session_open")) append("session_events", entry, 150);
        }
    }

    private void append(String key, String entry, int limit) {
        String all = prefs.getString(key, "");
        List<String> lines = new ArrayList<>();
        if (!all.isEmpty()) lines.addAll(Arrays.asList(all.split("\n")));
        lines.add(entry);
        while (lines.size() > limit) lines.remove(0);
        prefs.edit().putString(key, String.join("\n", lines)).commit();
    }

    /** Ultimas partidas, da mais antiga para a mais nova. */
    List<Session> sessions() {
        List<Session> list = new ArrayList<>();
        for (String block : prefs.getString("sessions", "").split("\n---\n")) {
            Session s = Session.decode(block);
            if (s != null) list.add(s);
        }
        return list;
    }

    private void saveSessions(List<Session> list) {
        while (list.size() > 20) list.remove(0);
        List<String> blocks = new ArrayList<>();
        for (Session s : list) blocks.add(s.encode());
        prefs.edit().putString("sessions", String.join("\n---\n", blocks)).commit();
    }

    void addSession(Session session) {
        synchronized (AppState.class) {
            List<Session> list = sessions();
            list.add(session);
            saveSessions(list);
        }
    }

    /** A restauracao ao sair acontece depois de fechar a sessao: anota nela mesmo assim. */
    void addToLastSession(List<Engine.Result> results) {
        synchronized (AppState.class) {
            List<Session> list = sessions();
            // Restauracao muito depois (ex.: nova tentativa) nao pertence a essa partida.
            if (list.isEmpty() || System.currentTimeMillis() - list.get(list.size() - 1).end > 600_000) return;
            for (Engine.Result r : results) {
                list.get(list.size() - 1).events.add(time(System.currentTimeMillis()) + " " + r.type + " "
                        + r.pkg + " " + r.outcome + ": " + r.detail);
            }
            saveSessions(list);
        }
    }

    void replaceSession(Session session) {
        synchronized (AppState.class) {
            List<Session> list = sessions();
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).start == session.start) list.set(i, session);
            }
            saveSessions(list);
        }
    }

    List<String> historyLines() {
        String all = prefs.getString("history", "");
        return all.isEmpty() ? new ArrayList<>() : Arrays.asList(all.split("\n"));
    }

    /** Guarda a prova, neste aparelho, de que cada tipo de operacao funcionou ou falhou. */
    void evidence(List<Engine.Result> results) {
        SharedPreferences.Editor editor = prefs.edit();
        for (Engine.Result r : results) {
            String stamp = time(System.currentTimeMillis());
            if (r.outcome == Engine.Outcome.APPLIED) editor.putString("ok_" + r.type, stamp);
            if (r.outcome == Engine.Outcome.RESTORED) editor.putString("ok_restore", stamp);
            if (r.outcome == Engine.Outcome.CONFLICT
                    || (r.outcome == Engine.Outcome.FAILED && r.detail.startsWith("restauracao"))) {
                editor.putString("fail_restore", stamp + " " + r.detail);
            }
            if (r.outcome == Engine.Outcome.FAILED) editor.putString("fail_" + r.type, stamp + " " + r.detail);
            if (r.outcome == Engine.Outcome.SKIPPED) editor.putString("skip_" + r.type, stamp + " " + r.detail);
        }
        editor.apply();
    }
}
