package org.leng.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.leng.Lengbanlist;
import org.leng.service.BanManager;
import org.leng.object.BanEntry;
import org.leng.object.BanIpEntry;
import org.leng.util.TimeFormats;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

public class BanController extends WebController {

    public BanController(Lengbanlist plugin, WebAuthManager authManager) {
        super(plugin, authManager);
    }

    @Override
    public void registerRoutes(HttpServer server) {
        server.createContext("/api/ban", this::handleBan);
        server.createContext("/api/unban", this::handleUnban);
        server.createContext("/api/bans", this::handleBanList);
        server.createContext("/api/ipbans", this::handleIpBanList);
    }

    private void handleBan(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            WebResponse.sendError(exchange, 405, "仅支持 POST");
            return;
        }
        if (!requireAuth(exchange)) return;

        try {
            JsonObject json = JsonParser.parseString(WebResponse.readBody(exchange)).getAsJsonObject();
            String target = json.get("target").getAsString();
            if (target == null || target.isBlank()) {
                WebResponse.sendError(exchange, 400, "target 不能为空");
                return;
            }
            String duration = json.has("duration") ? json.get("duration").getAsString() : "7d";
            String reason = json.has("reason") ? json.get("reason").getAsString() : "管理员操作";

            String staff = authManager.resolveActor(extractToken(exchange));
            final String finalStaff = staff;

            long durationMs = TimeFormats.parseTime(duration);
            if (durationMs <= 0) durationMs = TimeFormats.daysToMillis(7);
            long endTime = TimeFormats.calculateEndTime(durationMs);

            String feature = org.leng.util.IpPatternMatcher.looksLikeIp(target) ? "ban-ip" : "ban";
            if (!requireFeature(exchange, feature)) return;

            boolean isIp = org.leng.util.IpPatternMatcher.looksLikeIp(target);
            String resolvedTarget = target;
            if (isIp) {
                resolvedTarget = org.leng.util.IpPatternMatcher.normalizeIpOrCidr(target);
                if (resolvedTarget == null) {
                    WebResponse.sendError(exchange, 400, "无效的 IP 或 CIDR 格式");
                    return;
                }
            }
            final String finalTarget = resolvedTarget;

            AtomicReference<Boolean> permissionDenied = new AtomicReference<>(false);
            AtomicReference<BanManager.BanMutationResult> mutationResult =
                    new AtomicReference<>(BanManager.BanMutationResult.DATABASE_ERROR);
            boolean completed = runSync(exchange, () -> {
                if (!plugin.getPunishmentGate().canPunishIpTarget(plugin.getPunishmentGate().getWebOperatorPriority(), finalTarget)) {
                    permissionDenied.set(true);
                    return;
                }
                if (isIp) {
                    mutationResult.set(plugin.getBanManager().tryBanIp(
                            new BanIpEntry(finalTarget, finalStaff, endTime, reason, false), false));
                } else {
                    mutationResult.set(plugin.getBanManager().tryBanPlayer(
                            new BanEntry(finalTarget, finalStaff, endTime, reason, false), false));
                }
            });
            if (!completed) return;
            if (permissionDenied.get()) {
                WebResponse.sendError(exchange, 403, "目标权重高于操作者,无法执行");
                return;
            }
            if (WebResponse.sendMutationFailure(exchange, mutationResult.get(), finalTarget)) return;

            JsonObject result = new JsonObject();
            result.addProperty("success", true);
            result.addProperty("message", finalTarget + " 已被封禁,时长: " + TimeFormats.formatDuration(durationMs));
            WebResponse.sendJson(exchange, 200, result.toString());
        } catch (IOException e) {
            WebResponse.sendError(exchange, 413, e.getMessage());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 400, "封禁失败: " + e.getMessage());
        }
    }

    private void handleUnban(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            WebResponse.sendError(exchange, 405, "仅支持 POST");
            return;
        }
        if (!requireAuth(exchange)) return;

        try {
            JsonObject json = JsonParser.parseString(WebResponse.readBody(exchange)).getAsJsonObject();
            String target = json.get("target").getAsString();
            if (target == null || target.isBlank()) {
                WebResponse.sendError(exchange, 400, "target 不能为空");
                return;
            }
            String staff = authManager.resolveActor(extractToken(exchange));
            boolean isIp = org.leng.util.IpPatternMatcher.looksLikeIp(target);
            String resolvedTarget = target;
            if (isIp) {
                resolvedTarget = org.leng.util.IpPatternMatcher.normalizeIpOrCidr(target);
                if (resolvedTarget == null) {
                    WebResponse.sendError(exchange, 400, "无效的 IP 或 CIDR 格式");
                    return;
                }
            }
            final String finalTarget = resolvedTarget;

            if (!requireFeature(exchange, "unban")) return;

            AtomicReference<BanManager.BanMutationResult> result = new AtomicReference<>();
            boolean completed = runSync(exchange, () -> {
                if (isIp) {
                    result.set(plugin.getBanManager().tryUnbanIp(finalTarget, staff, false));
                } else {
                    result.set(plugin.getBanManager().tryUnbanPlayer(finalTarget, staff, false));
                }
            });
            if (!completed) return;
            if (WebResponse.sendMutationFailure(exchange, result.get(), finalTarget)) return;

            JsonObject resp = new JsonObject();
            resp.addProperty("success", true);
            resp.addProperty("message", finalTarget + " 已被解封");
            WebResponse.sendJson(exchange, 200, resp.toString());
        } catch (IOException e) {
            WebResponse.sendError(exchange, 413, e.getMessage());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 400, "解封失败: " + e.getMessage());
        }
    }

    private void handleBanList(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!requireAuth(exchange)) return;

        try {
            List<BanEntry> bans = plugin.getBanManager().getBanList();
            Map<String, Long> startTimes = plugin.getDatabaseManager().getActiveStartTimes("bans");
            JsonArray arr = new JsonArray();
            for (BanEntry b : bans) {
                JsonObject o = new JsonObject();
                o.addProperty("target", b.target());
                o.addProperty("staff", b.staff());
                o.addProperty("end_time", b.time());
                o.addProperty("reason", b.reason());
                o.addProperty("active", b.isActive());
                o.addProperty("duration", TimeFormats.formatDurationBetween(startOf(startTimes, b.target()), b.time()));
                o.addProperty("remaining", TimeFormats.formatRemainingTime(b.time()));
                o.addProperty("auto", b.isAuto());
                arr.add(o);
            }
            JsonObject result = new JsonObject();
            result.add("bans", arr);
            result.addProperty("total", arr.size());
            WebResponse.sendJson(exchange, 200, result.toString());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 500, "查询封禁列表失败");
        }
    }

    private static long startOf(Map<String, Long> startTimes, String key) {
        Long value = key == null ? null : startTimes.get(key.toLowerCase(java.util.Locale.ROOT));
        return value == null ? 0L : value;
    }

    private void handleIpBanList(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!requireAuth(exchange)) return;

        try {
            List<BanIpEntry> ipBans = plugin.getBanManager().getBanIpList();
            Map<String, Long> startTimes = plugin.getDatabaseManager().getActiveStartTimes("ip_bans");
            JsonArray arr = new JsonArray();
            for (BanIpEntry b : ipBans) {
                JsonObject o = new JsonObject();
                o.addProperty("ip", b.ip());
                o.addProperty("staff", b.staff());
                o.addProperty("end_time", b.time());
                o.addProperty("reason", b.reason());
                o.addProperty("active", b.isActive());
                o.addProperty("duration", TimeFormats.formatDurationBetween(startOf(startTimes, b.ip()), b.time()));
                o.addProperty("remaining", TimeFormats.formatRemainingTime(b.time()));
                arr.add(o);
            }
            JsonObject result = new JsonObject();
            result.add("ip_bans", arr);
            result.addProperty("total", arr.size());
            WebResponse.sendJson(exchange, 200, result.toString());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 500, "查询 IP 封禁列表失败");
        }
    }
}
