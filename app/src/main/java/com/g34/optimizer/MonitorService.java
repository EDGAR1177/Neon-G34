package com.g34.optimizer;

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

/** Controlador automático de sessões: detecta jogos e aciona o motor; não mantém painel de telemetria. */
public class MonitorService extends Service {
    static volatile boolean running;
    private static final String CHANNEL = "neon_optimizer";
    private static final long WATCH_INTERVAL_MS = 10_000;
    private HandlerThread thread;
    private Handler handler;
    private AppState state;
    private GameWatcher watcher;

    private final Runnable watch = new Runnable() {
        @Override public void run() {
            try {
                watcher.check();
            } catch (RuntimeException e) {
                state.prefs.edit().putString("service_error", "controlador de sessão: " + e).apply();
            }
            if (handler != null && running) handler.postDelayed(this, WATCH_INTERVAL_MS);
        }
    };

    static final class Reading {
        float batteryC = Float.NaN, headroom = Float.NaN;
        int thermal;
        boolean hot() {
            return thermal >= PowerManager.THERMAL_STATUS_MODERATE || batteryC >= 42f
                    || (!Float.isNaN(headroom) && headroom >= 0.8f);
        }
    }

    /** Leitura térmica usada para decidir intervenções; nenhuma estatística de RAM/FPS é exibida. */
    static Reading read(Context context) {
        Reading reading = new Reading();
        Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null) {
            int tenths = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            if (tenths != Integer.MIN_VALUE) reading.batteryC = tenths / 10f;
        }
        PowerManager power = context.getSystemService(PowerManager.class);
        reading.thermal = power.getCurrentThermalStatus();
        try {
            reading.headroom = power.getThermalHeadroom(10);
            if (Float.isInfinite(reading.headroom) || reading.headroom < 0f || reading.headroom > 1.5f) {
                reading.headroom = Float.NaN;
            }
        } catch (RuntimeException e) {
            stateError(context, "leitura de folga térmica indisponível: " + e);
            reading.headroom = Float.NaN;
        }
        return reading;
    }

    private static void stateError(Context context, String detail) {
        new AppState(context).prefs.edit().putString("thermal_read_error", detail).apply();
    }

    @Override public void onCreate() {
        super.onCreate();
        state = new AppState(this);
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "NEON Otimizador", NotificationManager.IMPORTANCE_LOW));
            Notification first = notification("Detectando jogos e preparando intervenções compatíveis");
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(1, first);
        } catch (RuntimeException e) {
            state.prefs.edit().putString("service_error", "inicialização do motor: " + e).apply();
            stopSelf();
            return;
        }
        thread = new HandlerThread("neon-optimizer");
        thread.start();
        handler = new Handler(thread.getLooper());
        watcher = new GameWatcher(this, state, handler);
        running = true;
        handler.post(watch);
    }

    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("NEON X — otimizador ativo")
                .setContentText(text)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build();
    }

    static String thermalName(int status) {
        String[] names = {"normal", "leve", "moderado", "severo", "critico", "emergencia", "desligamento"};
        return "termico " + (status >= 0 && status < names.length ? names[status] : "desconhecido");
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }

    @Override public void onDestroy() {
        running = false;
        if (thread != null) {
            if (handler != null && watcher != null) handler.post(watcher::stop);
            thread.quitSafely();
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
