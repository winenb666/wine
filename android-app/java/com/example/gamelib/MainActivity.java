package com.example.gamelib;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 「我的游戏库」WebView 外壳。
 * 本地加载 assets 里的静态网页，支持：
 *  - 数据持久化（DOM Storage）
 *  - 封面图片上传（文件选择器）
 *  - 联网搜索游戏（Steam 中文名优先 -> VNDB 兜底），封面下载转 base64 存本地
 *  - 系统返回手势/返回键：优先关闭网页内的弹窗/抽屉，最后才退出
 */
public class MainActivity extends Activity {

    private static final int FILE_CHOOSER_REQUEST = 1001;
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    // 搜索加速：线程池 + 结果缓存（同名关键词秒回）
    private final ExecutorService searchPool = Executors.newFixedThreadPool(6);
    private final ConcurrentHashMap<String, String> searchCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> detailCache = new ConcurrentHashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 状态栏与导航栏配色（与天空背景一致）
        getWindow().setStatusBarColor(Color.parseColor("#BFE0FB"));
        getWindow().setNavigationBarColor(Color.parseColor("#FFFFFF"));
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        webView = new WebView(this);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        // 混合内容与跨域：联网搜索 + 外链图片
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(false);

        // 注册原生桥接：联网搜索
        webView.addJavascriptInterface(new NativeBridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (MainActivity.this.filePathCallback != null) {
                    MainActivity.this.filePathCallback.onReceiveValue(null);
                }
                MainActivity.this.filePathCallback = callback;

                Intent intent = params.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                // multiple 输入时确保允许选多张（部分机型 createIntent 不带该标志）
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    String[] types = params.getAcceptTypes();
                    if (types != null && types.length > 0 && !"*/*".equals(types[0])) {
                        intent.setType(types[0]);
                    } else {
                        intent.setType("image/*");
                    }
                    startActivityForResult(Intent.createChooser(intent, "选择图片"), FILE_CHOOSER_REQUEST);
                } catch (Exception e) {
                    MainActivity.this.filePathCallback = null;
                    return false;
                }
                return true;
            }
        });

        setContentView(webView);
        webView.loadUrl("file:///android_asset/index.html");
        // 扫码深链唤起：先记下，待页面加载完成后交给前端处理
        handleShareIntent(getIntent());
    }

    /** 处理 mygamelib://share/?g=<base64url 游戏JSON> 深链 */
    private void handleShareIntent(Intent intent) {
        if (intent == null) return;
        Uri data = intent.getData();
        if (data == null || !"mygamelib".equals(data.getScheme())) return;
        final String encoded = data.getQueryParameter("g");
        if (encoded == null || encoded.length() == 0) return;
        // 页面可能还没加载完，轮询等待 window.__onShareCode 就绪
        final String js = "window.__onShareCode && window.__onShareCode(" + JSONObject.quote(encoded) + ")";
        webView.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (webView != null) webView.evaluateJavascript(
                    "(function(){var done=false;try{done=eval(" + JSONObject.quote(js) + ");}catch(e){}" +
                    "if(!done&&window.__shareRetry<40){window.__shareRetry=(window.__shareRetry||0)+1;" +
                    "setTimeout(function(){" + js + "},150);}})()", null);
            }
        }, 600);
        // 清空 intent 数据，避免旋转屏幕时重复弹出
        intent.setData(null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }

    // ------------------------------------------------------------------
    // 原生桥接：联网搜索游戏
    // ------------------------------------------------------------------
    private class NativeBridge {

        /**
         * 搜索：Steam 中文名优先，无结果再 VNDB 兜底。
         * 异步回调 window.__nativeCb(callbackId, jsonString)
         */
        @JavascriptInterface
        public void searchGame(final String keyword, final String callbackId) {
            runAsync(new Runnable() {
                @Override
                public void run() {
                    final String key = keyword.trim().toLowerCase();
                    String json = searchCache.get(key);       // 命中缓存：秒回
                    if (json == null) {
                        // Steam 与 VNDB 并行竞速，谁先返回有效结果用谁
                        Future<String> steamF = searchPool.submit(new Callable<String>() {
                            public String call() { try { return doSteamSearch(keyword); } catch (Exception e) { return null; } }
                        });
                        Future<String> vndbF = searchPool.submit(new Callable<String>() {
                            public String call() { try { return doVndbSearch(keyword); } catch (Exception e) { return null; } }
                        });
                        String steam = null, vndb = null;
                        try {
                            // 最多等 12 秒：优先取 Steam（中文名更准），否则取 VNDB
                            long deadline = System.currentTimeMillis() + 12000;
                            steam = steamF.get(12000, TimeUnit.MILLISECONDS);
                            if (hasItems(steam)) { json = steam; }
                            else {
                                long remain = deadline - System.currentTimeMillis();
                                vndb = vndbF.get(Math.max(1000, remain), TimeUnit.MILLISECONDS);
                                json = hasItems(vndb) ? vndb : (hasItems(steam) ? steam : null);
                            }
                        } catch (Exception e) {
                            try { json = vndbF.get(2000, TimeUnit.MILLISECONDS); } catch (Exception ignored) {}
                            if (!hasItems(json)) { try { json = steam; } catch (Exception ignored) {} }
                        }
                        // 取消未完成的请求，避免浪费
                        steamF.cancel(true); vndbF.cancel(true);
                        if (hasItems(json)) searchCache.put(key, json);   // 缓存有效结果
                    }
                    final String result = json;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (webView == null) return;
                            if (result == null) {
                                webView.evaluateJavascript("window.__nativeCb('" + callbackId + "', null)", null);
                            } else {
                                webView.evaluateJavascript("window.__nativeCb('" + callbackId + "', " + JSONObject.quote(result) + ")", null);
                            }
                        }
                    });
                }
            });
        }

        // 判断搜索结果是否非空
        private boolean hasItems(String json) {
            if (json == null) return false;
            try {
                JSONArray a = new JSONObject(json).optJSONArray("items");
                return a != null && a.length() > 0;
            } catch (Exception e) { return false; }
        }

        /**
         * 取 Steam 详情（中文简介 + 开发商 + 年份）+ 竖版封面 base64。
         * 异步回调 window.__nativeCb(callbackId, jsonString)
         */
        @JavascriptInterface
        public void getDetail(final String appid, final String callbackId) {
            runAsync(new Runnable() {
                @Override
                public void run() {
                    String json = detailCache.get(appid);       // 命中缓存：秒回
                    if (json == null) {
                        try { json = doSteamDetail(appid); } catch (Exception e) { json = null; }
                        if (json != null) detailCache.put(appid, json);
                    }
                    final String result = json;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (webView == null) return;
                            if (result == null) {
                                webView.evaluateJavascript("window.__nativeCb('" + callbackId + "', null)", null);
                            } else {
                                webView.evaluateJavascript("window.__nativeCb('" + callbackId + "', " + JSONObject.quote(result) + ")", null);
                            }
                        }
                    });
                }
            });
        }

        /**
         * 下载任意图片转 base64（用于 VNDB 封面本地化）。
         * 异步回调 window.__nativeCb(callbackId, "data:image/jpeg;base64,...")
         */
        @JavascriptInterface
        public void downloadImage(final String url, final String callbackId) {
            runAsync(new Runnable() {
                @Override
                public void run() {
                    final String b64 = downloadToBase64(url);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (webView == null) return;
                            webView.evaluateJavascript("window.__nativeCb('" + callbackId + "', " + JSONObject.quote(b64 == null ? "" : b64) + ")", null);
                        }
                    });
                }
            });
        }

        /**
         * 翻译简介为中文（免 Key：Google 免费端点优先，MyMemory 兜底）。
         * configJson 保留兼容旧调用，已忽略，无需用户配置任何 Key。
         * 异步回调 window.__nativeCb(callbackId, jsonString)
         */
        @JavascriptInterface
        public void translate(final String text, final String configJson, final String callbackId) {
            runAsync(new Runnable() {
                @Override
                public void run() {
                    final String result = doTranslate(text);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (webView == null) return;
                            webView.evaluateJavascript("window.__nativeCb('" + callbackId + "', " + JSONObject.quote(result) + ")", null);
                        }
                    });
                }
            });
        }

        /**
         * 系统分享：把一张或多张 base64 图片保存到相册后，用系统分享面板发出。
         * imagesJson: ["data:image/png;base64,...", ...]  text: 附带文案
         */
        @JavascriptInterface
        public void shareImages(final String imagesJson, final String text) {
            runAsync(new Runnable() {
                @Override
                public void run() {
                    final ArrayList<Uri> uris = saveImagesToGallery(imagesJson);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (uris == null || uris.isEmpty()) return;
                                Intent intent;
                                if (uris.size() == 1) {
                                    intent = new Intent(Intent.ACTION_SEND);
                                    intent.setType("image/*");
                                    intent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                                } else {
                                    intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
                                    intent.setType("image/*");
                                    intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                                }
                                if (text != null && text.length() > 0) intent.putExtra(Intent.EXTRA_TEXT, text);
                                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                                startActivity(Intent.createChooser(intent, "分享到"));
                            } catch (Exception ignored) {}
                        }
                    });
                }
            });
        }

        /**
         * 用系统浏览器打开外部链接（购买页等）。
         * 只在 WebView 内打开会导致 Steam 等站点登录/支付受限，故交给系统。
         */
        @JavascriptInterface
        public void openUrl(String url) {
            if (url == null) return;
            String u = url.trim();
            if (!(u.startsWith("http://") || u.startsWith("https://"))) return;
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (Exception ignored) {}
        }
    }

    private void runAsync(Runnable r) {
        new Thread(r).start();
    }

    // ------------------------------------------------------------------
    // Steam 搜索 / 详情
    // ------------------------------------------------------------------
    private String doSteamSearch(String keyword) throws Exception {
        String url = "https://store.steampowered.com/api/storesearch/?term=" + urlEncode(keyword) + "&l=schinese&cc=cn";
        String body = httpGet(url);
        if (body == null) return null;
        JSONObject root = new JSONObject(body);
        JSONArray items = root.optJSONArray("items");
        JSONArray out = new JSONArray();
        if (items != null) {
            int n = Math.min(items.length(), 6);
            for (int i = 0; i < n; i++) {
                JSONObject it = items.getJSONObject(i);
                JSONObject o = new JSONObject();
                o.put("type", "steam");
                o.put("appid", it.optString("id"));
                o.put("name", it.optString("name"));
                o.put("thumb", it.optString("tiny_image"));
                out.put(o);
            }
        }
        JSONObject res = new JSONObject();
        res.put("source", "steam");
        res.put("items", out);
        return res.toString();
    }

    private String doSteamDetail(String appid) throws Exception {
        String url = "https://store.steampowered.com/api/appdetails?appids=" + appid + "&l=schinese&cc=cn";
        String body = httpGet(url);
        if (body == null) return null;
        JSONObject root = new JSONObject(body);
        JSONObject data = root.optJSONObject(appid);
        if (data == null) data = root.optJSONObject(String.valueOf(appid));
        if (data == null) return null;
        data = data.optJSONObject("data");
        if (data == null) return null;

        String name = data.optString("name");
        String intro = stripHtml(data.optString("short_description"));
        JSONArray devs = data.optJSONArray("developers");
        String dev = (devs != null && devs.length() > 0) ? devs.getString(0) : "";
        JSONObject rel = data.optJSONObject("release_date");
        String year = rel != null ? extractYear(rel.optString("date")) : "";

        // 封面：4 个地址并发竞速，谁先成功用谁（避免串行等待导致几十秒卡顿）
        String cover = downloadCoverFast(appid);

        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("dev", dev);
        o.put("year", year);
        o.put("intro", intro);
        o.put("cover", cover != null ? cover : "");
        return o.toString();
    }

    // ------------------------------------------------------------------
    // VNDB 兜底搜索
    // ------------------------------------------------------------------
    private String doVndbSearch(String keyword) throws Exception {
        JSONObject req = new JSONObject();
        JSONArray filters = new JSONArray();
        filters.put("search").put("=").put(keyword);
        req.put("filters", filters);
        req.put("fields", "title,alttitle,image.url,description,released,developers.name");
        req.put("results", 6);
        String body = httpPostJson("https://api.vndb.org/kana/vn", req.toString());
        if (body == null) return null;
        JSONObject root = new JSONObject(body);
        JSONArray results = root.optJSONArray("results");
        JSONArray out = new JSONArray();
        if (results != null) {
            for (int i = 0; i < results.length(); i++) {
                JSONObject v = results.getJSONObject(i);
                String alt = v.optString("alttitle");
                String cn = extractChinese(alt);
                String title = v.optString("title");
                JSONObject o = new JSONObject();
                o.put("type", "vndb");
                o.put("vndbId", v.optString("id"));
                o.put("name", (cn != null && cn.length() > 0) ? cn : title);
                o.put("title", title);
                o.put("year", extractYear(v.optString("released")));
                o.put("intro", truncate(stripHtml(v.optString("description")), 180));
                JSONArray devs = v.optJSONArray("developers");
                o.put("dev", (devs != null && devs.length() > 0) ? devs.getJSONObject(0).optString("name") : "");
                JSONObject img = v.optJSONObject("image");
                o.put("cover", img != null ? img.optString("url") : "");
                out.put(o);
            }
        }
        JSONObject res = new JSONObject();
        res.put("source", "vndb");
        res.put("items", out);
        return res.toString();
    }

    // ------------------------------------------------------------------
    // 翻译（免 Key：Google 免费端点 + MyMemory 兜底 + 结构化错误）
    // ------------------------------------------------------------------
    /**
     * 返回结构化 JSON 字符串（永不返回 null）：
     *   成功 -> {"ok":true,"text":"译文"}
     *   失败 -> {"ok":false,"code":"...","msg":"给用户看的中文原因"}
     */
    private String doTranslate(String text) {
        if (text == null || text.trim().length() == 0) {
            return jsonError("empty", "简介内容为空");
        }
        // 主：Google 翻译免费端点（无需 Key）
        try {
            String t = googleFreeTranslate(text.trim());
            if (t != null && t.trim().length() > 0) {
                return jsonOk(t.trim());
            }
        } catch (Exception ignored) {}
        // 备：MyMemory 免费接口（无需 Key）
        try {
            String t = myMemoryTranslate(text.trim());
            if (t != null && t.trim().length() > 0) {
                return jsonOk(t.trim());
            }
        } catch (Exception ignored) {}
        return jsonError("network", "翻译暂时不可用，请检查网络后重试");
    }

    /** Google translate 非官方免费端点：GET translate_a/single?client=gtx */
    private String googleFreeTranslate(String text) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=zh-CN&dt=t&q=" + urlEncode(text);
        String body = httpGet(url);
        if (body == null || body.length() == 0) return null;
        // 返回形如 [[["译文","原文",null,null,10]],null,"en"]，取第一个数组里所有片段拼接
        JSONArray root = new JSONArray(body);
        JSONArray segs = root.optJSONArray(0);
        if (segs == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segs.length(); i++) {
            JSONArray seg = segs.optJSONArray(i);
            if (seg != null && seg.length() > 0) {
                String piece = seg.optString(0);
                if (piece != null) sb.append(piece);
            }
        }
        return sb.toString();
    }

    /** MyMemory 免费接口兜底 */
    private String myMemoryTranslate(String text) throws Exception {
        String q = text.length() > 480 ? text.substring(0, 480) : text;
        String url = "https://api.mymemory.translated.net/get?q=" + urlEncode(q) + "&langpair=en|zh-CN";
        String body = httpGet(url);
        if (body == null || body.length() == 0) return null;
        JSONObject root = new JSONObject(body);
        JSONObject data = root.optJSONObject("responseData");
        String t = data != null ? data.optString("translatedText", "") : "";
        if (t == null || t.length() == 0 || t.contains("MYMEMORY")) return null;
        return t;
    }

    private String jsonOk(String text) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("text", text);
            return o.toString();
        } catch (Exception e) {
            return "{\"ok\":true,\"text\":\"\"}";
        }
    }

    private String readError(HttpURLConnection conn) {
        try {
            InputStream es = conn.getErrorStream();
            if (es == null) return "";
            return readAll(es);
        } catch (Exception e) {
            return "";
        }
    }

    private String extractErrorCode(String body) {
        if (body == null) return "";
        Matcher m = Pattern.compile("\"code\"\\s*:\\s*\"?(\\d+)\"?").matcher(body);
        return m.find() ? m.group(1) : "";
    }

    private String jsonError(String code, String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", false);
            o.put("code", code);
            o.put("msg", msg);
            return o.toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"code\":\"unknown\",\"msg\":\"翻译失败\"}";
        }
    }

    /** 把前端传来的 base64 图片存进相册，返回 content Uri 列表 */
    private ArrayList<Uri> saveImagesToGallery(String imagesJson) {
        ArrayList<Uri> uris = new ArrayList<Uri>();
        try {
            JSONArray arr = new JSONArray(imagesJson == null ? "[]" : imagesJson);
            for (int i = 0; i < arr.length(); i++) {
                String dataUrl = arr.optString(i);
                int comma = dataUrl.indexOf(',');
                if (comma < 0) continue;
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.NO_WRAP);
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bmp == null) continue;
                String name = "GamePoster_" + System.currentTimeMillis() + "_" + i + ".png";
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) continue;
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os != null) {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                    os.flush();
                    os.close();
                }
                uris.add(uri);
                bmp.recycle();
            }
        } catch (Exception e) {
            // 出错就返回已保存的部分
        }
        return uris;
    }

    private void fail(JSONObject o, String code, String msg) {
        putSafe(o, "ok", false);
        putSafe(o, "code", code);
        putSafe(o, "msg", msg);
    }

    private void putSafe(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------
    // HTTP 工具
    // ------------------------------------------------------------------
    private String httpGet(String url) throws Exception {
        HttpURLConnection conn = open(url);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36");
        int code = conn.getResponseCode();
        if (code != 200) return null;
        return readAll(conn.getInputStream());
    }

    private String httpPostJson(String url, String json) throws Exception {
        HttpURLConnection conn = open(url);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36");
        conn.setDoOutput(true);
        conn.getOutputStream().write(json.getBytes("UTF-8"));
        int code = conn.getResponseCode();
        if (code != 200) return null;
        return readAll(conn.getInputStream());
    }

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8000);     // 连接 8 秒（原 15 秒）
        conn.setReadTimeout(12000);       // 读取 12 秒（原 20 秒）
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    // 封面专用短超时连接（并发竞速时用，避免单个慢地址拖全局）
    private HttpURLConnection openCover(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(9000);
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    /** 4 个封面地址并发下载，取最先成功且体积合理的一张 */
    private String downloadCoverFast(final String appid) {
        final String[] urls = {
            "https://cdn.cloudflare.steamstatic.com/steam/apps/" + appid + "/library_600x900_2x.jpg",
            "https://cdn.cloudflare.steamstatic.com/steam/apps/" + appid + "/library_600x900.jpg",
            "https://cdn.cloudflare.steamstatic.com/steam/apps/" + appid + "/header_schinese.jpg",
            "https://cdn.cloudflare.steamstatic.com/steam/apps/" + appid + "/header.jpg"
        };
        // 用优先级模拟：竖版 2x 优先，但并发拉取，谁先到且有效用谁
        java.util.List<Future<String>> fs = new java.util.ArrayList<Future<String>>();
        for (int i = 0; i < urls.length; i++) {
            final String u = urls[i];
            fs.add(searchPool.submit(new Callable<String>() {
                public String call() { return downloadToBase64(u, true); }
            }));
        }
        // 最多等 10 秒，按优先级顺序 pick（优先高质量竖版）
        long deadline = System.currentTimeMillis() + 10000;
        for (int i = 0; i < fs.size(); i++) {
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0) break;
            try {
                String b = fs.get(i).get(remain, TimeUnit.MILLISECONDS);
                if (b != null && b.length() > 2000) return b;
            } catch (Exception ignored) {}
        }
        // 兜底：再扫一遍其它 future（可能低质量图先到）
        for (int i = 0; i < fs.size(); i++) {
            try {
                String b = fs.get(i).get(200, TimeUnit.MILLISECONDS);
                if (b != null && b.length() > 2000) return b;
            } catch (Exception ignored) {}
        }
        for (Future<String> f : fs) f.cancel(true);
        return null;
    }

    private String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) baos.write(buf, 0, n);
        in.close();
        return baos.toString("UTF-8");
    }

    private String downloadToBase64(String url) {
        return downloadToBase64(url, false);
    }

    // fast=true 用短超时连接（封面并发竞速）
    private String downloadToBase64(String url, boolean fast) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = fast ? openCover(url) : open(url);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36");
            int code = conn.getResponseCode();
            if (code != 200) return null;
            in = conn.getInputStream();
            Bitmap bmp = BitmapFactory.decodeStream(in);
            if (bmp == null) return null;
            // 压缩到宽 640，控制 localStorage 体积
            int w = bmp.getWidth(), h = bmp.getHeight();
            int targetW = 640;
            if (w > targetW) {
                int targetH = (int) ((long) h * targetW / w);
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true);
                if (scaled != bmp) bmp.recycle();
                bmp = scaled;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos);
            byte[] bytes = baos.toByteArray();
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) { try { in.close(); } catch (Exception ignored) {} }
            if (conn != null) { try { conn.disconnect(); } catch (Exception ignored) {} }
        }
    }

    // ------------------------------------------------------------------
    // 文本处理工具
    // ------------------------------------------------------------------
    private String urlEncode(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    private String stripHtml(String s) {
        if (s == null) return "";
        return s.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max) + "…";
    }

    private String extractYear(String s) {
        if (s == null) return "";
        Matcher m = Pattern.compile("(\\d{4})").matcher(s);
        return m.find() ? m.group(1) : "";
    }

    private String extractChinese(String s) {
        if (s == null) return null;
        Matcher m = Pattern.compile("[\\u4e00-\\u9fff＊☆・·]{2,}").matcher(s);
        return m.find() ? m.group() : null;
    }

    // ------------------------------------------------------------------
    // 返回手势 / 文件选择
    // ------------------------------------------------------------------
    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST) {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                // 多选：相册返回 ClipData
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) {
                    int n = clip.getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) results[i] = clip.getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    // 单选：返回单个 Uri
                    results = new Uri[]{ data.getData() };
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // 返回键 / 返回手势：优先交给网页关闭弹窗或抽屉
        webView.evaluateJavascript("window.__onBack ? window.__onBack() : false", value -> {
            boolean handled = "true".equals(value);
            if (!handled) {
                finish();
            }
        });
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
