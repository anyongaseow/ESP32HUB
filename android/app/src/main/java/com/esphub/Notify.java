package com.esphub;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/** Notifikasi "unduhan selesai" di bilah notifikasi. Ketuk = buka file. */
final class Notify {

    private static final String CHANNEL = "unduhan";

    private Notify() { }

    static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT >= 33
                && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        return c.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static void downloaded(Context c, String title, MapExport.Saved f) {
        if (!allowed(c)) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Unduhan selesai", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Pemberitahuan saat file peta atau titik selesai disimpan di Download");
            nm.createNotificationChannel(ch);
        }
        Intent view = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(f.uri, f.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        Intent open = Intent.createChooser(view, "Buka " + f.name + " dengan").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int id = (int) (System.currentTimeMillis() & 0x7fffffff);
        PendingIntent pi = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_download)
                .setColor(Ui.color(c, R.color.accent))
                .setContentTitle(title)
                .setContentText("Download/ESP32Hub/Peta/" + f.name)
                .setStyle(new Notification.BigTextStyle().bigText("Download/ESP32Hub/Peta/" + f.name + "\nKetuk untuk membuka."))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(id, n);
    }
}
