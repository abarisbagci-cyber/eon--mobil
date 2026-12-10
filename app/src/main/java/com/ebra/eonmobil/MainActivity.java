package com.ebra.eonmobil;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.TypedValue;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/** EON: portal tam ekran WebView'de; telsiz ayrı, kalıcı bir katmanda (TelsizService). */
public class MainActivity extends Activity implements TelsizService.Dinleyici {
    static final String EK_TELSIZ = "telsiz";
    static final String EYLEM_GUVENLIK = "com.ebra.eonmobil.GUVENLIK";   // kısayol: Güvenlik kontrol noktası
    private static final int IST_IZIN_WEB = 11, IST_IZIN_KONUM = 12, IST_IZIN_TELSIZ = 13, IST_DOSYA = 21;

    private WebView web;
    private LinearLayout telsizKatman;
    private FrameLayout telsizYuva;
    private boolean onde = false;

    private PermissionRequest bekleyenWeb;
    private String bekleyenKonumKaynak;
    private GeolocationPermissions.Callback bekleyenKonum;
    private ValueCallback<Uri[]> dosyaGeri;
    private Uri kameraUri;
    private boolean telsizAcBekliyor;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout kok = new FrameLayout(this);
        kok.setFitsSystemWindows(true);
        kok.setBackgroundColor(Color.WHITE);

