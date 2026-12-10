package com.ebra.eonmobil;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Uygulama içi güncelleme: açılışta portaldaki sürümü (ebra_masaustu/EON_Mobil.json) kontrol eder; yeni sürüm varsa
 * "Güncelle" der, APK'yı indirir ve Android'in kurulum ekranını açar (aynı imza → veriler silinmeden üzerine kurulur).
 * Kullanıcı yalnız "Güncelle" ve Android'in "Güncelle" onayına dokunur; kaldırıp yeniden kurmak gerekmez.
 */
final class Guncelleme {
    private static final String SURUM_URL = Web.KOK + "ebra_masaustu/EON_Mobil.json";
    private static final String APK_URL = Web.KOK + "eon_android.php?m=1";
    private static final long ARALIK = 60L * 60 * 1000;   // en fazla saatte bir kontrol
    private static final Handler ana = new Handler(Looper.getMainLooper());
    private static boolean soruluyor = false;
    private static long indirmeId = -1;

    private Guncelleme() {}

    /** Açılışta / öne gelince çağrılır. zorla=true ise aralık beklenmez ve "güncel" mesajı da gösterilir. */
    static void kontrol(final Activity a, final boolean zorla) {
        final SharedPreferences p = a.getSharedPreferences("eon_guncelleme", Context.MODE_PRIVATE);
        long simdi = System.currentTimeMillis();
        if (!zorla && (soruluyor || simdi - p.getLong("son_kontrol", 0) < ARALIK)) return;
        p.edit().putLong("son_kontrol", simdi).apply();
        new Thread(new Runnable() { @Override public void run() {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(SURUM_URL + "?t=" + System.currentTimeMillis()).openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000); c.setUseCaches(false);
                if (c.getResponseCode() != 200) return;
                InputStream in = c.getInputStream(); ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] t = new byte[4096]; int n;
                while ((n = in.read(t)) > 0) b.write(t, 0, n); in.close();
                final JSONObject j = new JSONObject(b.toString("UTF-8"));
                final int kod = j.optInt("kod", 0); final String ad = j.optString("ad", ""); final String notlar = j.optString("notlar", "");
                ana.post(new Runnable() { @Override public void run() {
                    if (a.isFinishing()) return;
                    if (kod > BuildConfig.VERSION_CODE) sor(a, ad, notlar);
                    else if (zorla) Toast.makeText(a, "EON güncel (" + Web.SURUM + ").", Toast.LENGTH_SHORT).show();
                } });
            } catch (Exception ignored) { }
        } }).start();
    }

    private static void sor(final Activity a, String ad, String notlar) {
        if (soruluyor) return; soruluyor = true;
        new AlertDialog.Builder(a)
            .setTitle("EON güncellemesi var")
            .setMessage("Yeni sürüm " + ad + " hazır (yüklü: " + Web.SURUM + ")." + (notlar.isEmpty() ? "" : "\n\n" + notlar) + "\n\nGüncelle'ye dokunun; uygulama silinmeden üzerine kurulur.")
            .setPositiveButton("Güncelle", (d, w) -> { soruluyor = false; indir(a); })
            .setNegativeButton("Sonra", (d, w) -> soruluyor = false)
            .setOnCancelListener(d -> soruluyor = false)
            .show();
    }

    private static void indir(final Activity a) {
        // Android 8+: bu uygulamanın APK kurmasına bir kez izin verilmeli
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(a, "Bir kez \"Bu kaynaktan izin ver\"i açın, sonra geri dönüp tekrar Güncelle'ye dokunun.", Toast.LENGTH_LONG).show();
            try { a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()))); } catch (Exception ignored) { }
            a.getSharedPreferences("eon_guncelleme", Context.MODE_PRIVATE).edit().putLong("son_kontrol", 0).apply();   // dönünce yeniden sorsun
            return;
        }
        try {
            final DownloadManager dm = (DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(APK_URL));
            r.setTitle("EON güncellemesi"); r.setDescription("İndiriliyor…");
            r.setMimeType("application/vnd.android.package-archive");
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE);
            r.setDestinationInExternalFilesDir(a, Environment.DIRECTORY_DOWNLOADS, "EON_guncelleme_" + System.currentTimeMillis() + ".apk");
            indirmeId = dm.enqueue(r);
            final Context uc = a.getApplicationContext();
            BroadcastReceiver al = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) {
                if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -2) != indirmeId) return;
                try { uc.unregisterReceiver(this); } catch (Exception ignored) { }
                Uri apk = dm.getUriForDownloadedFile(indirmeId);
                if (apk == null) { Toast.makeText(uc, "Güncelleme indirilemedi.", Toast.LENGTH_LONG).show(); return; }
                Intent k = new Intent(Intent.ACTION_VIEW).setDataAndType(apk, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                try { uc.startActivity(k); } catch (Exception e) { Toast.makeText(uc, "Kurulum ekranı açılamadı.", Toast.LENGTH_LONG).show(); }
            } };
            IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
            if (Build.VERSION.SDK_INT >= 33) uc.registerReceiver(al, f, Context.RECEIVER_EXPORTED); else uc.registerReceiver(al, f);
            Toast.makeText(a, "Güncelleme indiriliyor…", Toast.LENGTH_SHORT).show();
        } catch (Exception e) { Toast.makeText(a, "Güncelleme başlatılamadı.", Toast.LENGTH_LONG).show(); }
    }
}
