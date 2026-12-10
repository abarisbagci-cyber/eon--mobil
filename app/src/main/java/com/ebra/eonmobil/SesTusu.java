package com.ebra.eonmobil;

import android.content.Context;
import android.media.AudioManager;
import android.media.VolumeProvider;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * Ekran kapalıyken / uygulama arka plandayken telsiz bas-konuş: yandaki ses açma tuşu.
 * Telsiz açıkken bir medya oturumu (uzaktan ses denetimi) tutulur; ses tuşları bu oturuma gelir.
 * Basılı tutma (≥ 0,35 sn) → konuş, bırakınca biter. Kısa basış → normal ses açma; ses kısma → normal ses kısma.
 * Özel izin (erişilebilirlik vb.) gerektirmez.
 */
final class SesTusu {
    private static final long GECIKME = 350;
    private static final Handler el = new Handler(Looper.getMainLooper());
    private static MediaSession oturum;
    private static Context bag;
    private static boolean basili = false, aktif = false;
    private static long sonOlay = 0;
    private static final Runnable basla = new Runnable() { @Override public void run() {
        if (!basili || aktif || !TelsizService.acikMi()) return;
        aktif = true; TelsizService.ptt(true); titre(40);
    } };
    // tuş bırakma olayı gelmezse (bazı cihazlar) — tekrar olayları kesilince konuşma kapanır
    private static final Runnable bekci = new Runnable() { @Override public void run() {
        if (!basili) return;
        if (SystemClock.uptimeMillis() - sonOlay > 700) birak(false); else el.postDelayed(this, 250);
    } };

    private SesTusu() {}

    static synchronized void baslat(Context c) {
        if (oturum != null) return;
        try {
            bag = c.getApplicationContext();
            oturum = new MediaSession(bag, "EON Telsiz");
            oturum.setPlaybackToRemote(new VolumeProvider(VolumeProvider.VOLUME_CONTROL_RELATIVE, 100, 50) {
                @Override public void onAdjustVolume(final int yon) { el.post(new Runnable() { @Override public void run() { olay(yon); } }); }
            });
            oturum.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build());
            oturum.setActive(true);
        } catch (Throwable t) { oturum = null; }
    }

    static synchronized void bitir() {
        birak(false);
        try { if (oturum != null) { oturum.setActive(false); oturum.release(); } } catch (Throwable ignored) { }
        oturum = null;
    }

    private static void olay(int yon) {
        sonOlay = SystemClock.uptimeMillis();
        if (yon > 0) {   // ses açma tuşu basılı (basılı tutuldukça tekrar gelir)
            if (!basili) { basili = true; el.postDelayed(basla, GECIKME); el.postDelayed(bekci, 800); }
        } else if (yon == 0) {   // tuş bırakıldı
            if (basili) birak(true);
        } else {   // ses kısma: normal davranış
            sesAyarla(AudioManager.ADJUST_LOWER);
        }
    }

    private static void birak(boolean kisaysaSesAc) {
        el.removeCallbacks(basla); el.removeCallbacks(bekci);
        boolean konusuyordu = aktif;
        basili = false; aktif = false;
        if (konusuyordu) { TelsizService.ptt(false); titre(25); }
        else if (kisaysaSesAc) sesAyarla(AudioManager.ADJUST_RAISE);
    }

    private static void sesAyarla(int yon) {
        try { AudioManager am = (AudioManager) bag.getSystemService(Context.AUDIO_SERVICE); if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, yon, AudioManager.FLAG_SHOW_UI); } catch (Throwable ignored) { }
    }

    private static void titre(long ms) {
        try {
            Vibrator v = (Vibrator) bag.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)); else v.vibrate(ms);
        } catch (Throwable ignored) { }
    }
}
