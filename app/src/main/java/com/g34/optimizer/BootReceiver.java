package com.g34.optimizer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Ajustes sobrevivem ao reinicio e o Shizuku nao: avisar para abrir o app e restaurar. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        AppState state = new AppState(context);
        boolean pending = !state.entries().isEmpty();
        if (!pending && !state.enabled()) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("boot", "Avisos",
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        manager.notify(2, new Notification.Builder(context, "boot")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle(pending ? "Há ajustes a restaurar" : "Neon G34 precisa do Shizuku")
                .setContentText("Inicie o Shizuku e abra o Neon G34.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
    }
}
