package com.g34.optimizer;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;

import java.util.Locale;

/** Monitor leve de RAM, temperatura e perfil. Nao altera nada no aparelho. */
public class MonitorService extends Service {
    static volatile boolean running;
    private static final String CHANNEL = "monitor";
    private HandlerThread thread;
    private Handler handler;
    private AppState state;
    private String lastText = "";
    private GameWatcher watcher;
    private PowerManager.OnThermalStatusChangedListener thermalListener;

    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            try {
                watcher.check();
                guardHeat();
            } catch (RuntimeException e) {
                state.prefs.edit().putString("service_error", e.toString()).apply();
            }
            handler.postDelayed(this, state.prefs.getBoolean("auto", false) ? 3000
                    : GameWatcher.allowed(MonitorService.this) ? 5000 : 10000);
        }
    };

    /** Severo: desfaz o modo performance. So volta quando cair para "leve" ou menos. */
    private void guardHeat() {
        int status = getSystemService(PowerManager.class).getCurrentThermalStatus();
        boolean hold = state.prefs.getBoolean("thermal_hold", false);
        if (status >= PowerManager.THERMAL_STATUS_SEVERE && !hold) {
            state.prefs.edit().putBoolean("thermal_hold", true).commit();
            state.history("protecao termica: aquecimento severo; novos pedidos de desempenho bloqueados");
            AppState.WORKER.execute(() -> {
                Engine engine = new Engine(new ShizukuDevice(this), state);
                for (Engine.Entry e : engine.active()) {
                    if (e.type.equals(Engine.GAME_MODE) && e.applied.equals("performance")) {
                        Engine.Result result = engine.restore(e.key(), false);
                        state.evidence(java.util.Collections.singletonList(result));
                        if (result.outcome == Engine.Outcome.RESTORED) {
                            state.prefs.edit().putBoolean("heat_removed", true)
                                    .putString("ok_heat", AppState.time(System.currentTimeMillis())).commit();
                        }
                    }
                }
            });
        } else if (status <= PowerManager.THERMAL_STATUS_LIGHT && hold) {
            state.prefs.edit().putBoolean("thermal_hold", false).commit();
            state.history("protecao termica: temperatura voltou ao normal");
            // Devolve so o modo que o proprio calor desfez, conferindo dentro da fila.
            AppState.WORKER.execute(() -> {
                if (state.profile() != Rules.EXTREME || !state.prefs.getBoolean("heat_removed", false)
                        || !state.prefs.getBoolean("use_game_mode", false)) {
                    return;
                }
                state.prefs.edit().remove("heat_removed").commit();
                Engine engine = new Engine(new ShizukuDevice(this), state);
                state.evidence(java.util.Collections.singletonList(
                        engine.add(new Engine.Change(Engine.GAME_MODE, state.game(), "performance"))));
            });
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                Reading reading = read(MonitorService.this);
                String text = reading.summary() + " | " + Rules.name(state.profile())
                        + (ShizukuDevice.connected() ? "" : " | Shizuku desconectado");
                if (running && !text.equals(lastText)) {
                    getSystemService(NotificationManager.class).notify(1, notification(reading.hot(), text));
                    lastText = text;
                }
                state.prefs.edit().putLong("tick", System.currentTimeMillis()).apply();
            } catch (RuntimeException e) {
                state.prefs.edit().putString("service_error", e.toString()).apply();
            }
            handler.postDelayed(this, Rules.monitorSeconds(state.profile()) * 1000L);
        }
    };

    static class Reading {
        long freeMb, totalMb;
        boolean lowMemory;
        float batteryC = Float.NaN, headroom = Float.NaN;
        int thermal;

        boolean hot() {
            return thermal >= PowerManager.THERMAL_STATUS_MODERATE || batteryC >= 42f;
        }

        String summary() {
            return String.format(Locale.ROOT, "RAM livre %d MB%s | Bateria %s | %s", freeMb,
                    lowMemory ? " (baixa)" : "",
                    Float.isNaN(batteryC) ? "?" : String.format(Locale.ROOT, "%.1f C", batteryC),
                    thermalName(thermal));
        }
    }

    static Reading read(Context context) {
        Reading r = new Reading();
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        context.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        r.freeMb = memory.availMem / 1048576;
        r.totalMb = memory.totalMem / 1048576;
        r.lowMemory = memory.lowMemory;
        Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null) {
            int tenths = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            if (tenths != Integer.MIN_VALUE) r.batteryC = tenths / 10f;
        }
        PowerManager power = context.getSystemService(PowerManager.class);
        r.thermal = power.getCurrentThermalStatus();
        return r;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        state = new AppState(this);
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Monitor", NotificationManager.IMPORTANCE_LOW));
            Notification first = notification(false, "Iniciando monitoramento");
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(1, first);
            }
        } catch (RuntimeException e) {
            state.prefs.edit().putString("service_error", e.toString()).apply();
            stopSelf();
            return;
        }
        thread = new HandlerThread("monitor");
        thread.start();
        handler = new Handler(thread.getLooper());
        running = true;
        watcher = new GameWatcher(this, state, handler);
        handler.post(tick);
        handler.post(watch);
        thermalListener = status -> handler.post(this::guardHeat);
        getSystemService(PowerManager.class).addThermalStatusListener(thermalListener);
    }

    private Notification notification(boolean hot, String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle(hot ? "Neon G34: aparelho quente" : "Neon G34 ativo")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build();
    }

    static String thermalName(int status) {
        String[] names = {"normal", "leve", "moderado", "severo", "critico", "emergencia", "desligamento"};
        return "termico " + (status >= 0 && status < names.length ? names[status] : "desconhecido");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (thermalListener != null) {
            getSystemService(PowerManager.class).removeThermalStatusListener(thermalListener);
        }
        if (thread != null) {
            handler.post(watcher::stop);
            thread.quitSafely();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
