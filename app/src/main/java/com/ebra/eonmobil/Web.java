package com.ebra.eonmobil;

import android.annotation.SuppressLint;
import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;

/** Ortak sabitler ve WebView ayarları. */
final class Web {
    static final String ALAN = "ebraportal.com";
    static final String KOK = "https://ebraportal.com/";
    static final String TELSIZ_SAYFA = "telsiz_dashboard.php";
    static final String GUVENLIK_SAYFA = "guvenlik_mobil.php";   // Güvenlik kontrol noktası (malzeme giriş / çıkış)
    static final String SURUM = BuildConfig.VERSION_NAME;

    private Web() {}

    @SuppressLint("SetJavaScriptEnabled")
    static void ayarla(WebView w) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setGeolocationEnabled(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setTextZoom(100);
        s.setUserAgentString(s.getUserAgentString() + " EONApp/" + SURUM);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
    }

    /** Portalın kendi adresi mi? */
    static boolean portalMi(Uri u) {
        if (u == null || u.getHost() == null) return false;
        String sema = u.getScheme();
        if (!"https".equalsIgnoreCase(sema) && !"http".equalsIgnoreCase(sema)) return false;
        String h = u.getHost().toLowerCase();
        return h.equals(ALAN) || h.endsWith("." + ALAN);
    }

    static boolean sayfaMi(Uri u, String sayfa) {
        if (!portalMi(u)) return false;
        String p = u.getPath();
        return p != null && (p.equals("/" + sayfa) || p.endsWith("/" + sayfa));
    }
}
