package com.ysplayer.parser;

import android.net.SSLCertificateSocketFactory;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import com.ysplayer.App;
import com.ysplayer.BuildConfig;
import com.ysplayer.LogUtil;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Scriptable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 安卓平台实现 —— 进程启动早期通过 {@link Platforms#set(Platform)} 注入，
 * 屏蔽 android.* 与 Rhino 差异。兼容安卓 5（API 21）。
 */
public final class AndroidPlatform implements Platform {

    private static final String TAG = "YSPlayer";

    /** 解析器持久化状态的 SharedPreferences 名。 */
    private static final String PREFS_NAME = "ysplayer_parser_state";

    @Override
    public String readPersistedText(String key) {
        if (key == null) return null;
        try {
            App app = App.getInstance();
            if (app == null) return null;
            return app.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE).getString(key, null);
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void writePersistedText(String key, String text) {
        if (key == null) return;
        try {
            App app = App.getInstance();
            if (app == null) return;
            app.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    .edit().putString(key, text).apply();
        } catch (Throwable ignored) {
            // 落盘失败不影响主流程
        }
    }

    @Override
    public void log(int priority, String tag, String message, Throwable t) {
        // 双保险：正式版（LOG_ENABLED=false 且无 .force_log 标记）任何直接调用都不得写 logcat。
        if (!LogUtil.isEnabled()) return;
        String line = message != null ? message : "";
        if (t != null) {
            line += "\n" + Log.getStackTraceString(t);
        }
        switch (priority) {
            case LOG_DEBUG:
                Log.d(tag, line);
                break;
            case LOG_INFO:
                Log.i(tag, line);
                break;
            case LOG_WARN:
                Log.w(tag, line);
                break;
            case LOG_ERROR:
                Log.e(tag, line);
                break;
            default:
                Log.v(tag, line);
                break;
        }
    }

    @Override
    public boolean logEnabled() {
        return BuildConfig.LOG_ENABLED;
    }

    @Override
    public String logDirectory() {
        return "/sdcard/YSPlayerLogs";
    }

    @Override
    public int pid() {
        return Process.myPid();
    }

    @Override
    public String deviceModel() {
        return Build.MODEL;
    }

    @Override
    public String deviceBrand() {
        return Build.BRAND;
    }

    @Override
    public String deviceManufacturer() {
        return Build.MANUFACTURER;
    }

    @Override
    public int sdkInt() {
        return Build.VERSION.SDK_INT;
    }

    @Override
    public SSLSocketFactory sslSocketFactory() {
        return SSLCertificateSocketFactory.getDefault(15000, null);
    }

    @Override
    public void setSni(SSLSocket socket, String host) {
        if (socket == null || host == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                SSLParameters params = socket.getSSLParameters();
                List<SNIServerName> names = new ArrayList<>();
                names.add(new SNIHostName(host));
                params.setServerNames(names);
                socket.setSSLParameters(params);
            } else {
                try {
                    Method m = socket.getClass().getMethod("setHostname", String.class);
                    m.invoke(socket, host);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public String evalJsFunction(String jsCode, String fnName, String[] args) {
        if (jsCode == null || fnName == null) return null;
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Scriptable scope = cx.initStandardObjects();
            cx.evaluateString(scope, jsCode, "<js-engine>", 1, null);
            Object fnObj = scope.get(fnName, scope);
            if (!(fnObj instanceof Function)) {
                log(LOG_ERROR, TAG, "JsEngine: function not found: " + fnName, null);
                return null;
            }
            Function fn = (Function) fnObj;
            Object result = fn.call(cx, scope, scope, args == null ? new Object[0] : args);
            return result == null ? null : Context.toString(result);
        } catch (Throwable t) {
            log(LOG_ERROR, TAG, "JsEngine: call failed", t);
            return null;
        } finally {
            Context.exit();
        }
    }
}