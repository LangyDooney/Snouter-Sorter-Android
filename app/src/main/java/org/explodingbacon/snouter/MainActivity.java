package org.explodingbacon.snouter;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceResponse;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.Properties;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.util.Log;

public class MainActivity extends Activity {
    private static final String HOME_URL = "https://snouter-sorter.floot.app/";
    private static final String APP_HOST = "snouter-sorter.floot.app";

    private WebView webView;
    private ProgressBar progressBar;
    private FrameLayout root;
    private File webCacheDir;
    private static final long MAX_WEB_CACHE_BYTES = 60L * 1024L * 1024L;
    private static final String CACHE_TAG = "SnouterOfflineCache";
    // shouldInterceptRequest runs on WebView's background thread. Never call WebView
    // or CookieManager methods from there; snapshot these values on the UI thread.
    private volatile String cachedUserAgent = "Mozilla/5.0";
    private volatile String cachedCookies = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webCacheDir = new File(getFilesDir(), "snouter-web-cache");
        if (!webCacheDir.exists() && !webCacheDir.mkdirs()) {
            Log.e(CACHE_TAG, "Could not create cache directory: " + webCacheDir.getAbsolutePath());
        } else {
            Log.i(CACHE_TAG, "Cache directory: " + webCacheDir.getAbsolutePath());
        }

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFFF7F5F1);

        webView = new WebView(this);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(false);
        progressBar.setMax(100);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFEE4C23));
        progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x22EE4C23));

        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(3));
        root.addView(progressBar, barParams);
        setContentView(root);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            cookies.setAcceptThirdPartyCookies(webView, true);
        }

        WebSettings settings = webView.getSettings();
        cachedUserAgent = settings.getUserAgentString();
        cachedCookies = cookies.getCookie(HOME_URL) == null ? "" : cookies.getCookie(HOME_URL);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setSupportZoom(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        // Keep Android WebView caching enabled, plus a durable app-managed fallback cache below.
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return routeUrl(request.getUrl());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return routeUrl(Uri.parse(url));
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (!"GET".equalsIgnoreCase(request.getMethod())) return null;
                return loadWithOfflineFallback(request.getUrl(), request.getRequestHeaders());
            }

            @SuppressWarnings("deprecation")
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                return loadWithOfflineFallback(Uri.parse(url), new HashMap<String, String>());
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showConnectionMessage();
            }

            @SuppressWarnings("deprecation")
            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                if (android.os.Build.VERSION.SDK_INT < 23) showConnectionMessage();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setProgress(newProgress);
                progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                // This callback is on the UI thread; keep a fresh cookie snapshot for
                // authenticated same-origin pages without touching CookieManager in interception.
                String value = CookieManager.getInstance().getCookie(HOME_URL);
                cachedCookies = value == null ? "" : value;
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                try {
                    DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                    request.setMimeType(mimeType);
                    request.addRequestHeader("User-Agent", userAgent);
                    String cookie = CookieManager.getInstance().getCookie(url);
                    if (cookie != null) request.addRequestHeader("Cookie", cookie);
                    request.setTitle("Snouter Sorter export");
                    request.setDescription("Downloading inventory export");
                    request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                            "snouter-sorter-export.csv");
                    DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    manager.enqueue(request);
                    Toast.makeText(MainActivity.this, "Download started", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Couldn't start download", Toast.LENGTH_LONG).show();
                }
            }
        });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(HOME_URL);
        }
    }

    /**
     * Fetches normal web content from the network and keeps a private on-device copy.
     * API/auth responses are deliberately never cached; only the app shell and static
     * resources are retained. When the network is unavailable, a cached copy is served.
     */
    private WebResourceResponse loadWithOfflineFallback(Uri uri, Map<String, String> requestHeaders) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) return null;
        String host = uri.getHost();
        if (host == null || !APP_HOST.equalsIgnoreCase(host)) return null;
        String path = uri.getPath() == null ? "/" : uri.getPath();
        String lowerPath = path.toLowerCase(Locale.US);
        if (lowerPath.startsWith("/_api/") || lowerPath.startsWith("/api/")
                || lowerPath.contains("auth") || lowerPath.contains("login")
                || lowerPath.contains("session") || lowerPath.contains("logout")) return null;

        boolean document = path.equals("/") || lowerPath.endsWith(".html") || !lowerPath.contains(".");
        boolean staticAsset = document || lowerPath.endsWith(".js") || lowerPath.endsWith(".css")
                || lowerPath.endsWith(".png") || lowerPath.endsWith(".jpg") || lowerPath.endsWith(".jpeg")
                || lowerPath.endsWith(".webp") || lowerPath.endsWith(".svg") || lowerPath.endsWith(".woff")
                || lowerPath.endsWith(".woff2") || lowerPath.endsWith(".ttf") || lowerPath.endsWith(".ico")
                || lowerPath.endsWith(".json");
        // Query strings are common on production asset URLs (cache-busting/version parameters).
        // They are part of the cache key, so they are safe to retain rather than skipping them.
        if (!staticAsset && !lowerPath.startsWith("/_next/") && !lowerPath.startsWith("/assets/")
                && !lowerPath.startsWith("/static/")) return null;

        File bodyFile = cacheFileFor(uri.toString(), ".body");
        File metaFile = cacheFileFor(uri.toString(), ".meta");
        HttpURLConnection connection = null;
        try {
            if (!isNetworkAvailable()) throw new java.io.IOException("No network connection");
            URL url = new URL(uri.toString());
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(4500);
            connection.setReadTimeout(7000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", cachedUserAgent);
            connection.setRequestProperty("Accept-Encoding", "identity");
            for (Map.Entry<String, String> header : requestHeaders.entrySet()) {
                String key = header.getKey();
                if (key != null && !key.equalsIgnoreCase("Cookie") && !key.equalsIgnoreCase("Host")
                        && !key.equalsIgnoreCase("Connection") && !key.equalsIgnoreCase("Accept-Encoding")) {
                    connection.setRequestProperty(key, header.getValue());
                }
            }
            String cookieSnapshot = cachedCookies;
            if (cookieSnapshot != null && !cookieSnapshot.isEmpty()) {
                connection.setRequestProperty("Cookie", cookieSnapshot);
            }
            int status = connection.getResponseCode();
            String contentType = connection.getContentType();
            if (status >= 200 && status < 300) {
                InputStream input = connection.getInputStream();
                byte[] bytes = readFully(input);
                input.close();
                if (bytes.length > 0 && bytes.length < 12 * 1024 * 1024) {
                    writeCache(bodyFile, metaFile, bytes, contentType);
                    Log.i(CACHE_TAG, "CACHED " + uri + " (" + bytes.length + " bytes, " + contentType + ")");
                }
                String mime = mimeFrom(contentType, path);
                String charset = charsetFrom(contentType);
                return new WebResourceResponse(mime, charset, new ByteArrayInputStream(bytes));
            }
        } catch (Exception networkError) {
            Log.w(CACHE_TAG, "NETWORK MISS " + uri + ": " + networkError.getClass().getSimpleName()
                    + " " + networkError.getMessage());
            // Fall through to the last successfully cached version.
        } finally {
            if (connection != null) connection.disconnect();
        }

        if (bodyFile.isFile() && metaFile.isFile()) {
            Log.i(CACHE_TAG, "OFFLINE HIT " + uri);
            try {
                Properties metadata = new Properties();
                FileInputStream metaInput = new FileInputStream(metaFile);
                metadata.load(metaInput);
                metaInput.close();
                FileInputStream bodyInput = new FileInputStream(bodyFile);
                String contentType = metadata.getProperty("contentType", "application/octet-stream");
                return new WebResourceResponse(mimeFrom(contentType, path), charsetFrom(contentType), bodyInput);
            } catch (Exception ignored) {
                // A partial/corrupt cache entry is ignored; WebView will show its normal error.
            }
        }
        return null;
    }

    private boolean isNetworkAvailable() {
        try {
            ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            NetworkInfo info = manager == null ? null : manager.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Exception ignored) {
            return true; // If Android cannot report connectivity, attempt the request normally.
        }
    }

    private byte[] readFully(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        return output.toByteArray();
    }

    private File cacheFileFor(String key, String suffix) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(key.getBytes("UTF-8"));
            StringBuilder name = new StringBuilder();
            for (byte value : hash) name.append(String.format(Locale.US, "%02x", value & 0xff));
            return new File(webCacheDir, name.toString() + suffix);
        } catch (Exception e) {
            return new File(webCacheDir, Integer.toHexString(key.hashCode()) + suffix);
        }
    }

    private void writeCache(File bodyFile, File metaFile, byte[] bytes, String contentType) {
        try {
            FileOutputStream bodyOutput = new FileOutputStream(bodyFile);
            bodyOutput.write(bytes);
            bodyOutput.close();
            Properties metadata = new Properties();
            metadata.setProperty("contentType", contentType == null ? "application/octet-stream" : contentType);
            FileOutputStream metaOutput = new FileOutputStream(metaFile);
            metadata.store(metaOutput, "Snouter Sorter offline web cache");
            metaOutput.close();
            trimWebCacheIfNeeded();
        } catch (Exception cacheError) {
            Log.e(CACHE_TAG, "CACHE WRITE FAILED: " + cacheError.getClass().getSimpleName()
                    + ": " + cacheError.getMessage(), cacheError);
        }
    }

    private void trimWebCacheIfNeeded() {
        File[] files = webCacheDir.listFiles();
        if (files == null) return;
        long total = 0;
        for (File file : files) total += file.length();
        if (total <= MAX_WEB_CACHE_BYTES) return;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File file : files) {
            if (total <= MAX_WEB_CACHE_BYTES * 3 / 4) break;
            long size = file.length();
            if (file.delete()) total -= size;
        }
    }

    private String mimeFrom(String contentType, String path) {
        if (contentType != null && contentType.contains(";")) return contentType.substring(0, contentType.indexOf(';')).trim();
        if (contentType != null && contentType.trim().length() > 0) return contentType.trim();
        String lower = path.toLowerCase(Locale.US);
        if (lower.endsWith(".js")) return "application/javascript";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".html") || lower.equals("/")) return "text/html";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        return "application/octet-stream";
    }

    private String charsetFrom(String contentType) {
        if (contentType != null) {
            String lower = contentType.toLowerCase(Locale.US);
            int index = lower.indexOf("charset=");
            if (index >= 0) return contentType.substring(index + 8).replace(";", "").trim();
        }
        return "UTF-8";
    }

    private boolean routeUrl(Uri uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                && APP_HOST.equalsIgnoreCase(host)) {
            return false;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            startActivity(intent);
        } catch (ActivityNotFoundException ignored) {
            Toast.makeText(this, "No app can open that link", Toast.LENGTH_SHORT).show();
        }
        return true;
    }

    private void showConnectionMessage() {
        int cachedFiles = webCacheDir == null || webCacheDir.listFiles() == null
                ? 0 : webCacheDir.listFiles().length;
        Log.e(CACHE_TAG, "Main-frame load failed; cache files=" + cachedFiles);
        String html = "<html><body style='font-family:sans-serif;background:#f7f5f1;color:#222;padding:28px'>"
                + "<h2 style='color:#EE4C23'>Snouter Sorter</h2>"
                + "<p>Snouter Sorter could not load its app files. The offline cache currently contains " + cachedFiles
                + " files. Connect to the internet and try again.</p>"
                + "<p><a href='https://snouter-sorter.floot.app/'>Try loading Snouter Sorter again</a></p>"
                + "</body></html>";
        webView.loadDataWithBaseURL(HOME_URL, html, "text/html", "UTF-8", null);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        webView.saveState(outState);
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
