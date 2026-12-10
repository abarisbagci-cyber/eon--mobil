package com.ebra.eonmobil;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.MutableContextWrapper;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * Telsiz: portalın telsiz sayfası, uygulama sayfalarından bağımsız ayrı bir WebView'de yaşar.
 * Telsiz açıkken ön plan servisi (kalıcı bildirim) çalışır; sayfa değişse, uygulama arka plana
 * geçse ya da ekran kapansa da telsiz dinlemeye devam eder. Yalnızca "Telsizden çık" ya da
 * portaldan çıkış ile kapanır.
 */
public class TelsizService extends Service {
    static final String EYLEM_BASLA = "com.ebra.eonmobil.TELSIZ_BASLA";
    static final String EYLEM_CIK = "com.ebra.eonmobil.TELSIZ_CIK";
    static final String EYLEM_GUNCELLE = "com.ebra.eonmobil.TELSIZ_GUNCELLE";
    static final String EK_AD = "ad";
    private static final String KANAL_SUREKLI = "telsiz_surekli";
    private static final String KANAL_MESAJ = "telsiz_mesaj";
    private static final int BILDIRIM_SUREKLI = 41;
    private static final int BILDIRIM_MESAJ = 42;

    interface Dinleyici {
        /** Telsiz sayfası başka bir portal sayfasına gitmek istedi: telsiz gizlenir, sayfa ana ekranda açılır. */
        void portalaGit(String url);
        void telsizDurumu(boolean acik);
    }

    @SuppressLint("StaticFieldLeak")
    private static WebView gorunum;
    private static MutableContextWrapper sarmal;
    private static Dinleyici dinleyici;
    private static volatile boolean acik = false;      // telsiz motoru açık mı (ön plan servisi çalışıyor mu)
    private static volatile boolean arkada = true;     // telsiz ekranı kullanıcıya görünmüyor mu
    private static final Handler ana = new Handler(Looper.getMainLooper());

    private PowerManager.WakeLock uyanik;
    private WifiManager.WifiLock wifi;
    private String kanalAd = "Telsiz";
    private final Runnable tik = new Runnable() {
        @Override public void run() {
            if (gorunum != null) gorunum.evaluateJavascript("window.__tlzTik&&window.__tlzTik()", null);
            ana.postDelayed(this, 1000);
        }
    };

    // ── WebView yaşam döngüsü (statik: servis çalışmasa da sayfa hazır tutulabilir) ─────────────

