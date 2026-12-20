package org.leng.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.leng.Lengbanlist;
import org.leng.integration.ThemeManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

public class ThemeController extends WebController {

    public ThemeController(Lengbanlist plugin, WebAuthManager authManager) {
        super(plugin, authManager);
    }

    @Override
    public void registerRoutes(HttpServer server) {
        server.createContext("/api/theme", this::handleTheme);
        server.createContext("/api/theme/upload", this::handleThemeUpload);

        server.createContext("/api/theme/file", this::handleThemeFile);
    }

    private void handleTheme(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!requireAuth(exchange)) return;

        ThemeManager theme = plugin.getThemeManager();
        try {
            if ("GET".equals(exchange.getRequestMethod())) {
                if (theme.isBingBackgroundStale()) {
                    theme.refreshBingBackgroundAsync();
                }
                JsonObject result = new JsonObject();
                result.addProperty("background_type", theme.getBackgroundType());
                result.addProperty("background_url", theme.getBackgroundUrl());
                result.addProperty("background_file", theme.getBackgroundFile());
                result.addProperty("served_url", servedBackgroundUrl(theme));
                JsonArray hidden = new JsonArray();
                for (String b : theme.getHiddenButtons()) hidden.add(b);
                result.add("hidden_buttons", hidden);
                JsonArray allButtons = new JsonArray();
                for (String b : ThemeManager.ALL_BUTTONS) allButtons.add(b);
                result.add("all_buttons", allButtons);
                WebResponse.sendJson(exchange, 200, result.toString());
                return;
            }
            if ("POST".equals(exchange.getRequestMethod())) {
                JsonObject json = JsonParser.parseString(WebResponse.readBody(exchange)).getAsJsonObject();
                if (json.has("background_url")) {
                    if (!theme.setBackgroundUrl(json.get("background_url").getAsString())) {
                        WebResponse.sendError(exchange, 400, "背景地址只支持 http(s) 链接，且不能包含引号或括号");
                        return;
                    }
                }

                if (json.has("background_file")) {
                    String file = json.get("background_file").getAsString();
                    if (!file.isEmpty()) {
                        java.io.File candidate = new java.io.File(theme.getWebAssetsDir(), file);
                        if (!ThemeManager.isSafeBackgroundFile(file) || !candidate.isFile()) {
                            WebResponse.sendError(exchange, 400, "背景文件不存在或文件名不合法");
                            return;
                        }
                    }
                    if (!theme.setBackgroundFile(file)) {
                        WebResponse.sendError(exchange, 400, "背景文件名不合法");
                        return;
                    }
                }
                if (json.has("reset_background") && json.get("reset_background").getAsBoolean()) {
                    theme.resetBackground();
                }
                if (json.has("hidden_buttons")) {
                    Set<String> buttons = new HashSet<>();
                    for (var el : json.getAsJsonArray("hidden_buttons")) {
                        buttons.add(el.getAsString());
                    }
                    theme.setHiddenButtons(buttons);
                }
                JsonObject result = new JsonObject();
                result.addProperty("success", true);
                result.addProperty("message", "主题已更新");
                WebResponse.sendJson(exchange, 200, result.toString());
                return;
            }
            WebResponse.sendError(exchange, 405, "仅支持 GET/POST");
        } catch (IOException e) {
            WebResponse.sendError(exchange, 413, e.getMessage());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 400, "请求格式错误: " + e.getMessage());
        }
    }

    private void handleThemeUpload(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!requireAuth(exchange)) return;
        if (!"POST".equals(exchange.getRequestMethod())) {
            WebResponse.sendError(exchange, 405, "仅支持 POST");
            return;
        }

        String originalFilename = null;
        String disposition = exchange.getRequestHeaders().getFirst("Content-Disposition");
        if (disposition != null) {
            int idx = disposition.indexOf("filename=");
            if (idx > 0) {
                originalFilename = disposition.substring(idx + 9).trim().replace("\"", "");
            }
        }

        try {
            int maxBytes = (int) ThemeManager.MAX_UPLOAD_BYTES;
            byte[] buf = new byte[8192];
            int total = 0;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream is = exchange.getRequestBody()) {
                int n;
                while ((n = is.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) {
                        WebResponse.sendError(exchange, 413, "文件超过 5MB 上限");
                        return;
                    }
                    out.write(buf, 0, n);
                }
            }
            String saved = plugin.getThemeManager().saveBackgroundUpload(out.toByteArray(), originalFilename);
            JsonObject result = new JsonObject();
            result.addProperty("success", true);
            result.addProperty("filename", saved);
            WebResponse.sendJson(exchange, 200, result.toString());
        } catch (IOException e) {
            WebResponse.sendError(exchange, 400, "上传失败: " + e.getMessage());
        }
    }

    private void handleThemeFile(HttpExchange exchange) {
        try {
            String path = exchange.getRequestURI().getPath();
            String prefix = "/api/theme/file/";
            String filename = path != null && path.startsWith(prefix) ? path.substring(prefix.length()) : "";

            if (filename.isEmpty() || !filename.matches("[a-zA-Z0-9.\\-]+")) {
                WebResponse.sendError(exchange, 400, "非法文件名");
                return;
            }
            ThemeManager theme = plugin.getThemeManager();
            java.io.File file = new java.io.File(theme.getWebAssetsDir(), filename);

            java.io.File assetsRoot = theme.getWebAssetsDir().getCanonicalFile();
            java.io.File canonicalFile = file.getCanonicalFile();
            if (!canonicalFile.toPath().startsWith(assetsRoot.toPath())) {
                WebResponse.sendError(exchange, 400, "非法文件名");
                return;
            }
            if (!canonicalFile.exists()) {
                WebResponse.sendError(exchange, 404, "文件不存在");
                return;
            }
            String contentType = filename.endsWith(".png") ? "image/png"
                    : filename.endsWith(".webp") ? "image/webp"
                    : filename.endsWith(".gif") ? "image/gif"
                    : "image/jpeg";
            byte[] bytes = Files.readAllBytes(file.toPath());
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.getResponseHeaders().set("Cache-Control", "public, max-age=3600");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        } catch (IOException e) {
            WebResponse.sendError(exchange, 500, "读取失败");
        } finally {
            exchange.close();
        }
    }

    private String servedBackgroundUrl(ThemeManager theme) {
        switch (theme.getBackgroundType()) {
            case "url":
                return theme.getBackgroundUrl();
            case "upload":
                return "/api/theme/file/" + theme.getBackgroundFile();
            default:
                return theme.getBingBackgroundUrl();
        }
    }
}
