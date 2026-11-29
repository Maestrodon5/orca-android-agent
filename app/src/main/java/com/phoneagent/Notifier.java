package com.phoneagent;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/** "Run finished" notifications in the notification bar. Tapping one opens that session. */
public final class Notifier {
    static final String CHANNEL = "runs";
    private Notifier() { }

    static void ensureChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Finished tasks", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("Tells you when Orca finishes, stops or needs you");
        nm.createNotificationChannel(ch);
    }

    public static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        return nm != null && nm.areNotificationsEnabled();
    }

    /** status: done | idle (replied) | stopped | error */
    public static void runFinished(Context c, String sessionId, String task, String status, String summary) {
        if (!new Prefs(c).b("notify_done", true) || !allowed(c)) return;
        try {
            ensureChannel(c);
            String title;
            switch (status) {
                case "done": title = "Done: " + task; break;
                case "idle": title = "Orca replied: " + task; break;
                case "stopped": title = "Stopped: " + task; break;
                default: title = "Didn't finish: " + task;
            }
            Intent open = new Intent(c, SessionActivity.class).putExtra("id", sessionId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, sessionId.hashCode(), open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setColor(0xFF15905E)
                    .setContentTitle(title.length() > 80 ? title.substring(0, 79) + "…" : title)
                    .setContentText(summary)
                    .setStyle(new Notification.BigTextStyle().bigText(summary))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_STATUS)
                    .build();
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(sessionId.hashCode(), n);
        } catch (Exception ignored) { }
    }
}
