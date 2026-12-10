package app.masir;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.DownloadListener;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.Typeface;
import android.os.Handler;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.PathInterpolator;
import java.lang.ref.WeakReference;

import com.google.firebase.auth.FirebaseAuth;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

public class MainActivity extends Activity {
    private static final int REQ_FILE = 1001;

    private WebView webView;
    private String patchJs;
    private ValueCallback<Uri[]> filePathCallback;
    private static WeakReference<MainActivity> sRef;
    private static volatile boolean sForeground = false;
    static boolean isForeground() { return sForeground; }
    private FrameLayout rootFrame;
    private View splash;
    private final Handler uiHandler = new Handler();

    static MainActivity instance() { return sRef == null ? null : sRef.get(); }

    WebView getWebView() { return webView; }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Not signed in (e.g. notification tap after sign-out) -> login screen
        if (FirebaseAuth.getInstance().getCurrentUser() == null) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }

        sRef = new WeakReference<>(this);
        webView = new WebView(this);
        webView.setBackgroundColor(0xFF1C140F);
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(0xFF1C140F);
        rootFrame.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        splash = buildSplash();
        rootFrame.addView(splash, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(rootFrame);
        uiHandler.postDelayed(new Runnable() { @Override public void run() { hideSplash(); } }, 7000);   // safety net

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setSaveFormData(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);                       // system font scale must not break the layout
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true);
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (patchJs == null) {
                    StringBuilder sb = new StringBuilder();
                    String[] files = {"masir-patch.js", "masir-icons.js", "masir-ui3.js", "masir-ui4.js", "masir-learn.js", "masir-skin.js"};
                    for (String f : files) {
                        try {
                            ByteArrayOutputStream bos = new ByteArrayOutputStream();
                            InputStream in = getAssets().open(f);
                            byte[] buf = new byte[4096];
                            int n;
                            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                            in.close();
                            sb.append(bos.toString("UTF-8")).append("\n;\n");
                        } catch (Exception ignored) {}
                    }
                    patchJs = sb.toString();
                }
                if (patchJs != null && patchJs.length() > 0) {
                    view.evaluateJavascript(patchJs, null);
                }
                handleRoute(getIntent());
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                try {
                    Intent i = params.createIntent();
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(i, REQ_FILE);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "بازکردن فایل ممکن نیست", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });

        webView.addJavascriptInterface(new Bridge(this), "AndroidBridge");

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                handleDownload(url, mime);
            }
        });

        NotifCenter.init(this);
        new Thread(new Runnable() {            // keep the main thread free during start-up
            @Override public void run() { NotifCenter.restoreAlarms(getApplicationContext()); }
        }).start();

        if (savedInstanceState == null) webView.loadUrl("file:///android_asset/index-34.html");
        else webView.restoreState(savedInstanceState);
    }

    private static String jsString(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private void handleDownload(String url, String mime) {
        if (url == null) return;
        if (url.startsWith("blob:")) {
            String js = "fetch(" + jsString(url) + ").then(function(r){ return r.blob(); }).then(function(b){"
                    + "  var fr = new FileReader();"
                    + "  fr.onload = function(){    AndroidBridge.saveDataFile(fr.result, b.type || 'application/octet-stream');  };"
                    + "  fr.readAsDataURL(b);"
                    + "}).catch(function(e){ AndroidBridge.saveDataFile('', ''); });";
            webView.evaluateJavascript(js, null);
        } else if (url.startsWith("data:")) {
            new Bridge(this).saveDataFile(url, mime == null ? "application/octet-stream" : mime);
        } else {
            try {
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE);
                ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
                Toast.makeText(this, "دانلود شروع شد", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "دانلود ممکن نیست", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_FILE) {
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == 2001 && webView != null) {
            webView.evaluateJavascript(
                    "if(window.MASIR&&window.MASIR.Notify&&window.MASIR.Notify.onPermissionResult)window.MASIR.Notify.onPermissionResult();",
                    null);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && webView != null && webView.canGoBack()) {
            webView.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (webView != null) webView.saveState(out);
    }

    // ---------------------------------------------------------------- deep link from the timer notification
    private void handleRoute(Intent intent) {
        if (intent == null || webView == null) return;
        String r = intent.getStringExtra("route");
        if (r == null || !r.matches("[a-z0-9-]+")) return;
        intent.removeExtra("route");
        final String js = "try{location.hash='#/" + r + "';}catch(e){}";
        webView.post(new Runnable() { @Override public void run() { if (webView != null) webView.evaluateJavascript(js, null); } });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleRoute(intent);
    }

    // ---------------------------------------------------------------- splash
    private static final int BAR_DARK = 0xFF1C140F;           // same as @color/masir_bg (film starts dark)
    private static final int BAR_ORANGE = 0xFFF04432;
    private static final int BAR_WHITE = 0xFFFFFFFF;
    private static final int BAR_APP = 0xFF1C140F;
    private boolean barsLight = false;

    private SplashView splashView;

    private View buildSplash() {
        splashView = new SplashView(this, new SplashView.Callback() {
            @Override public void onBars(int phase) { setBarsForPhase(phase); }
            @Override public void onExitStart(long durationMs) { animateBarsToApp(durationMs); }
            @Override public void onExitEnd() {
                SplashView sv = splashView;
                splashView = null;
                if (sv != null) {
                    sv.stop();
                    if (rootFrame != null) rootFrame.removeView(sv);
                }
            }
        });
        return splashView;
    }

    /** Light = dark icons (white bars). Nav bar icons need API 27+. */
    private void applyLightBars(boolean light) {
        barsLight = light;
        try {
            View d = getWindow().getDecorView();
            int f = d.getSystemUiVisibility();
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                f = light ? (f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) : (f & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                f = light ? (f | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : (f & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            }
            d.setSystemUiVisibility(f);
        } catch (Exception ignored) { }
    }

    /** Status / navigation bars follow the splash film: 0 dark, 1 orange, 2 white. */
    private void setBarsForPhase(int phase) {
        int color = phase == 0 ? BAR_DARK : phase == 1 ? BAR_ORANGE : BAR_WHITE;
        getWindow().setStatusBarColor(color);
        if (android.os.Build.VERSION.SDK_INT >= 27) getWindow().setNavigationBarColor(color);
        applyLightBars(phase == 2);
    }

    /** Status / navigation bars glide from white to the app colour in step with the splash exit. */
    private void animateBarsToApp(long ms) {
        final boolean navLight = android.os.Build.VERSION.SDK_INT >= 27;
        if (ms <= 0) {
            applyLightBars(false);
            getWindow().setStatusBarColor(BAR_APP);
            if (navLight) getWindow().setNavigationBarColor(BAR_APP);
            return;
        }
        ValueAnimator va = ValueAnimator.ofObject(new ArgbEvaluator(), BAR_WHITE, BAR_APP);
        va.setDuration(ms);
        va.setInterpolator(new PathInterpolator(0.68f, 0f, 0.22f, 1f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                int c = (Integer) a.getAnimatedValue();
                getWindow().setStatusBarColor(c);
                if (navLight) getWindow().setNavigationBarColor(c);
                if (barsLight && a.getAnimatedFraction() > 0.5f) applyLightBars(false);
            }
        });
        va.start();
    }

    /** Called by the web app (AndroidBridge.appReady) once the first screen is drawn. */
    void hideSplash() {
        final View sp = splash;
        if (sp == null) return;
        splash = null;
        if (sp instanceof SplashView) {
            ((SplashView) sp).finish();          // the film plays to its end, then the exit runs by itself
        } else if (rootFrame != null) {
            rootFrame.removeView(sp);
        }
    }

    @Override protected void onResume() { super.onResume(); sForeground = true; }

    @Override protected void onPause() { sForeground = false; super.onPause(); }

    @Override
    protected void onDestroy() {
        sForeground = false;
        uiHandler.removeCallbacksAndMessages(null);
        if (splashView != null) splashView.stop();
        if (sRef != null && sRef.get() == this) sRef = null;
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
