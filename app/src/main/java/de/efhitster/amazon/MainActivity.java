package de.efhitster.amazon;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.IOException;

public class MainActivity extends Activity {
    private static final String HOST = "app.hitster.invalid";
    private static final String START = "https://" + HOST + "/index.html";
    private static final int REQ_CAMERA = 1, REQ_FILE = 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView web;
    private AmazonControl amazon;
    private PermissionRequest pendingCamera;
    private ValueCallback<Uri[]> pendingFile;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        amazon = new AmazonControl(this);
        web = new WebView(this);
        web.setBackgroundColor(0xFF090B15);
        setContentView(web);
        hideStatusBar();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true); // nur für die Dateiauswahl
        s.setTextZoom(100);

        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return HOST.equals(r.getUrl().getHost()) ? asset(r.getUrl().getPath()) : null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !HOST.equals(r.getUrl().getHost()); // die App lädt nie fremde Seiten
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest r) {
                main.post(() -> camera(r));
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (pendingFile != null) pendingFile.onReceiveValue(null);
                pendingFile = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                try {
                    startActivityForResult(i, REQ_FILE);
                } catch (ActivityNotFoundException e) {
                    pendingFile = null;
                    return false;
                }
                return true;
            }
        });
        web.loadUrl(START);
    }

    private WebResourceResponse asset(String path) {
        String p = path == null || path.length() < 2 ? "index.html" : path.substring(1);
        String type = p.endsWith(".html") ? "text/html" : p.endsWith(".js") ? "text/javascript"
                : p.endsWith(".woff2") ? "font/woff2" : p.endsWith(".png") ? "image/png" : "text/plain";
        try {
            return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, getAssets().open(p));
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new java.util.HashMap<>(), null);
        }
    }

    private void camera(PermissionRequest r) {
        boolean video = false;
        for (String x : r.getResources()) video |= PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(x);
        if (!video || !HOST.equals(r.getOrigin().getHost())) {
            r.deny();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            r.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
        } else {
            pendingCamera = r;
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code != REQ_CAMERA || pendingCamera == null) return;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            pendingCamera.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
        } else {
            pendingCamera.deny();
        }
        pendingCamera = null;
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != REQ_FILE || pendingFile == null) return;
        Uri u = result == RESULT_OK && data != null ? data.getData() : null;
        pendingFile.onReceiveValue(u == null ? null : new Uri[]{u});
        pendingFile = null;
    }

    /** Uhr und Medien-Symbole ausblenden, damit oben nichts verraten wird. */
    private void hideStatusBar() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (getWindow().getInsetsController() != null) {
                getWindow().getInsetsController().hide(WindowInsets.Type.statusBars());
            }
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) hideStatusBar();
    }

    private void js(String code) {
        web.evaluateJavascript(code, null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        js("window.appResume&&appResume()");
    }

    @Override
    protected void onPause() {
        js("window.appPause&&appPause()");
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    private boolean open(Intent i) {
        try {
            startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    /** Öffnet Amazon Music und holt diese App zurück, sobald dessen Player bereit ist. */
    private void wakeAmazon() {
        Intent i = getPackageManager().getLaunchIntentForPackage(AmazonControl.PKG);
        if (i == null || !open(i)) return;
        final long end = SystemClock.elapsedRealtime() + 9000;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (amazon.state().optBoolean("session")) {
                    // Manche Geräte verbieten das; dann wechselt man von Hand zurück.
                    open(new Intent(MainActivity.this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                } else if (SystemClock.elapsedRealtime() < end) {
                    main.postDelayed(this, 300);
                }
            }
        }, 1200);
    }

    /** Aufrufbar aus der mitgelieferten Oberfläche; fremde Seiten werden nie geladen. */
    private class Bridge {
        @JavascriptInterface
        public String state() {
            return amazon.state().toString();
        }

        @JavascriptInterface
        public boolean play(String title, String artist) {
            return amazon.playSearch(title, artist);
        }

        @JavascriptInterface
        public boolean seek(double ms) {
            return amazon.seek((long) ms);
        }

        @JavascriptInterface
        public boolean pause() {
            return amazon.pause();
        }

        @JavascriptInterface
        public boolean resume() {
            return amazon.resume();
        }

        @JavascriptInterface
        public void wake() {
            main.post(MainActivity.this::wakeAmazon);
        }

        @JavascriptInterface
        public void openAccess() {
            main.post(() -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    Intent d = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                    d.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                            new ComponentName(MainActivity.this, MediaAccessService.class).flattenToString());
                    if (open(d)) return;
                }
                open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            });
        }

        @JavascriptInterface
        public void openAppInfo() {
            main.post(() -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null))));
        }

        @JavascriptInterface
        public void keepOn(boolean on) {
            main.post(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        @JavascriptInterface
        public void copy(String text) {
            main.post(() -> ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("Protokoll", text)));
        }

        @JavascriptInterface
        public String device() {
            return Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE;
        }
    }
}
