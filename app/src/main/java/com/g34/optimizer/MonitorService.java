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
    private static final long WATCH_INTERVAL_MS = 10_000, STATUS_INTERVAL_MS = 60_000;
    private HandlerThread thread;
    private Handler handler;
    private AppState state;
    private String lastText = "";
    private GameWatcher watcher;

    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            try {
                watcher.check();
            } catch (RuntimeException e) {
                state.prefs.edit().putString("service_error", e.toString()).apply();
            }
            handler.postDelayed(this, WATCH_INTERVAL_MS);
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                Reading reading = read(MonitorService.this);
                Session open = Session.decode(state.prefs.getString("session_open", ""));
                String thermalFps = open != null && "com.roblox.client".equals(open.game)
                        ? state.prefs.getString("thermal_fps", "") : "";
                String text = reading.summary() + " | " + (open != null
                        ? "jogo: " + Games.label(MonitorService.this, open.game) : "aguardando jogo")
                        + (thermalFps.matches("45|60") ? " | limite Game Mode NEON: " + thermalFps + " FPS" : "")
                        + (state.prefs.getBoolean("restore_waiting", false)
                        ? " | RESTAURAÇÃO PENDENTE: inicie o Shizuku"
                        : ShizukuDevice.connected() ? "" : " | Shizuku desconectado");
                if (running && !text.equals(lastText)) {
                    getSystemService(NotificationManager.class).notify(1, notification(reading.hot(), text));
                    lastText = text;
                }
                state.prefs.edit().putLong("tick", System.currentTimeMillis()).apply();
            } catch (RuntimeException e) {
                state.prefs.edit().putString("service_error", e.toString()).apply();
            }
            handler.postDelayed(this, STATUS_INTERVAL_MS);
        }
    };

    static class Reading {
        long freeMb, totalMb;
        boolean lowMemory;
        float batteryC = Float.NaN, headroom = Float.NaN;
        int thermal;

        boolean hot() {
            return thermal >= PowerManager.THERMAL_STATUS_MODERATE || batteryC >= 42f
                    || (!Float.isNaN(headroom) && headroom >= 0.8f);
        }

        String summary() {
            return String.format(Locale.ROOT, "RAM livre %d MB%s | Bateria %s | %s", freeMb,
                    lowMemory ? " (baixa)" : "",
                    Float.isNaN(batteryC) ? "?" : String.format(Locale.ROOT, "%.1f C", batteryC),
                    thermalName(thermal) + (Float.isNaN(headroom) ? "" : String.format(Locale.ROOT, " | folga térmica 10s %.2f", headroom)));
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
        // Leitura preditiva de 10 s. E somente telemetria: nao altera clocks nem modos.
        try {
            r.headroom = power.getThermalHeadroom(10);
            if (Float.isInfinite(r.headroom) || r.headroom < 0f || r.headroom > 1.5f) {
                r.headroom = Float.NaN;
            }
        } catch (RuntimeException ignored) {
            r.headroom = Float.NaN;
        }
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
