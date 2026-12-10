package com.ebra.eonmobil;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Ekran kapalıyken / uygulama arka plandayken telsiz bas-konuş: yandaki ses açma tuşu.
 * Yalnız telsiz açıkken devreye girer; kısa basış sesi açar, basılı tutunca (≥ 0,35 sn) konuşur, bırakınca biter.
 * Telsiz kapalıyken tuşlara hiç karışmaz. Kullanıcı Ayarlar › Erişilebilirlik › "EON Telsiz Tuşu"nu bir kez açar.
 */
public class TusServisi extends AccessibilityService {
    private static final long GECIKME = 350;
    private static volatile boolean calisiyor = false;
    private final Handler el = new Handler(Looper.getMainLooper());
    private boolean bekliyor = false, aktif = false;
    private final Runnable basla = new Runnable() {
        @Override public void run() {
            bekliyor = false;
            if (!TelsizService.acikMi() || !TelsizService.hazirMi()) return;
            aktif = true;
            TelsizService.ptt(true);
            titre(40);
        }
    };

    static boolean calisiyorMu() { return calisiyor; }

    /** Hizmet Ayarlar'da açık mı (çalışıyor olmasa bile) */
    static boolean acikMi(Context c) {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (TextUtils.isEmpty(s)) return false;
            String ad = new ComponentName(c, TusServisi.class).flattenToString();
            for (String p : s.split(":")) if (p.equalsIgnoreCase(ad)) return true;
        } catch (Exception ignored) { }
        return false;
    }

    @Override protected void onServiceConnected() { calisiyor = true; }
    @Override public boolean onUnbind(android.content.Intent i) { calisiyor = false; birak(); return super.onUnbind(i); }
    @Override public void onDestroy() { calisiyor = false; birak(); super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { birak(); }

    @Override protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_VOLUME_UP) return false;
        if (!TelsizService.acikMi() && !bekliyor && !aktif) return false;   // telsiz kapalı: normal ses tuşu (uygulama içindeyse uzun basış telsizi açar)
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0 && !bekliyor && !aktif) { bekliyor = true; el.postDelayed(basla, GECIKME); }
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_UP) {
            if (bekliyor) {   // kısa basış: normal ses açma
                el.removeCallbacks(basla); bekliyor = false;
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.adjustSuggestedStreamVolume(AudioManager.ADJUST_RAISE, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
            } else if (aktif) {
                aktif = false;
                TelsizService.ptt(false);
                titre(25);
            }
            return true;
        }
        return true;
    }

    private void birak() {
        el.removeCallbacks(basla); bekliyor = false;
        if (aktif) { aktif = false; TelsizService.ptt(false); }
    }

    private void titre(long ms) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(ms);
        } catch (Exception ignored) { }
    }
}
