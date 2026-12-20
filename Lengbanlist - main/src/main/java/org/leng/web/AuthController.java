package org.leng.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.leng.Lengbanlist;

import java.io.IOException;

public class AuthController extends WebController {

    private final LoginAttemptGuard loginGuard;

    public AuthController(Lengbanlist plugin, WebAuthManager authManager) {
        super(plugin, authManager);
        boolean enabled = plugin.getConfig().getBoolean("web.login-protection.enabled", true);
        int maxFailures = plugin.getConfig().getInt("web.login-protection.max-failures", 5);
        long windowSeconds = plugin.getConfig().getLong("web.login-protection.window-seconds", 300L);
        long lockoutSeconds = plugin.getConfig().getLong("web.login-protection.lockout-seconds", 300L);
        this.loginGuard = new LoginAttemptGuard(enabled, maxFailures,
                windowSeconds * 1000L, lockoutSeconds * 1000L);
    }

    @Override
    public void registerRoutes(HttpServer server) {
        server.createContext("/api/login", this::handleLogin);
        server.createContext("/api/logout", this::handleLogout);
    }

    private void handleLogin(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            WebResponse.sendError(exchange, 405, "仅支持 POST");
            return;
        }
        if (!checkRateLimit(exchange)) return;
        String ip = remoteIp(exchange);
        long lockedMillis = loginGuard.lockedForMillis(ip, System.currentTimeMillis());
        if (lockedMillis > 0L) {
            long retryAfter = Math.max(1L, (lockedMillis + 999L) / 1000L);
            exchange.getResponseHeaders().set("Retry-After", String.valueOf(retryAfter));
            WebResponse.sendError(exchange, 429, "登录失败次数过多，请 " + retryAfter + " 秒后再试");
            return;
        }
        try {
            JsonObject json = JsonParser.parseString(WebResponse.readBody(exchange)).getAsJsonObject();
            String username = json.get("username").getAsString();
            String token = authManager.login(username, json.get("password").getAsString());
            if (token == null) {
                loginGuard.recordFailure(ip, System.currentTimeMillis());
                WebResponse.sendError(exchange, 401, "用户名或密码错误");
                return;
            }
            loginGuard.recordSuccess(ip);
            WebResponse.sendJson(exchange, 200, gson.toJson(new LoginResponse(token, username)));
        } catch (IOException e) {
            WebResponse.sendError(exchange, 413, e.getMessage());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 400, "请求格式错误");
        }
    }

    private void handleLogout(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!requireAuth(exchange)) return;
        String token = extractToken(exchange);
        authManager.revokeToken(token);
        JsonObject result = new JsonObject();
        result.addProperty("success", true);
        result.addProperty("message", "已退出登录");
        WebResponse.sendJson(exchange, 200, result.toString());
    }

    private static class LoginResponse {
        private final String token;
        private final String username;
        LoginResponse(String token, String username) {
            this.token = token;
            this.username = username;
        }
    }
}
