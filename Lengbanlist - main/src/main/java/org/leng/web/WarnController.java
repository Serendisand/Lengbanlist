package org.leng.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.leng.Lengbanlist;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

public class WarnController extends WebController {

    public WarnController(Lengbanlist plugin, WebAuthManager authManager) {
        super(plugin, authManager);
    }

    @Override
    public void registerRoutes(HttpServer server) {
        server.createContext("/api/warn", this::handleWarn);
    }

    private void handleWarn(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            WebResponse.sendError(exchange, 405, "仅支持 POST");
            return;
        }
        if (!requireAuth(exchange) || !requireFeature(exchange, "warn")) return;

        try {
            JsonObject json = JsonParser.parseString(WebResponse.readBody(exchange)).getAsJsonObject();
            String target = json.get("target").getAsString();
            if (target == null || target.isBlank()) {
                WebResponse.sendError(exchange, 400, "target 不能为空");
                return;
            }
            String reason = json.has("reason") ? json.get("reason").getAsString() : "管理员操作";
            boolean isIp = org.leng.util.IpPatternMatcher.looksLikeIp(target);
            String normalized = isIp ? org.leng.util.IpPatternMatcher.normalizeIpOrCidr(target) : null;
            if (isIp && normalized == null) {
                WebResponse.sendError(exchange, 400, "无效的 IP 或 CIDR 格式");
                return;
            }
            final String finalTarget = normalized != null ? normalized : target;
            String staff = authManager.resolveActor(extractToken(exchange));
            final String finalStaff = staff;

            AtomicReference<String> outcome = new AtomicReference<>("ok");
            boolean completed = runSync(exchange, () -> {
                boolean allowed = isIp
                        ? plugin.getPunishmentGate().canPunishIpTarget(
                                plugin.getPunishmentGate().getWebOperatorPriority(), finalTarget)
                        : plugin.getPunishmentGate().canPunish(
                                plugin.getPunishmentGate().getWebOperatorPriority(), finalTarget);
                if (!allowed) {
                    outcome.set("403");
                    return;
                }
                if (!plugin.getWarnManager().warnPlayer(finalTarget, finalStaff, reason)) {
                    outcome.set("db");
                }
            });
            if (!completed) return;
            if ("403".equals(outcome.get())) {
                WebResponse.sendError(exchange, 403, "目标权重高于操作者,无法执行");
                return;
            }
            if ("db".equals(outcome.get())) {
                WebResponse.sendError(exchange, 500, "警告写入失败，请稍后重试");
                return;
            }

            JsonObject result = new JsonObject();
            result.addProperty("success", true);
            result.addProperty("message", finalTarget + " 已被警告");
            WebResponse.sendJson(exchange, 200, result.toString());
        } catch (IOException e) {
            WebResponse.sendError(exchange, 413, e.getMessage());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 400, "警告失败: " + e.getMessage());
        }
    }
}
