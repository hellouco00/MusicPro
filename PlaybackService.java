package com.stargamex.player;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import androidx.core.app.ServiceCompat;

// Mantem a musica tocando com a tela bloqueada.
public class PlaybackService extends Service {
    static Notification notification;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (notification == null) { stopSelf(); return START_NOT_STICKY; }
        try { ServiceCompat.startForeground(this, 2026, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); }
        catch (Exception e) { stopSelf(); }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
