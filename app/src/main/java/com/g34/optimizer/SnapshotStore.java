package com.g34.optimizer;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Snapshot durável em filesDir/neon_snapshot.json. Só grava snapshots já validados pelo Engine. */
final class SnapshotStore {
    private final File file;
    private String lastError = "";

    SnapshotStore(Context context) {
        file = new File(context.getApplicationContext().getFilesDir(), "neon_snapshot.json");
    }

    synchronized List<String> readLines() {
        List<String> lines = new ArrayList<>();
        if (!file.exists()) return lines;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) Math.min(file.length(), 2_000_000L)];
            int count = in.read(data);
            JSONObject root = new JSONObject(new String(data, 0, Math.max(0, count), StandardCharsets.UTF_8));
            JSONArray entries = root.optJSONArray("entries");
            if (entries == null) throw new IllegalStateException("snapshot sem lista entries");
            for (int i = 0; i < entries.length(); i++) {
                JSONObject item = entries.getJSONObject(i);
                Engine.Entry entry = new Engine.Entry(item.getString("type"), item.getString("pkg"),
                        item.getString("original"), item.getString("applied"),
                        item.getString("state"), item.getLong("time"));
                lines.add(entry.encode());
            }
            lastError = "";
        } catch (Exception e) {
            lastError = "Falha lendo " + file.getName() + ": " + e;
            return new ArrayList<>();
        }
        return lines;
    }

    synchronized boolean writeLines(List<String> lines) {
        try {
            JSONArray entries = new JSONArray();
            for (String line : lines) {
                Engine.Entry entry = Engine.Entry.decode(line);
                if (entry == null) throw new IllegalArgumentException("entrada de snapshot inválida");
                JSONObject item = new JSONObject();
                item.put("type", entry.type);
                item.put("pkg", entry.pkg);
                item.put("original", entry.original);
                item.put("applied", entry.applied);
                item.put("state", entry.state);
                item.put("time", entry.time);
                entries.put(item);
            }
            JSONObject root = new JSONObject();
            root.put("schema", 1);
            root.put("entries", entries);
            File temp = new File(file.getParentFile(), file.getName() + ".tmp");
            byte[] bytes = root.toString(2).getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (file.exists() && !file.delete()) throw new IllegalStateException("não foi possível substituir snapshot antigo");
            if (!temp.renameTo(file)) throw new IllegalStateException("não foi possível finalizar snapshot JSON");
            lastError = "";
            return true;
        } catch (Exception e) {
            lastError = "Falha gravando " + file.getName() + ": " + e;
            return false;
        }
    }

    synchronized String lastError() { return lastError; }
    File file() { return file; }
}
