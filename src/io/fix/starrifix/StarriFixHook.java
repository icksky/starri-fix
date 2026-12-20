package io.fix.starrifix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.util.Log;

import java.io.File;

import dalvik.system.DexClassLoader;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class StarriFixHook implements IXposedHookLoadPackage {
    private static final String TAG = "StarriFix";
    private static final String TARGET_PKG = "team.nex.starri";
    // Context.RECEIVER_NOT_EXPORTED = 0x4 (API 33+)
    private static final int RECEIVER_NOT_EXPORTED = 4;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        Log.i(TAG, "Loaded in " + lpparam.packageName + " (process=" + lpparam.processName + ", sdk=" + Build.VERSION.SDK_INT + ")");
        XposedBridge.log(TAG + ": Loaded in " + lpparam.packageName);

        hookFirebaseWritableJar();
        hookBrazeRegisterReceiver(lpparam.classLoader);
    }

    /**
     * Fix #1: Firebase C++ SDK 10.1.1 (libFirebaseCppApp-10_1_1.so) extracts embedded
     * .jar files into app cache with writable permissions (0600) and passes them to
     * DexClassLoader without calling File.setReadOnly().
     * On Android 14+ with targetSdk >= 34, DexClassLoader throws SecurityException
     * and returns null, causing SIGABRT in firebase::util::FindClassInFiles.
     */
    private void hookFirebaseWritableJar() {
        try {
            XposedHelpers.findAndHookConstructor(
                    DexClassLoader.class,
                    String.class,
                    String.class,
                    String.class,
                    ClassLoader.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String dexPath = (String) param.args[0];
                            if (dexPath == null || dexPath.isEmpty()) {
                                return;
                            }
                            String[] paths = dexPath.split(File.pathSeparator);
                            for (String p : paths) {
                                if (p == null || p.isEmpty()) continue;
                                File f = new File(p);
                                if (f.exists() && f.canWrite()) {
                                    boolean ok = f.setReadOnly();
                                    Log.i(TAG, "Fix#1 setReadOnly(" + p + ") -> " + ok);
                                    XposedBridge.log(TAG + ": Fix#1 setReadOnly(" + p + ") -> " + ok);
                                }
                            }
                        }
                    }
            );
            Log.i(TAG, "Hooked DexClassLoader.<init>");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to hook DexClassLoader.<init>", t);
            XposedBridge.log(t);
        }
    }

    /**
     * Fix #2: Braze SDK v15.0.0 (bo.app.m1.<init>) registers custom broadcast
     * "team.nex.starri.intent.BRAZE_SESSION_SHOULD_SEAL" via 2-arg registerReceiver()
     * without RECEIVER_EXPORTED / RECEIVER_NOT_EXPORTED flag.
     * On Android 14+ with targetSdk >= 34, this throws SecurityException during Braze
     * init, leaving BrazeUser null and causing NullReferenceException in PerformLogin.
     */
    private void hookBrazeRegisterReceiver(ClassLoader classLoader) {
        if (Build.VERSION.SDK_INT < 34) {
            return;
        }
        try {
            Class<?> contextImplClass = XposedHelpers.findClass("android.app.ContextImpl", classLoader);

            // 2-arg overload: registerReceiver(BroadcastReceiver, IntentFilter)
            XposedHelpers.findAndHookMethod(
                    contextImplClass,
                    "registerReceiver",
                    BroadcastReceiver.class,
                    IntentFilter.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
                            BroadcastReceiver receiver = (BroadcastReceiver) param.args[0];
                            IntentFilter filter = (IntentFilter) param.args[1];
                            if (receiver != null && needsReceiverFlag(filter)) {
                                String action = filter.countActions() > 0 ? filter.getAction(0) : "<none>";
                                Log.i(TAG, "Fix#2 registerReceiver(2-arg) -> RECEIVER_NOT_EXPORTED for " + action);
                                XposedBridge.log(TAG + ": Fix#2 registerReceiver(2-arg) -> RECEIVER_NOT_EXPORTED for " + action);
                                return XposedHelpers.callMethod(
                                        param.thisObject,
                                        "registerReceiver",
                                        new Class<?>[]{BroadcastReceiver.class, IntentFilter.class, int.class},
                                        receiver, filter, RECEIVER_NOT_EXPORTED
                                );
                            }
                            return XposedBridge.invokeOriginalMethod(param.method, param.thisObject, param.args);
                        }
                    }
            );

            // 4-arg overload: registerReceiver(BroadcastReceiver, IntentFilter, String, Handler)
            XposedHelpers.findAndHookMethod(
                    contextImplClass,
                    "registerReceiver",
                    BroadcastReceiver.class,
                    IntentFilter.class,
                    String.class,
                    Handler.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
                            BroadcastReceiver receiver = (BroadcastReceiver) param.args[0];
                            IntentFilter filter = (IntentFilter) param.args[1];
                            String permission = (String) param.args[2];
                            Handler scheduler = (Handler) param.args[3];
                            if (receiver != null && needsReceiverFlag(filter)) {
                                String action = filter.countActions() > 0 ? filter.getAction(0) : "<none>";
                                Log.i(TAG, "Fix#2 registerReceiver(4-arg) -> RECEIVER_NOT_EXPORTED for " + action);
                                XposedBridge.log(TAG + ": Fix#2 registerReceiver(4-arg) -> RECEIVER_NOT_EXPORTED for " + action);
                                return XposedHelpers.callMethod(
                                        param.thisObject,
                                        "registerReceiver",
                                        new Class<?>[]{BroadcastReceiver.class, IntentFilter.class, String.class, Handler.class, int.class},
                                        receiver, filter, permission, scheduler, RECEIVER_NOT_EXPORTED
                                );
                            }
                            return XposedBridge.invokeOriginalMethod(param.method, param.thisObject, param.args);
                        }
                    }
            );

            Log.i(TAG, "Hooked ContextImpl.registerReceiver");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to hook ContextImpl.registerReceiver", t);
            XposedBridge.log(t);
        }
    }

    private static boolean needsReceiverFlag(IntentFilter filter) {
        if (filter == null) return false;
        int count = filter.countActions();
        if (count == 0) return false;
        for (int i = 0; i < count; i++) {
            String action = filter.getAction(i);
            if (action != null && !action.startsWith("android.")) {
                return true;
            }
        }
        return false;
    }
}
