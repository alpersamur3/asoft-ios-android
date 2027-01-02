package com.asoft.ios;

import android.app.Application;

/**
 * The app's process, before any of its screens or services: where the app notices how its process before ended
 * and catches its own crashes (AppExit), whichever part of it Android starts first (a screen, the setup's
 * service, adb's intents in a debug build).
 */
public class AsoftApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // Plain-Java model classes read strings.xml through Texts so English text lives only in strings.xml.
        Texts.use(new Texts.Source() {
            @Override
            public String string(int id, Object... args) {
                return args.length == 0 ? getString(id) : getString(id, args);
            }

            @Override
            public String plural(int id, int quantity, Object... args) {
                return args.length == 0 ? getResources().getQuantityString(id, quantity)
                        : getResources().getQuantityString(id, quantity, args);
            }
        });
        // the GPU check runs in a process of its own (GpuCheckService): a driver that crashes takes only that one,
        // and its check says so itself
        if (getPackageName().equals(Application.getProcessName())) {
            AppExit.onStart(this);
            // the ports read from GitHub the last time, before any screen asks which phones the rooted mode is offered on
            PortBundleStore.load(this);
            // off the main thread: a phone whose counter register reads 0 measures it, which sleeps 0.3 s
            new Thread(() -> CounterFreq.logOnce(this), "counter").start();
        }
    }
}
