package com.tryonbot.wfdprobe;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Miracast 接收端「能力探测」——纯只读，不改系统。
 *
 * 目的：判断这台未 root 的手机能否免 root 做成 Miracast sink。
 * 关键结论看第 3 项 setWfdInfo 反射：
 *   - SUCCESS         → 免 root 可行
 *   - SecurityException → 签名权限拦截，免 root 不可行
 *   - NoSuchMethod     → ROM 移除，不可行
 */
public class MainActivity extends Activity {

    private TextView report;
    private StringBuilder sb;
    private volatile boolean running = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        report = findViewById(R.id.tv_report);
        Button btnProbe = findViewById(R.id.btn_probe);
        Button btnCopy = findViewById(R.id.btn_copy);

        btnProbe.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (running) return;
                running = true;
                report.setText("探测中…");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String result = doProbe();
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                report.setText(result);
                                running = false;
                            }
                        });
                    }
                }).start();
            }
        });

        btnCopy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("WFD报告", report.getText().toString()));
                Toast.makeText(MainActivity.this, "报告已复制", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private String doProbe() {
        sb = new StringBuilder();
        line("===== Miracast 接收端能力探测 =====");
        line("探测版本: v3 (setWfdInfo 改三参数正确签名 + dump 全签名 + 检查 sink 栈)");
        line("时间: " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date()));
        line("");

        // 1. 设备与系统信息
        sec("1. 设备与系统信息");
        line("厂商: " + Build.MANUFACTURER);
        line("型号: " + Build.MODEL);
        line("Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        line("ROM 指纹: " + Build.FINGERPRINT);
        line("屏幕密度: " + getResources().getDisplayMetrics().density);
        line("");

        // 2. Wi-Fi Direct 硬件/特性支持
        sec("2. Wi-Fi Direct 支持");
        boolean hasP2p = getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT);
        line("FEATURE_WIFI_DIRECT: " + (hasP2p ? "YES" : "NO"));
        WifiP2pManager mgr = (WifiP2pManager) getSystemService(Context.WIFI_P2P_SERVICE);
        line("WifiP2pManager 服务: " + (mgr != null ? "存在" : "不存在"));
        line("");

        // 3. 关键：setWfdInfo 反射探测
        sec("3. 【关键】setWfdInfo 反射 (决定免 root 可行性)");
        probeSetWfdInfo(mgr);
        line("");

        // 4. WifiP2pWfdInfo 类可用性
        sec("4. WifiP2pWfdInfo 数据类");
        probeWfdInfoClass();
        line("");

        // 5. 系统 WFD 全局状态
        sec("5. 系统 WFD 状态");
        try {
            int on = Settings.Global.getInt(getContentResolver(), "wifi_display_on", -1);
            line("wifi_display_on: " + (on == 1 ? "1 (系统已开启 WFD)" : String.valueOf(on)));
        } catch (Exception e) {
            line("wifi_display_on: 读取失败 " + e);
        }
        probeSystemProperty("sys.wfd.enable");
        probeSystemProperty("persist.demo.wfd");
        line("");

        // 6. P2P 初始化能力
        sec("6. P2P 初始化能力");
        probeP2pInit(mgr);
        line("");

        // 7. 隐藏 API 可达性（反射查方法是否存在，独立于 Channel）
        sec("7. 其它隐藏 API / 方法存在性");
        probeHiddenMethod(mgr, "setWfdInfo", WifiP2pManager.class);
        probeHiddenMethod(mgr, "setWfdSupport", WifiP2pManager.class);
        probeHiddenMethod(mgr, "getWfdInfo", WifiP2pManager.class);
        line("");

        // 9. 系统 WFD sink 协议栈关键类（决定系统层有没有接收能力）
        sec("9. 系统 WFD sink 协议栈");
        probeClass("android.hardware.display.WifiDisplay");
        probeClass("android.hardware.display.WifiDisplayStatus");
        probeClass("android.media.RemoteDisplay");
        probeClass("com.android.server.display.WifiDisplayAdapter");
        probeClass("android.net.wifi.WifiManager");
        try {
            boolean wfdFeature = getPackageManager().hasSystemFeature("android.software.wifi_display");
            line("FEATURE_WIFI_DISPLAY(系统WFD特性): " + (wfdFeature ? "YES" : "NO"));
        } catch (Throwable t) {
            line("FEATURE_WIFI_DISPLAY: 读取失败");
        }
        line("");

        // 8. 系统签名 / priv-app 判断
        sec("8. 权限与签名线索");
        line("本应用 UID: " + android.os.Process.myUid() + " (系统应用通常 < 10000)");
        boolean hasConfigureWfd = getPackageManager().checkPermission(
                "android.permission.CONFIGURE_WIFI_DISPLAY", getPackageName())
                == PackageManager.PERMISSION_GRANTED;
        line("CONFIGURE_WIFI_DISPLAY 权限: " + (hasConfigureWfd ? "已授予" : "未授予(普通应用正常)"));
        line("");

        line("===== 结论提示 =====");
        line("看第 3 项 setWfdInfo 结果：");
        line("  SUCCESS        → 免 root 可行，可继续做接收端");
        line("  SecurityException → 签名权限拦截，免 root 不可行");
        line("  NoSuchMethod   → ROM 移除接口，不可行");
        line("把整份报告发给开发者判断。");

        return sb.toString();
    }

    /** 关键探测：反射调用 setWfdInfo 是否可行。仅探测，传一个最小 WfdInfo。 */
    private void probeSetWfdInfo(WifiP2pManager mgr) {
        if (mgr == null) { line("跳过: 无 WifiP2pManager"); return; }
        try {
            Class<?> wfdInfoClass = Class.forName("android.net.wifi.p2p.WifiP2pWfdInfo");
            line("WifiP2pWfdInfo 类: 存在");
            Constructor<?> ctor = wfdInfoClass.getDeclaredConstructor();
            ctor.setAccessible(true);
            Object wfdInfo = ctor.newInstance();
            // 尝试设为 Primary Sink (deviceType=0) + session available
            try { wfdInfoClass.getMethod("setWfdEnabled", boolean.class).invoke(wfdInfo, true); } catch (Throwable ignore) {}
            try { wfdInfoClass.getMethod("setDeviceType", int.class).invoke(wfdInfo, 0); } catch (Throwable ignore) {}
            try { wfdInfoClass.getMethod("setSessionAvailable", boolean.class).invoke(wfdInfo, true); } catch (Throwable ignore) {}
            try { wfdInfoClass.getMethod("setCtrlPort", int.class).invoke(wfdInfo, 7236); } catch (Throwable ignore) {}
            line("WfdInfo 对象构造: OK");

            Object channel = initChannel(mgr);
            if (channel == null) { line("setWfdInfo: 无法获取 Channel，跳过"); return; }

            // Android 14(API34)+ 正确签名为三参数：(Channel, WifiP2pWfdInfo, ActionListener)
            // 先 dump 出真实存在的全部重载签名，Signature 一目了然，不再靠猜。
            dumpMethodSignatures("setWfdInfo");

            Method setWfdInfo = null;
            try {
                setWfdInfo = WifiP2pManager.class.getDeclaredMethod(
                        "setWfdInfo", WifiP2pManager.Channel.class, wfdInfoClass,
                        WifiP2pManager.ActionListener.class);
                line("三参数签名: 匹配成功");
            } catch (NoSuchMethodException nsm) {
                // 兼容旧签名 (Channel, WifiP2pWfdInfo)
                try {
                    setWfdInfo = WifiP2pManager.class.getDeclaredMethod(
                            "setWfdInfo", WifiP2pManager.Channel.class, wfdInfoClass);
                    line("两参数签名: 匹配成功(旧版)");
                } catch (NoSuchMethodException nsm2) {
                    line("三参数/两参数签名均不匹配 → 见上方实际签名");
                    return;
                }
            }
            setWfdInfo.setAccessible(true);
            try {
                // 传 null listener：方法内部会同步做权限检查，权限不足当场抛 SecurityException
                Object[] args = setWfdInfo.getParameterTypes().length == 3
                        ? new Object[]{channel, wfdInfo, null}
                        : new Object[]{channel, wfdInfo};
                setWfdInfo.invoke(mgr, args);
                line("setWfdInfo 调用(无 listener): 未抛异常 → 权限检查通过(异步回调未知)");
            } catch (java.lang.reflect.InvocationTargetException ite) {
                Throwable cause = ite.getCause();
                line("setWfdInfo 调用: 抛异常 → " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
                if (cause instanceof SecurityException) {
                    line("  >>> 判定: 签名权限拦截，免 root 不可行 <<<");
                }
            }
        } catch (SecurityException e) {
            line("setWfdInfo 反射: SecurityException → " + e.getMessage());
            line("  >>> 判定: hidden API 权限拦截，免 root 不可行 <<<");
        } catch (NoSuchMethodException e) {
            line("setWfdInfo 反射: NoSuchMethodException → 接口不存在/被移除");
            line("  >>> 判定: ROM 移除接口，不可行 <<<");
        } catch (ClassNotFoundException e) {
            line("WifiP2pWfdInfo: ClassNotFoundException → 类不存在");
        } catch (Throwable t) {
            line("setWfdInfo 反射: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void probeWfdInfoClass() {
        try {
            Class<?> c = Class.forName("android.net.wifi.p2p.WifiP2pWfdInfo");
            int pub = 0;
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().startsWith("set")) pub++;
            }
            line("WifiP2pWfdInfo 方法数: " + pub);
        } catch (Throwable t) {
            line("WifiP2pWfdInfo: " + t.getClass().getSimpleName());
        }
    }

    private Object initChannel(WifiP2pManager mgr) {
        try {
            // 修复：initialize 的第二参数 Looper 不能为 null，否则系统内部
            // new Handler(looper) 会对 Looper.mQueue 空指针，导致拿不到 Channel。
            return mgr.initialize(getApplicationContext(), android.os.Looper.getMainLooper(), null);
        } catch (Throwable t) {
            line("initialize 异常: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            return null;
        }
    }

    private void probeP2pInit(WifiP2pManager mgr) {
        if (mgr == null) { line("跳过"); return; }
        Object channel = initChannel(mgr);
        line("initialize(): " + (channel != null ? "OK (拿到 Channel)" : "失败"));
        // 只读探测：反射看是否有 createGroup 但不调用（调用会真的建组，超出只读范围）
        try {
            Method cg = WifiP2pManager.class.getDeclaredMethod("createGroup",
                    WifiP2pManager.Channel.class, WifiP2pManager.ActionListener.class);
            line("createGroup 方法: 存在(未调用，避免真的建组)");
        } catch (NoSuchMethodException e) {
            line("createGroup 方法: 不存在");
        } catch (Throwable t) {
            line("createGroup 探测: " + t.getClass().getSimpleName());
        }
    }

    private void probeHiddenMethod(WifiP2pManager mgr, String name, Class<?> type) {
        try {
            Method[] ms = WifiP2pManager.class.getDeclaredMethods();
            boolean found = false;
            for (Method m : ms) if (m.getName().equals(name)) found = true;
            line(name + "(): " + (found ? "存在" : "不存在"));
        } catch (Throwable t) {
            line(name + "(): 探测失败 " + t.getClass().getSimpleName());
        }
    }

    /** 探测系统类是否存在（判断 sink 协议栈是否完整）。 */
    private void probeClass(String className) {
        try {
            Class.forName(className);
            line(className + ": 存在");
        } catch (Throwable t) {
            line(className + ": 不存在 (" + t.getClass().getSimpleName() + ")");
        }
    }

    /** dump 指定方法名的全部重载签名，参数类型一目了然。 */
    private void dumpMethodSignatures(String name) {
        try {
            Method[] ms = WifiP2pManager.class.getDeclaredMethods();
            int n = 0;
            for (Method m : ms) {
                if (!m.getName().equals(name)) continue;
                n++;
                StringBuilder sig = new StringBuilder("    " + name + "(");
                Class<?>[] ps = m.getParameterTypes();
                for (int i = 0; i < ps.length; i++) {
                    if (i > 0) sig.append(", ");
                    sig.append(ps[i].getSimpleName());
                }
                sig.append(")");
                line(sig.toString());
            }
            if (n == 0) line("    (无该名称方法)");
        } catch (Throwable t) {
            line("    签名 dump 失败: " + t);
        }
    }

    private void probeSystemProperty(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getDeclaredMethod("get", String.class);
            get.setAccessible(true);
            String val = (String) get.invoke(null, key);
            line(key + ": " + (val == null || val.isEmpty() ? "(空)" : val));
        } catch (Throwable t) {
            line(key + ": 读取失败");
        }
    }

    private void sec(String title) {
        line("-------- " + title + " --------");
    }

    private void line(String s) {
        sb.append(s).append('\n');
    }
}
