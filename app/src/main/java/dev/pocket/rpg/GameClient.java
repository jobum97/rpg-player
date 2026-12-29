package dev.pocket.rpg;

import android.net.Uri;
import android.webkit.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

final class GameClient extends WebViewClient {
    private static final Pattern HEAD = Pattern.compile("<head\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private final GameTree game;
    private final Saves saves;
    private final String host, runtime;
    private final PlayerActivity owner;

    GameClient(PlayerActivity owner, GameTree game, Saves saves, String host, String runtime) {
        this.owner = owner;
        this.game = game;
        this.saves = saves;
        this.host = host;
        this.runtime = runtime;
    }

    @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        return true;
    }

    @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        owner.renderFailed();
        return true;
    }

    private static String mime(String path) {
        String ext = path.substring(path.lastIndexOf('.') + 1);
        switch (ext) {
            case "html": return "text/html";
            case "js": case "mjs": return "application/javascript";
            case "json": return "application/json";
            case "css": return "text/css";
            case "wasm": return "application/wasm";
            case "ogg": case "oga": return "audio/ogg";
            case "webm": return "video/webm";
            case "mp4": return "video/mp4";
            case "m4a": return "audio/mp4";
            case "mp3": return "audio/mpeg";
            case "wav": return "audio/wav";
            case "ttf": return "font/ttf";
            case "otf": return "font/otf";
            case "woff": return "font/woff";
            case "woff2": return "font/woff2";
            default:
                String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                return type == null ? "application/octet-stream" : type;
        }
    }

    private WebResourceResponse error(int code, String reason, Map<String,String> headers) {
        return new WebResourceResponse("text/plain", "UTF-8", code, reason, headers, new ByteArrayInputStream(new byte[0]));
    }

    @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        Uri url = request.getUrl();
        Map<String,String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Content-Security-Policy", "default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'; "
            + "frame-src 'none'; object-src 'none'; base-uri 'self'; form-action 'none'; worker-src 'self' blob:");
        if (!"https".equals(url.getScheme()) || !host.equals(url.getAuthority()) ||
            !("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))) {
            return error(403, "Forbidden", headers);
        }
        String path = url.getPath();
        try {
            path = game.resourcePath(path);
            String key = Paths.key(path);
            if (request.isForMainFrame() && !key.equals("index.html")) return error(403, "Forbidden", headers);
            if (key.equals("__pocket__/babel.min.js")) {
                InputStream data = "HEAD".equals(request.getMethod()) ? new ByteArrayInputStream(new byte[0])
                    : owner.getAssets().open("babel/babel.min.js");
                return new WebResourceResponse("application/javascript","UTF-8",200,"OK",headers,data);
            }
            File local = saves.existing(path);
            if (local != null && local.isDirectory() && !Saves.isSave(path)) local = null;
            GameTree.Entry entry = local == null ? game.webResource(path) : null;
            if (local != null ? !local.isFile() : entry == null || entry.dir) throw new FileNotFoundException();
            boolean head = "HEAD".equals(request.getMethod());
            if (key.equals("index.html")) {
                String html = entry.text(4 << 20);
                Matcher m = HEAD.matcher(html);
                int position = m.find() ? m.end() : Math.max(0, html.indexOf('>') + 1);
                String body = html.substring(0, position) + "<script>" + runtime + "</script>" + html.substring(position);
                return new WebResourceResponse("text/html", "UTF-8", 200, "OK", headers,
                    new ByteArrayInputStream(head ? new byte[0] : body.getBytes(StandardCharsets.UTF_8)));
            }
            long length = local == null ? entry.size : local.length();
            String header = null;
            for (Map.Entry<String,String> h : request.getRequestHeaders().entrySet())
                if (h.getKey().equalsIgnoreCase("Range")) header = h.getValue();
            long[] range = Paths.range(header, length);
            if (length >= 0) headers.put("Accept-Ranges", "bytes");
            if (range != null && range.length == 0) {
                headers.put("Content-Range", "bytes */" + length);
                return error(416, "Range Not Satisfiable", headers);
            }
            InputStream data = head ? new ByteArrayInputStream(new byte[0]) :
                local != null ? new FileInputStream(local) : entry.open();
            if (range != null) {
                headers.put("Content-Range", "bytes " + range[0] + "-" + range[1] + "/" + length);
                length = range[1] - range[0] + 1;
                if (!head) data = Paths.slice(data, range[0], length);
            }
            if (length >= 0) headers.put("Content-Length", Long.toString(length));
            String type = mime(local == null ? Paths.key(entry.name) : key);
            String encoding = type.startsWith("text/") || type.contains("javascript") || type.endsWith("/json") ? "UTF-8" : null;
            return new WebResourceResponse(type, encoding, range == null ? 200 : 206,
                range == null ? "OK" : "Partial Content", headers, data);
        } catch (Exception e) {
            if (!"favicon.ico".equals(path)) owner.note("파일을 열 수 없음  " + path);
            return error(404, "Not Found", headers);
        }
    }
}
