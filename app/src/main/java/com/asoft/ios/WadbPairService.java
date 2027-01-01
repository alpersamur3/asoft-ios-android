package com.asoft.ios;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.os.IBinder;

import java.io.IOException;

/**
 * Pairing with this phone's Wireless debugging (WirelessAdb). Settings shows the six digits in a dialog that
 * closes, and its port with it, as soon as the user leaves that screen, so the code cannot be typed in the app:
 * it goes into this service's notification, which has a reply field (as Shizuku does it). The service looks for
 * the dialog's port (AdbMdns), asks for the code once it is there, pairs, and says how it went. It ends after
 * the pairing or ten minutes.
 */
public class WadbPairService extends Service {
    private static final String CHANNEL = "wadb", KEY_CODE = "code";
    private static final int ID = 4;
    private static final long GIVE_UP_MS = 10 * 60_000;

    /** What the pairing is doing, for the app's own screen; null when no pairing runs. */
    static volatile String state;
    /** Whether the service has found the pairing dialog's port (AdbMdns): the app's code dialog then does not ask for it. */
    static volatile boolean portFound;

    private AdbMdns mdns;
    private volatile int port = -1;
    private volatile boolean pairing, done;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable giveUp = () -> finish(getString(R.string.wadb_pair_timeout_status));

    static void start(Context c) {
        c.startForegroundService(new Intent(c, WadbPairService.class));
    }

    static boolean running() {
        return state != null;
    }