        web = new WebView(this);
        Web.ayarla(web);
        web.addJavascriptInterface(new Kopru(), "EonApp");
        web.setWebViewClient(new Istemci());
        web.setWebChromeClient(new Krom());
        web.setDownloadListener(new Indirici());
        kok.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Telsiz katmanı: üstte ince çubuk + telsiz sayfası
        telsizKatman = new LinearLayout(this);
        telsizKatman.setOrientation(LinearLayout.VERTICAL);
        telsizKatman.setBackgroundColor(0xFF0B1F3A);
        telsizKatman.setVisibility(View.GONE);
        LinearLayout cubuk = new LinearLayout(this);
        cubuk.setOrientation(LinearLayout.HORIZONTAL);
        cubuk.setGravity(Gravity.CENTER_VERTICAL);
        cubuk.setBackgroundColor(0xFF0B1F3A);
        int p = dp(12);
        TextView geri = new TextView(this);
        geri.setText("‹  Portala dön");
        geri.setTextColor(0xFFFFD200);
        geri.setTypeface(Typeface.DEFAULT_BOLD);
        geri.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        geri.setPadding(p, dp(9), p, dp(9));
        geri.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { telsizGizle(); } });
        TextView bilgi = new TextView(this);
        bilgi.setText("Telsiz arka planda açık kalır");
        bilgi.setTextColor(0xFF94A3B8);
        bilgi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bilgi.setGravity(Gravity.END);
        bilgi.setPadding(p, 0, p, 0);
        cubuk.addView(geri, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cubuk.addView(bilgi, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        telsizYuva = new FrameLayout(this);
        telsizKatman.addView(cubuk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        telsizKatman.addView(telsizYuva, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        kok.addView(telsizKatman, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(kok);
        TelsizService.dinleyiciAyarla(this);

        if (b != null) web.restoreState(b);
        if (web.getUrl() == null) web.loadUrl(Web.KOK);
        niyet(getIntent());
    }

    private int dp(int d) { return Math.round(d * getResources().getDisplayMetrics().density); }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); niyet(i); }

    private void niyet(Intent i) {
        if (i != null && i.getBooleanExtra(EK_TELSIZ, false)) { i.removeExtra(EK_TELSIZ); telsizGoster(false); }
        if (i != null && EYLEM_GUVENLIK.equals(i.getAction())) {   // Güvenlik kısayolu: doğrudan malzeme giriş / çıkış ekranı
            i.setAction(Intent.ACTION_MAIN);
            telsizGizle();
            web.loadUrl(Web.KOK + Web.GUVENLIK_SAYFA);
        }
    }

    /** Ana ekrana "Güvenlik" kısayolu ekler (Android 8+). Portal: window.EonApp.kisayolEkle() */
    boolean guvenlikKisayolu() {
        if (Build.VERSION.SDK_INT < 26) return false;
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) return false;
        Intent i = new Intent(this, MainActivity.class).setAction(EYLEM_GUVENLIK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        ShortcutInfo k = new ShortcutInfo.Builder(this, "guvenlik_sabit")
                .setShortLabel(getString(R.string.kisayol_guvenlik)).setLongLabel(getString(R.string.kisayol_guvenlik_uzun))
                .setIcon(Icon.createWithResource(this, R.drawable.ic_kisayol_guvenlik)).setIntent(i).build();
        return sm.requestPinShortcut(k, null);
    }

    @Override protected void onStart() { super.onStart(); onde = true; arkaGuncelle(); }
    @Override protected void onResume() { super.onResume(); Guncelleme.kontrol(this, false); }   // uygulama içi güncelleme
    @Override protected void onStop() { pttBirak(); onde = false; arkaGuncelle(); CookieManager.getInstance().flush(); super.onStop(); }
    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); web.saveState(b); }

    @Override protected void onDestroy() {
        TelsizService.dinleyiciAyarla(null);
        telsizYuva.removeAllViews();
        TelsizService.baglam(getApplicationContext());
        TelsizService.arkaAyarla(true);
        if (!TelsizService.acikMi()) { /* telsiz kapalıysa sayfası da bırakılır */ }
        web.destroy();
        super.onDestroy();
    }

    private boolean telsizGorunur() { return telsizKatman.getVisibility() == View.VISIBLE; }
    private void arkaGuncelle() { TelsizService.arkaAyarla(!(onde && telsizGorunur())); }

    // ── Telsiz katmanı ────────────────────────────────────────────────────────────────────────

    /** Telsiz ekranını gösterir; ac=true ise telsizi de açar (sarı tuşa basılı tutma). */
    void telsizGoster(boolean ac) {
        ArrayList<String> eksik = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) eksik.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) eksik.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!eksik.isEmpty()) {
            telsizAcBekliyor = ac;
            requestPermissions(eksik.toArray(new String[0]), IST_IZIN_TELSIZ);
            return;
        }
        telsizGosterIzinli(ac);
    }

    private void telsizGosterIzinli(boolean ac) {
        WebView t = TelsizService.hazirla(this, ac);
        if (t.getParent() != telsizYuva) {
            if (t.getParent() instanceof ViewGroup) ((ViewGroup) t.getParent()).removeView(t);
            telsizYuva.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        TelsizService.baglam(this);
        telsizKatman.setVisibility(View.VISIBLE);
        t.requestFocus();
        arkaGuncelle();
        pilIzni();
        tusOner();
    }

    void telsizGizle() {
        telsizKatman.setVisibility(View.GONE);
        arkaGuncelle();
        web.requestFocus();
    }

    /** Pil kısıtlaması telsizi arka planda durdurabilir: bir kez muafiyet istenir. */
    @SuppressLint("BatteryLife")
    private void pilIzni() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm == null || pm.isIgnoringBatteryOptimizations(getPackageName())) return;
            if (getPreferences(MODE_PRIVATE).getBoolean("pil_soruldu", false)) return;
            getPreferences(MODE_PRIVATE).edit().putBoolean("pil_soruldu", true).apply();
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {}
    }

    @Override public void portalaGit(final String url) {
        runOnUiThread(new Runnable() { @Override public void run() {
            telsizGizle();
            if (url != null && Web.portalMi(Uri.parse(url)) && !Web.sayfaMi(Uri.parse(url), Web.TELSIZ_SAYFA)) web.loadUrl(url);
        } });
    }

    @Override public void telsizDurumu(final boolean acik) {
        runOnUiThread(new Runnable() { @Override public void run() {
            web.evaluateJavascript("window.__eonTelsiz=" + (acik ? "true" : "false") + ";try{document.documentElement.classList.toggle('eon-telsiz-acik'," + (acik ? "true" : "false") + ")}catch(e){}", null);
        } });
    }

    /** Portal sayfalarının çağırdığı köprü (window.EonApp). */
    final class Kopru {
        @JavascriptInterface public boolean uygulama() { return true; }
        @JavascriptInterface public String surum() { return Web.SURUM; }
        @JavascriptInterface public boolean telsizAcik() { return TelsizService.acikMi(); }
        @JavascriptInterface public void telsizAc() { runOnUiThread(new Runnable() { @Override public void run() { MainActivity.this.telsizGoster(true); } }); }
        @JavascriptInterface public void telsizGoster() { runOnUiThread(new Runnable() { @Override public void run() { MainActivity.this.telsizGoster(false); } }); }
        @JavascriptInterface public boolean kisayolEkle() { return MainActivity.this.guvenlikKisayolu(); }
        /** Ekran kapalıyken ses tuşuyla bas-konuş hizmeti (Erişilebilirlik) açık mı */
        /** Elle güncelleme kontrolü (portal: window.EonApp.guncellemeKontrol()) */
        @JavascriptInterface public void guncellemeKontrol() { runOnUiThread(new Runnable() { @Override public void run() { Guncelleme.kontrol(MainActivity.this, true); } }); }
        @JavascriptInterface public boolean tusAcik() { return TusServisi.acikMi(MainActivity.this); }
        /** Erişilebilirlik ayarlarını açar: kullanıcı "EON Telsiz Tuşu"nu açar */
        @JavascriptInterface public void tusAyari() { runOnUiThread(new Runnable() { @Override public void run() { MainActivity.this.tusAyariAc(); } }); }
        /** Uygulama bilgisi (Android 13+: "Kısıtlanmış ayarlara izin ver" buradan) */
        @JavascriptInterface public void uygulamaBilgisi() { runOnUiThread(new Runnable() { @Override public void run() { MainActivity.this.uygulamaBilgisiAc(); } }); }
        @JavascriptInterface public void telsizKapat() { runOnUiThread(new Runnable() { @Override public void run() { TelsizService.cik(MainActivity.this); } }); }
    }

    // ── Gezinme ───────────────────────────────────────────────────────────────────────────────

    final class Istemci extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if (!r.isForMainFrame()) return false;
            if (Web.portalMi(u)) {
                if (Web.sayfaMi(u, Web.TELSIZ_SAYFA)) { telsizGoster("1".equals(u.getQueryParameter("ac"))); return true; }
                if (Web.sayfaMi(u, "logout.php")) TelsizService.yokEt(MainActivity.this);   // sistemden çıkış: telsiz de kapanır
                return false;
            }
            disarida(u);
            return true;
        }
        @Override public void onPageFinished(WebView v, String url) {
            CookieManager.getInstance().flush();
            telsizDurumu(TelsizService.acikMi());
        }
    }

    private void disarida(Uri u) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "Bu bağlantıyı açacak uygulama yok.", Toast.LENGTH_SHORT).show(); }
        catch (Throwable ignored) {}
    }

    // ── Ekran kapalıyken bas-konuş: Erişilebilirlik › EON Telsiz Tuşu ─────────────────────────
    void tusAyariAc() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {   // doğrudan EON Telsiz Tuşu sayfası
                Intent i = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
                i.putExtra(Intent.EXTRA_COMPONENT_NAME, new android.content.ComponentName(this, TusServisi.class).flattenToString());
                startActivity(i); return;
            }
        } catch (Exception ignored) { }
        try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Exception e) { Toast.makeText(this, "Ayarlar açılamadı.", Toast.LENGTH_SHORT).show(); }
    }

    void uygulamaBilgisiAc() {
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
    }

    /** Telsiz ilk açıldığında (ve hizmet kapalıysa) bir kez: ekran kapalıyken ses tuşuyla konuşmayı açmayı önerir */
    private void tusOner() {
        if (TusServisi.acikMi(this)) return;
        android.content.SharedPreferences p = getPreferences(MODE_PRIVATE);
        if (p.getBoolean("tus_soruldu", false)) return;
        p.edit().putBoolean("tus_soruldu", true).apply();
        new android.app.AlertDialog.Builder(this)
            .setTitle("Ses tuşuyla konuşma")
            .setMessage("Telsizde yandaki ses açma tuşunu basılı tutarak konuşabilirsiniz.\n\nEkran kapalıyken de çalışması için bir kez izin verin:\n1) \"Ayarı aç\"a dokunun ve EON Telsiz Tuşu'nu açın.\n2) Gri / kısıtlı görünürse: \"Uygulama bilgisi\" › sağ üstte ⋮ › \"Kısıtlanmış ayarlara izin ver\", sonra 1. adımı tekrarlayın.")
            .setPositiveButton("Ayarı aç", (d, w) -> tusAyariAc())
            .setNeutralButton("Uygulama bilgisi", (d, w) -> uygulamaBilgisiAc())
            .setNegativeButton("Sonra", null)
            .show();
    }

    // ── Bas-konuş: yandaki ses açma tuşu (uygulama açıkken) ─────────────────────────────────
    // Kısa basış sesi açar; basılı tutunca (≥ 0,35 sn) telsizde konuşur, bırakınca konuşma biter.
    // Telsiz kapalıysa ilk uzun basış telsizi açar.
    private static final long PTT_GECIKME = 350;
    private final Handler pttEl = new Handler(Looper.getMainLooper());
    private boolean pttBekliyor = false, pttAktif = false;
    private final Runnable pttBasla = new Runnable() {
        @Override public void run() {
            pttBekliyor = false;
            if (!TelsizService.acikMi() || !TelsizService.hazirMi()) {   // önce telsizi aç
                telsizGoster(true); titre(60);
                Toast.makeText(MainActivity.this, "Telsiz açıldı — konuşmak için ses tuşunu tekrar basılı tutun.", Toast.LENGTH_LONG).show();
                return;
            }
            pttAktif = true;
            TelsizService.ptt(true);
            titre(40);
        }
    };

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_VOLUME_UP) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0 && !pttBekliyor && !pttAktif) { pttBekliyor = true; pttEl.postDelayed(pttBasla, PTT_GECIKME); }
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_UP) {
            if (pttBekliyor) {   // kısa basış: normal ses açma
                pttEl.removeCallbacks(pttBasla); pttBekliyor = false;
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.adjustSuggestedStreamVolume(AudioManager.ADJUST_RAISE, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
            } else if (pttAktif) {
                pttAktif = false;
                TelsizService.ptt(false);
                titre(25);
            }
            return true;
        }
        return true;
    }

    private void pttBirak() {
        pttEl.removeCallbacks(pttBasla); pttBekliyor = false;
        if (pttAktif) { pttAktif = false; TelsizService.ptt(false); }
    }

    private void titre(long ms) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(ms);
        } catch (Exception ignored) { }
    }

    @Override public void onBackPressed() {
        if (telsizGorunur()) { telsizGizle(); return; }
        if (web.canGoBack()) { web.goBack(); return; }
        moveTaskToBack(true);
    }

    // ── Kamera / mikrofon / konum / dosya ─────────────────────────────────────────────────────

    final class Krom extends WebChromeClient {
        @Override public void onPermissionRequest(final PermissionRequest istek) {
            runOnUiThread(new Runnable() { @Override public void run() {
                ArrayList<String> gerek = new ArrayList<>();
                for (String k : istek.getResources()) {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(k) && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) gerek.add(Manifest.permission.CAMERA);
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(k) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) gerek.add(Manifest.permission.RECORD_AUDIO);
                }
                if (gerek.isEmpty()) { webIzinVer(istek); return; }
                if (bekleyenWeb != null) bekleyenWeb.deny();
                bekleyenWeb = istek;
                requestPermissions(gerek.toArray(new String[0]), IST_IZIN_WEB);
            } });
        }

        @Override public void onGeolocationPermissionsShowPrompt(String kaynak, GeolocationPermissions.Callback geri) {
            if (!Web.portalMi(Uri.parse(kaynak))) { geri.invoke(kaynak, false, false); return; }
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) { geri.invoke(kaynak, true, false); return; }
            bekleyenKonumKaynak = kaynak; bekleyenKonum = geri;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, IST_IZIN_KONUM);
        }

        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> geri, FileChooserParams prm) {
            if (dosyaGeri != null) dosyaGeri.onReceiveValue(null);
            dosyaGeri = geri; kameraUri = null;
            try {
                Intent sec = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE);
                String[] tur = prm.getAcceptTypes();
                boolean resim = false; ArrayList<String> mime = new ArrayList<>();
                if (tur != null) for (String t : tur) { if (t == null || t.trim().isEmpty()) continue; String m = t.trim(); if (m.startsWith(".")) continue; mime.add(m); if (m.startsWith("image/")) resim = true; }
                if (mime.isEmpty()) { sec.setType("*/*"); resim = true; }
                else if (mime.size() == 1) sec.setType(mime.get(0));
                else { sec.setType("*/*"); sec.putExtra(Intent.EXTRA_MIME_TYPES, mime.toArray(new String[0])); }
                if (prm.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) sec.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                Intent kutu = Intent.createChooser(sec, "Dosya seç");
                // Fotoğraf çekme seçeneği (Android 10+; kamera izni verilmişse)
                if (resim && Build.VERSION.SDK_INT >= 29 && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Images.Media.DISPLAY_NAME, "EON_" + System.currentTimeMillis() + ".jpg");
                    cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    kameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (kameraUri != null) {
                        Intent cek = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, kameraUri)
                                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        kutu.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{cek});
                    }
                } else if (resim && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, 99);   // bir sonraki seçimde kamera da çıkar
                }
                startActivityForResult(kutu, IST_DOSYA);
                return true;
            } catch (Throwable t) {
                dosyaGeri = null; kameraSil();
                return false;
            }
        }
    }

    private void webIzinVer(PermissionRequest istek) {
        ArrayList<String> ver = new ArrayList<>();
        for (String k : istek.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(k) && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) ver.add(k);
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(k) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ver.add(k);
        }
        try { if (ver.isEmpty()) istek.deny(); else istek.grant(ver.toArray(new String[0])); } catch (Throwable ignored) {}
    }

    @Override public void onRequestPermissionsResult(int kod, String[] izinler, int[] sonuc) {
        super.onRequestPermissionsResult(kod, izinler, sonuc);
        if (kod == IST_IZIN_WEB && bekleyenWeb != null) { PermissionRequest i = bekleyenWeb; bekleyenWeb = null; webIzinVer(i); }
        else if (kod == IST_IZIN_KONUM && bekleyenKonum != null) {
            boolean ok = false; for (int s : sonuc) if (s == PackageManager.PERMISSION_GRANTED) ok = true;
            bekleyenKonum.invoke(bekleyenKonumKaynak, ok, false); bekleyenKonum = null; bekleyenKonumKaynak = null;
        } else if (kod == IST_IZIN_TELSIZ) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                Toast.makeText(this, "Mikrofon izni verilmedi: telsiz yalnızca dinler.", Toast.LENGTH_LONG).show();
            telsizGosterIzinli(telsizAcBekliyor);
        }
    }

    private void kameraSil() {
        try { if (kameraUri != null) getContentResolver().delete(kameraUri, null, null); } catch (Throwable ignored) {}
        kameraUri = null;
    }

    @Override protected void onActivityResult(int kod, int sonuc, Intent veri) {
        super.onActivityResult(kod, sonuc, veri);
        if (kod != IST_DOSYA || dosyaGeri == null) return;
        Uri[] cikti = null;
        if (sonuc == RESULT_OK) {
            if (veri != null && veri.getClipData() != null && veri.getClipData().getItemCount() > 0) {
                cikti = new Uri[veri.getClipData().getItemCount()];
                for (int i = 0; i < cikti.length; i++) cikti[i] = veri.getClipData().getItemAt(i).getUri();
            } else if (veri != null && veri.getData() != null) {
                cikti = new Uri[]{veri.getData()};
            } else if (kameraUri != null) {
                cikti = new Uri[]{kameraUri}; kameraUri = null;   // çekilen fotoğraf
            }
        }
        if (kameraUri != null) kameraSil();   // kamera kullanılmadı: boş kayıt silinir
        dosyaGeri.onReceiveValue(cikti);
        dosyaGeri = null;
    }

    // ── İndirme ───────────────────────────────────────────────────────────────────────────────

    final class Indirici implements DownloadListener {
        @Override public void onDownloadStart(String url, String ua, String cd, String mime, long boyut) {
            try {
                Uri u = Uri.parse(url);
                if (!"https".equalsIgnoreCase(u.getScheme()) && !"http".equalsIgnoreCase(u.getScheme())) {
                    Toast.makeText(MainActivity.this, "Bu dosya uygulama içinden indirilemiyor.", Toast.LENGTH_LONG).show(); return;
                }
                if (Build.VERSION.SDK_INT < 29) { disarida(u); return; }
                DownloadManager.Request r = new DownloadManager.Request(u);
                String cerez = CookieManager.getInstance().getCookie(url);
                if (cerez != null) r.addRequestHeader("Cookie", cerez);
                if (ua != null) r.addRequestHeader("User-Agent", ua);
                String ad = URLUtil.guessFileName(url, cd, mime);
                r.setTitle(ad);
                if (mime != null && !mime.isEmpty()) r.setMimeType(mime);
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, ad);
                DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                if (dm != null) { dm.enqueue(r); Toast.makeText(MainActivity.this, "İndiriliyor: " + ad, Toast.LENGTH_SHORT).show(); }
            } catch (Throwable t) {
                Toast.makeText(MainActivity.this, "İndirme başlatılamadı.", Toast.LENGTH_LONG).show();
            }
        }
    }
}