    static boolean acikMi() { return acik; }
    static boolean hazirMi() { return gorunum != null; }
    /** Bas-konuş: yandaki ses açma tuşu basılı tutulunca (MainActivity) — telsiz sayfasının kancalarını çağırır. */
    static void ptt(boolean bas) {
        if (gorunum != null) gorunum.evaluateJavascript(bas ? "window.__tlzPttBas&&window.__tlzPttBas()" : "window.__tlzPttBirak&&window.__tlzPttBirak()", null);
    }
    static void dinleyiciAyarla(Dinleyici d) { dinleyici = d; }

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    static WebView hazirla(Context c, boolean ac) {
        final Context uyg = c.getApplicationContext();
        if (gorunum == null) {
            sarmal = new MutableContextWrapper(uyg);
            WebView w = new WebView(sarmal);
            Web.ayarla(w);
            w.setBackgroundColor(0xFF0B1F3A);
            w.addJavascriptInterface(new Kopru(uyg), "EbraTelsizApp");
            w.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    Uri u = r.getUrl();
                    if (!r.isForMainFrame()) return false;
                    if (Web.sayfaMi(u, Web.TELSIZ_SAYFA)) return false;
                    if (dinleyici != null) dinleyici.portalaGit(u.toString());
                    return true;
                }
                @Override public void onPageFinished(WebView v, String url) {
                    if (v != gorunum) return;
                    v.evaluateJavascript("window.__tlzArka=" + (arkada ? "true" : "false") + ";", null);
                    // oturum düşmüşse telsiz sayfası giriş sayfasına yönlenir: telsiz kapanır, giriş ana ekranda yapılır
                    Uri u = Uri.parse(url);
                    if (!Web.sayfaMi(u, Web.TELSIZ_SAYFA)) {
                        if (dinleyici != null) dinleyici.portalaGit(Web.portalMi(u) ? url : Web.KOK);
                        yokEt(uyg);
                    }
                }
            });
            w.setWebChromeClient(new WebChromeClient() {
                @Override public void onPermissionRequest(final PermissionRequest istek) {
                    boolean mik = uyg.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
                    java.util.ArrayList<String> ver = new java.util.ArrayList<>();
                    for (String k : istek.getResources()) if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(k) && mik) ver.add(k);
                    if (ver.isEmpty()) istek.deny(); else istek.grant(ver.toArray(new String[0]));
                }
            });
            gorunum = w;
            w.loadUrl(Web.KOK + Web.TELSIZ_SAYFA + (ac ? "?ac=1" : ""));
        } else if (ac && !acik) {
            gorunum.evaluateJavascript("window.__tlzAc&&window.__tlzAc()", null);
        }
        return gorunum;
    }

    /** Telsiz ekranının bağlamı: görünürken etkinlik, gizliyken uygulama. */
    static void baglam(Context c) { if (sarmal != null) sarmal.setBaseContext(c); }

    static void arkaAyarla(boolean a) {
        arkada = a;
        if (gorunum != null) gorunum.evaluateJavascript("window.__tlzArka=" + (a ? "true" : "false") + ";", null);
    }

    /** Telsizden çık: motoru kapatır (çevrimdışı bildirir), servisi durdurur. */
    static void cik(Context c) {
        if (gorunum != null) gorunum.evaluateJavascript("window.__tlzKapat&&window.__tlzKapat()", null);
        c.getApplicationContext().stopService(new Intent(c.getApplicationContext(), TelsizService.class));
        acik = false;
        if (dinleyici != null) dinleyici.telsizDurumu(false);
    }

    /** Portaldan çıkış: telsiz tamamen kapatılır ve sayfası atılır. */
    static void yokEt(final Context c) {
        cik(c);
        final WebView w = gorunum;
        gorunum = null;
        if (w == null) return;
        ana.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    if (w.getParent() instanceof ViewGroup) ((ViewGroup) w.getParent()).removeView(w);
                    w.stopLoading(); w.loadUrl("about:blank"); w.destroy();
                } catch (Throwable ignored) {}
            }
        }, 700);
    }

    /** telsiz_engine.js köprüsü (window.EbraTelsizApp). */
    static final class Kopru {
        private final Context uyg;
        Kopru(Context c) { uyg = c; }

        @JavascriptInterface public boolean uygulama() { return true; }

        @JavascriptInterface public void basla(final String ad) {
            ana.post(new Runnable() { @Override public void run() {
                acik = true;
                Intent i = new Intent(uyg, TelsizService.class).setAction(EYLEM_BASLA).putExtra(EK_AD, ad);
                try {
                    if (Build.VERSION.SDK_INT >= 26) uyg.startForegroundService(i); else uyg.startService(i);
                } catch (Throwable ignored) {}
                if (dinleyici != null) dinleyici.telsizDurumu(true);
            } });
        }

        @JavascriptInterface public void durdur() {
            ana.post(new Runnable() { @Override public void run() {
                acik = false;
                uyg.stopService(new Intent(uyg, TelsizService.class));
                if (dinleyici != null) dinleyici.telsizDurumu(false);
            } });
        }

        @JavascriptInterface public void guncelle(final String ad) {
            ana.post(new Runnable() { @Override public void run() {
                if (!acik) return;
                try { uyg.startService(new Intent(uyg, TelsizService.class).setAction(EYLEM_GUNCELLE).putExtra(EK_AD, ad)); } catch (Throwable ignored) {}
            } });
        }

        @JavascriptInterface public void bildirim(final String baslik, final String metin, final boolean acil) {
            ana.post(new Runnable() { @Override public void run() { mesajBildir(uyg, baslik, metin); } });
        }
    }

    // ── Servis ────────────────────────────────────────────────────────────────────────────────

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        kanallar(this);
    }

    @Override public int onStartCommand(Intent i, int bayrak, int kimlik) {
        String e = i != null ? i.getAction() : null;
        if (EYLEM_CIK.equals(e)) {
            if (gorunum != null) gorunum.evaluateJavascript("window.__tlzKapat&&window.__tlzKapat()", null);
            acik = false;
            SesTusu.bitir();
            if (dinleyici != null) dinleyici.telsizDurumu(false);
            stopForegroundUyumlu();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (i != null && i.getStringExtra(EK_AD) != null) kanalAd = i.getStringExtra(EK_AD);
        if (EYLEM_GUNCELLE.equals(e)) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && acik) nm.notify(BILDIRIM_SUREKLI, surekliBildirim());
            return START_NOT_STICKY;
        }
        onPlan();
        kilitAl();
        SesTusu.baslat(this);   // ekran kapalıyken ses açma tuşuyla bas-konuş
        ana.removeCallbacks(tik);
        ana.postDelayed(tik, 1000);
        return START_NOT_STICKY;
    }

    private void onPlan() {
        Notification n = surekliBildirim();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                boolean mik = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
                int tur = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK | (mik ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0);
                startForeground(BILDIRIM_SUREKLI, n, tur);
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(BILDIRIM_SUREKLI, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(BILDIRIM_SUREKLI, n);
            }
        } catch (Throwable t) {
            // mikrofon türüyle başlatılamadıysa (uygulama arka plandayken) yalnızca dinleme türüyle dene
            try {
                if (Build.VERSION.SDK_INT >= 29) startForeground(BILDIRIM_SUREKLI, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                else startForeground(BILDIRIM_SUREKLI, n);
            } catch (Throwable ignored) {}
        }
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundUyumlu() {
        try { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true); } catch (Throwable ignored) {}
    }

    @SuppressLint("WakelockTimeout")
    private void kilitAl() {
        try {
            if (uyanik == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) { uyanik = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eon:telsiz"); uyanik.setReferenceCounted(false); }
            }
            if (uyanik != null && !uyanik.isHeld()) uyanik.acquire();
            if (wifi == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) { wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "eon:telsiz"); wifi.setReferenceCounted(false); }
            }
            if (wifi != null && !wifi.isHeld()) wifi.acquire();
        } catch (Throwable ignored) {}
    }

    @Override public void onDestroy() {
        SesTusu.bitir();
        ana.removeCallbacks(tik);
        try { if (uyanik != null && uyanik.isHeld()) uyanik.release(); } catch (Throwable ignored) {}
        try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (Throwable ignored) {}
        stopForegroundUyumlu();
        super.onDestroy();
    }

    // ── Bildirimler ───────────────────────────────────────────────────────────────────────────

    private static void kanallar(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel s = new NotificationChannel(KANAL_SUREKLI, "Telsiz açık", NotificationManager.IMPORTANCE_LOW);
        s.setDescription("Telsiz açıkken görünen kalıcı bildirim");
        s.setShowBadge(false);
        nm.createNotificationChannel(s);
        NotificationChannel m = new NotificationChannel(KANAL_MESAJ, "Telsiz mesajları", NotificationManager.IMPORTANCE_HIGH);
        m.setDescription("Uygulama arka plandayken gelen telsiz mesajları ve acil anonslar");
        nm.createNotificationChannel(m);
    }

    private static PendingIntent uygulamaAc(Context c) {
        Intent i = new Intent(c, MainActivity.class).putExtra(MainActivity.EK_TELSIZ, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @SuppressWarnings("deprecation")
    private Notification surekliBildirim() {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, KANAL_SUREKLI) : new Notification.Builder(this);
        PendingIntent cik = PendingIntent.getService(this, 2, new Intent(this, TelsizService.class).setAction(EYLEM_CIK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(R.drawable.ic_telsiz)
                .setContentTitle("EON Telsiz açık")
                .setContentText(kanalAd + " · dinleniyor")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setColor(0xFFE8A800)
                .setContentIntent(uygulamaAc(this))
                .addAction(new Notification.Action.Builder(null, "Telsizden çık", cik).build());
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    @SuppressWarnings("deprecation")
    private static void mesajBildir(Context c, String baslik, String metin) {
        try {
            kanallar(c);
            NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, KANAL_MESAJ) : new Notification.Builder(c);
            b.setSmallIcon(R.drawable.ic_telsiz)
                    .setContentTitle(baslik == null || baslik.isEmpty() ? "EON Telsiz" : baslik)
                    .setContentText(metin == null ? "" : metin)
                    .setAutoCancel(true)
                    .setColor(0xFFE8A800)
                    .setContentIntent(uygulamaAc(c));
            if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
            nm.notify(BILDIRIM_MESAJ, b.build());
        } catch (Throwable ignored) {}
    }
}