    /**
     * The code typed in the app's own dialog (PairingInput), for the running service: it pairs as it does for the
     * notification's reply. Port 0 means the one the service found; a typed port is used for this pairing only.
     */
    static void type(Context c, String code, int port) {
        c.startService(new Intent(c, WadbPairService.class).setAction("typed").putExtra("code", code).putExtra("port", port));
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    private PendingIntent self(String action, int flags) {
        return PendingIntent.getService(this, action.hashCode(), new Intent(this, WadbPairService.class).setAction(action), flags);
    }

    /** The notification: @text, with the reply field when @ask. */
    private Notification notification(String text, boolean ask, boolean ongoing) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        // high: it has to come up over Settings' pairing dialog, where the user is
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.wadb_pair_channel_name),
                NotificationManager.IMPORTANCE_HIGH));
        Notification.Builder n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_asoft)
                .setContentTitle(Brand.titled(getString(R.string.wadb_pair_title_suffix)))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(ongoing)
                .setOnlyAlertOnce(!ask)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (ask) {
            RemoteInput in = new RemoteInput.Builder(KEY_CODE).setLabel(getString(R.string.settings_wadb_code_title)).build();
            // mutable: Android writes the typed code into it
            n.addAction(new Notification.Action.Builder(null, getString(R.string.wadb_pair_enter_code_action),
                    self("code", PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).addRemoteInput(in).build());
        }
        if (ongoing) {
            n.addAction(new Notification.Action.Builder(null, getString(R.string.common_cancel),
                    self("cancel", PendingIntent.FLAG_IMMUTABLE)).build());
        }
        return n.build();
    }

    private void show(String text, boolean ask) {
        state = text;
        startForeground(ID, notification(text, ask, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    }

    private String searching() {
        return getString(R.string.wadb_pair_searching_status);
    }

    /** The last start given: a stop names it, so that it never ends the service under a newer one (HostedService.lastStart). */
    private int lastStart;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStart = startId;
        String action = intent == null ? null : intent.getAction();
        if ("cancel".equals(action)) {
            finish(null);
            return START_NOT_STICKY;
        }
        if ("typed".equals(action)) {
            // from the app's dialog: only for a pairing that runs and is not pairing now (no restart of the search)
            if (state != null && !done && !pairing) {
                pairWith(intent.getStringExtra("code"), intent.getIntExtra("port", 0));
            } else if (state == null) {
                stopSelfResult(startId);        // the pairing ended meanwhile: the service does not stay for this
            }
            return START_NOT_STICKY;
        }
        if ("code".equals(action)) {
            Bundle b = RemoteInput.getResultsFromIntent(intent);
            CharSequence typed = b == null ? null : b.getCharSequence(KEY_CODE);
            if (state == null) {
                show(searching(), false);     // the service was gone (its notification is from another life): start over
                look();
            } else if (typed != null) {
                pair(typed.toString());
            }
            return START_NOT_STICKY;
        }
        done = false;
        show(searching(), false);
        look();
        main.removeCallbacks(giveUp);
        main.postDelayed(giveUp, GIVE_UP_MS);
        return START_NOT_STICKY;
    }

    /** Watches for the pairing dialog's port; the notification asks for the code while there is one. */
    private void look() {
        if (mdns != null) {
            return;
        }
        mdns = new AdbMdns(this, AdbMdns.PAIRING, p -> main.post(() -> {
            if (done || pairing) {
                return;
            }
            port = p;
            portFound = p > 0;
            if (p > 0) {
                show(getString(R.string.wadb_pair_dialog_open_status), true);
            } else {
                show(searching(), false);
            }
        }));
        mdns.start();
    }

    /**
     * The reply: six digits, or the digits, a space and the port when the dialog was not found by itself (it
     * shows "IP address & Port").
     */
    private void pair(String typed) {
        String[] parts = typed.trim().split("[\\s:]+");
        String code = parts[0].replaceAll("\\D", "");
        int p = port;
        if (parts.length > 1) {
            try {
                p = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                // the found port then
            }
        }
        pairWith(code, p);
    }

    /** Pairs with the six digits of @code on @given, or on the found port when @given is 0 or less; says what is missing otherwise. */
    private void pairWith(String code, int given) {
        int p = given > 0 ? given : port;
        if (code == null || code.length() != 6) {
            show(getString(R.string.wadb_pair_six_digits_status), true);
            return;
        }
        if (p <= 0) {
            show(getString(R.string.wadb_pair_no_dialog_status), true);
            return;
        }
        int usePort = p;
        pairing = true;
        show(getString(R.string.settings_wadb_pairing), false);
        new Thread(() -> {
            String said;
            boolean ok = false;
            try {
                WirelessAdb.pair(this, usePort, code);
                ok = true;
                MemoryCleaner.setEnabled(this, true);
                String out;
                try {
                    out = WirelessAdb.shell(this, "id -u", 15_000).trim();
                } catch (IOException e) {
                    out = null;
                    AppLog.note(this, "wireless adb: paired, but the first connection failed: " + e);
                }
                said = "2000".equals(out) ? getString(R.string.wadb_pair_connected_status)
                        : getString(R.string.wadb_pair_paired_status, WirelessAdb.status(this));
            } catch (AdbPairing.WrongCode e) {
                said = getString(R.string.wadb_pair_wrong_code_status);
            } catch (IOException e) {
                AppLog.note(this, "wireless adb: pairing failed: " + e);
                said = getString(R.string.wadb_pair_failed_status, e.getMessage());
            }
            boolean paired = ok;
            String text = said;
            main.post(() -> {
                pairing = false;
                if (paired) {
                    finish(text);
                } else if (!done) {
                    port = -1;      // that dialog is gone; its successor is announced anew
                    portFound = false;
                    show(text, false);
                }
            });
        }, "wadb-pair").start();
    }

    /** Ends the service; @last (or nothing) stays as an ordinary notification. */
    private void finish(String last) {
        done = true;
        state = null;
        portFound = false;
        main.removeCallbacks(giveUp);
        if (mdns != null) {
            mdns.stop();
            mdns = null;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (last != null) {
            getSystemService(NotificationManager.class).notify(ID + 1, notification(last, false, false));
        }
        stopSelfResult(lastStart);
    }

    @Override
    public void onDestroy() {
        state = null;
        portFound = false;
        main.removeCallbacks(giveUp);
        if (mdns != null) {
            mdns.stop();
            mdns = null;
        }
        super.onDestroy();
    }
}
