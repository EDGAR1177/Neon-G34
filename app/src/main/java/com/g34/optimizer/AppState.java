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
        List<String> lines = new ArrayList<>(historyLines());
        lines.add(time(System.currentTimeMillis()) + " " + line.replace('\n', ' '));
        while (lines.size() > HISTORY_LIMIT) lines.remove(0);
        prefs.edit().putString("history", String.join("\n", lines)).commit();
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
