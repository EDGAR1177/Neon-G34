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
    private final SnapshotStore snapshotStore;

    AppState(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("app", Context.MODE_PRIVATE);
        snapshotStore = new SnapshotStore(context);
    }

    static boolean supportedModel() {
        // ANY_DEVICE so existe na compilacao de teste do emulador.
        return BuildConfig.ANY_DEVICE || Build.MODEL.toLowerCase(Locale.ROOT).contains("g34");
    }

    static String time(long millis) {
        return new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ROOT).format(new Date(millis));
    }

    boolean enabled() {
        return prefs.getBoolean("enabled", false);
    }

    Set<String> extraGames() {
        return new HashSet<>(prefs.getStringSet("extra_games", new HashSet<>()));
    }

    /** Operacoes de uma sessao; inicio 0 = fora de sessao (so vai para o historico). */
    void addOps(long session, List<String> ops) {
        synchronized (AppState.class) {
            for (String op : ops) {
                String[] p = op.split("\t", 3);
                if (p.length == 3) history(p[1] + " | " + p[2]);
                if (session > 0) append("ops", session + "\t" + op, 600);
            }
        }
    }

    List<String> ops(long session) {
        List<String> out = new ArrayList<>();
        for (String line : prefs.getString("ops", "").split("\n")) {
            if (line.startsWith(session + "\t")) out.add(line.substring(line.indexOf('\t') + 1));
        }
        return out;
    }

    /** Pedidos que esperavam o Shizuku deixam de estar pendentes quando sao enviados. */
    void dropPending(long session) {
        synchronized (AppState.class) {
            List<String> kept = new ArrayList<>();
            for (String line : prefs.getString("ops", "").split("\n")) {
                if (!line.startsWith(session + "\t" + Ops.APPLY + "\t" + Ops.PENDING)) kept.add(line);
            }
            prefs.edit().putString("ops", String.join("\n", kept)).commit();
        }
    }

    /** Sessao em curso ou a ultima encerrada. */
    Session latestSession() {
        Session open = Session.decode(prefs.getString("session_open", ""));
        if (open != null) return open;
        List<Session> list = sessions();
        return list.isEmpty() ? null : list.get(list.size() - 1);
    }

    /** Apps que o usuario mandou nunca limitar. */
    Set<String> protectedApps() {
        return new java.util.HashSet<>(prefs.getStringSet("protected_apps", Rules.PROTECTED_DEFAULT));
    }


    @Override
    public List<String> entries() {
        if (snapshotStore.file().exists()) {
            List<String> stored = snapshotStore.readLines();
            if (!snapshotStore.lastError().isEmpty()) {
                prefs.edit().putString("snapshot_error", snapshotStore.lastError()).apply();
            }
            return stored;
        }
        String legacy = prefs.getString("journal", "");
        List<String> migrated = legacy.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(legacy.split("\\n")));
        if (!migrated.isEmpty() && snapshotStore.writeLines(migrated)) {
            prefs.edit().remove("journal").remove("snapshot_error").commit();
        }
        return migrated;
    }

    @Override
    public boolean save(List<String> entries) {
        if (snapshotStore.file().exists() && !snapshotStore.lastError().isEmpty()) {
            prefs.edit().putString("snapshot_error", snapshotStore.lastError()).commit();
            return false;
        }
        boolean saved = snapshotStore.writeLines(entries);
        prefs.edit().putString("snapshot_error", saved ? "" : snapshotStore.lastError()).commit();
        return saved;
    }

    @Override
    public void history(String line) {
        synchronized (AppState.class) {
            String entry = time(System.currentTimeMillis()) + " " + line.replace('\n', ' ');
            append("history", entry, HISTORY_LIMIT);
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
