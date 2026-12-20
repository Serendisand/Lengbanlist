package org.leng.web;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.leng.Lengbanlist;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class WebServer {

    private final Lengbanlist plugin;
    private HttpServer server;
    private ExecutorService executor;
    private WebAuthManager authManager;
    private volatile boolean running;

    /** jar 内静态资源在运行期不会变化，首次读取后缓存，避免每个请求都解压 jar。 */
    private final Map<String, byte[]> resourceCache = new ConcurrentHashMap<>();

    /** 所有控制器的接口共用一份限流计数：按 IP 统计，避免每个控制器各算各的。 */
    private final RateLimiter rateLimiter = new RateLimiter();

    public WebServer(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    public boolean start() {
        if (running) return true;
        try {
            String host = plugin.getConfig().getString("web.host", "127.0.0.1");
            int port = plugin.getConfig().getInt("web.port", 8080);
            String secret = plugin.getConfig().getString("web.jwt-secret", "change-this-to-a-random-secret-key");
            String username = plugin.getConfig().getString("web.admin-username", "admin");
            String password = plugin.getConfig().getString("web.admin-password", "lban123");
            if (!validateWebCredentials(secret, password)) {
                return false;
            }

            if (authManager == null) {
                authManager = new WebAuthManager(secret, username, password);
            } else {
                authManager.reload(secret, username, password);
            }
            server = HttpServer.create(new InetSocketAddress(host, port), 64);
            executor = Executors.newFixedThreadPool(Math.max(4, Runtime.getRuntime().availableProcessors() * 2));
            server.setExecutor(executor);

            registerControllers(server);

            server.createContext("/appeal", this::handleAppealPage);
            server.createContext("/", this::handleStatic);

            server.start();
            running = true;
            String displayHost = host.equals("0.0.0.0") ? "本机IP" : host;
            plugin.getLogger().info("Web管理面板已启动: http://" + displayHost + ":" + port);
            if (host.equals("0.0.0.0") || host.equals("127.0.0.1")) {
                plugin.getLogger().info("绑定到 " + host + "，可从 http://localhost:" + port + " 访问");
            }
            plugin.getLogger().warning("安全提醒：Web 管理面板使用明文 HTTP，登录密码与登录令牌在网络上明文传输。请勿在不可信网络使用，并确保 web.host 未绑定到公网地址。");
            return true;
        } catch (Exception e) {
            plugin.getLogger().severe("Web管理面板启动失败: " + e.getMessage());
            if (server != null) {
                try {
                    server.stop(0);
                } catch (Exception ignored) {
                }
                server = null;
            }
            if (executor != null) {
                executor.shutdownNow();
                executor = null;
            }
            running = false;
            return false;
        }
    }

    public void stop() {
        if (server != null) {
            server.stop(1);
            server = null;
            if (executor != null) {
                executor.shutdown();
                try {
                    if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                        executor.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    executor.shutdownNow();
                    Thread.currentThread().interrupt();
                }
                executor = null;
            }
            running = false;
            plugin.getLogger().info("Web管理面板已关闭");
        }
    }

    public void reloadAuth() {
        if (authManager == null) return;
        String secret = plugin.getConfig().getString("web.jwt-secret", "change-this-to-a-random-secret-key");
        String username = plugin.getConfig().getString("web.admin-username", "admin");
        String password = plugin.getConfig().getString("web.admin-password", "lban123");
        authManager.reload(secret, username, password);
        applyRateLimitConfig();
        plugin.getLogger().info("Web 鉴权配置已刷新（已登出的 token 保持失效，已签发的 token 仍按原有效期有效）");
    }

    private void applyRateLimitConfig() {
        int maxRequests = plugin.getConfig().getInt("web.rate-limit.max-requests", 120);
        long windowSeconds = plugin.getConfig().getLong("web.rate-limit.window-seconds", 60L);
        rateLimiter.reload(maxRequests, windowSeconds * 1000L);
    }

    public WebAuthManager getAuthManager() {
        return authManager;
    }

    private boolean validateWebCredentials(String secret, String password) {
        boolean defaultSecret = "change-this-to-a-random-secret-key".equals(secret);
        boolean defaultPassword = "lban123".equals(password) || "admin123".equals(password);
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32 || defaultSecret) {
            plugin.getLogger().severe("Web管理面板启动失败：web.jwt-secret 必须改为至少 32 字节的随机密钥。");
            return false;
        }
        if (password == null || password.trim().isEmpty() || defaultPassword) {
            plugin.getLogger().severe("Web管理面板启动失败：web.admin-password 不能使用默认密码。");
            return false;
        }
        return true;
    }

    public boolean isRunning() {
        return running;
    }

    private void registerControllers(HttpServer server) {
        applyRateLimitConfig();
        register(new AuthController(plugin, authManager), server);
        register(new BanController(plugin, authManager), server);
        register(new MuteController(plugin, authManager), server);
        register(new WarnController(plugin, authManager), server);
        register(new PlayerController(plugin, authManager), server);
        register(new AuditController(plugin, authManager), server);
        register(new ReportController(plugin, authManager), server);
        register(new ThemeController(plugin, authManager), server);
        register(new AdminController(plugin, authManager), server);
        register(new ExportController(plugin, authManager), server);
        register(new StatsController(plugin, authManager), server);
        register(new AppealController(plugin, authManager), server);
    }

    private void register(WebController controller, HttpServer server) {
        controller.setRateLimiter(rateLimiter);
        controller.registerRoutes(server);
    }

    private void handleStatic(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            WebResponse.applyCorsHeaders(exchange, plugin);
            WebResponse.handleOptions(exchange);
            return;
        }
        try {
            String path = exchange.getRequestURI().getPath();
            if (path == null || path.equals("/")) path = "/index.html";
            // 只允许 jar 内的直系资源路径。.. 与反斜杠没有合法用途，
            // 放行会让 classpath 查找跑到 web/ 外面去。
            if (path.contains("..") || path.indexOf('\\') >= 0) {
                WebResponse.sendError(exchange, 404, "资源不存在");
                return;
            }

            String resourcePath = "web" + path;
            byte[] bytes = resourceBytes(resourcePath);
            if (bytes != null) {
                exchange.getResponseHeaders().set("Content-Type", getMimeType(path));
                // 面板是管理界面，禁止被第三方页面套 iframe，也禁止浏览器猜 MIME。
                exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
                return;
            }

            if (path.startsWith("/api/")) {
                WebResponse.sendError(exchange, 404, "接口不存在");
                return;
            }
            JsonObject info = new JsonObject();
            info.addProperty("name", "Lengbanlist Web API");
            info.addProperty("version", plugin.getPluginVersion());
            info.addProperty("login", "POST /api/login 获取token");
            info.addProperty("usage", "在请求头加 Authorization: Bearer <token> 调用其他接口");
            WebResponse.sendJson(exchange, 200, info.toString());
        } catch (IOException e) {
            WebResponse.sendError(exchange, 500, "静态资源读取失败");
        }
    }

    private void handleAppealPage(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            WebResponse.applyCorsHeaders(exchange, plugin);
            WebResponse.handleOptions(exchange);
            return;
        }
        try {
            byte[] bytes = resourceBytes("web/appeal.html");
            if (bytes == null) {
                WebResponse.sendError(exchange, 404, "申诉页不存在");
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        } catch (IOException e) {
            WebResponse.sendError(exchange, 500, "申诉页读取失败");
        } finally {
            exchange.close();
        }
    }

    private byte[] resourceBytes(String resourcePath) {
        byte[] cached = resourceCache.get(resourcePath);
        if (cached != null) {
            return cached;
        }
        try (InputStream stream = plugin.getResource(resourcePath)) {
            if (stream == null) {
                return null;
            }
            byte[] bytes = stream.readAllBytes();
            resourceCache.put(resourcePath, bytes);
            return bytes;
        } catch (IOException e) {
            plugin.getLogger().warning("读取 Web 静态资源失败: " + resourcePath);
            return null;
        }
    }

    private String getMimeType(String path) {
        if (path.endsWith(".html")) return "text/html; charset=UTF-8";
        if (path.endsWith(".css")) return "text/css; charset=UTF-8";
        if (path.endsWith(".js")) return "application/javascript; charset=UTF-8";
        if (path.endsWith(".cur")) return "image/x-win-bitmap";
        if (path.endsWith(".ani")) return "application/x-win-bitmap";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".jpg") || path.endsWith(".jpeg")) return "image/jpeg";
        if (path.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }
}
