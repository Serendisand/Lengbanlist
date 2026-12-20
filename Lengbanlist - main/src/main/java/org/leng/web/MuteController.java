package org.leng.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.leng.Lengbanlist;
import org.leng.object.MuteEntry;
import org.leng.util.TimeFormats;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class MuteController extends WebController {

    public MuteController(Lengbanlist plugin, WebAuthManager authManager) {
        super(plugin, authManager);
    }

    @Override
    public void registerRoutes(HttpServer server) {
        server.createContext("/api/mute", this::handleMute);
        server.createContext("/api/unmute", this::handleUnmute);
        server.createContext("/api/mutes", this::handleMuteList);
    }

    private void handleMute(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            WebResponse.sendError(exchange, 405, "仅支持 POST");
            return;
        }
        if (!requireAuth(exchange) || !requireFeature(exchange, "mute")) return;

        try {
            JsonObject json = JsonParser.parseString(WebResponse.readBody(exchange)).getAsJsonObject();
            String target = json.get("target").getAsString();
            if (target == null || target.isBlank()) {
                WebResponse.sendError(exchange, 400, "target 不能为空");
                return;
            }
            String duration = json.has("duration") ? json.get("duration").getAsString() : "7d";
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

            long durationMs = TimeFormats.parseTime(duration);
            if (durationMs <= 0) durationMs = TimeFormats.daysToMillis(7);
            long endTime = TimeFormats.calculateEndTime(durationMs);

            AtomicReference<String> outcome = new AtomicReference<>("ok");
            boolean completed = runSync(exchange, () -> {
                if (!plugin.getPunishmentGate().canPunishIpTarget(
                        plugin.getPunishmentGate().getWebOperatorPriority(), finalTarget)) {
                    outcome.set("403");
                    return;
                }
                Long newEnd = plugin.getMuteManager().mutePlayer(new MuteEntry(finalTarget, finalStaff, endTime, reason));
                if (newEnd == null) {
                    outcome.set("noop");
                }
            });
            if (!completed) return;
            if ("403".equals(outcome.get())) {
                WebResponse.sendError(exchange, 403, "目标权重高于操作者,无法执行");
                return;
            }
            if ("noop".equals(outcome.get())) {
                WebResponse.sendError(exchange, 409, "该目标已有相同时长的禁言记录，或数据库写入失败，请稍后重试");
                return;
            }

            JsonObject result = new JsonObject();
            result.addProperty("success", true);
            result.addProperty("message", finalTarget + " 已被禁言,时长: " + TimeFormats.formatDuration(durationMs));
            WebResponse.sendJson(exchange, 200, result.toString());
        } catch (IOException e) {
            WebResponse.sendError(exchange, 413, e.getMessage());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 400, "禁言失败: " + e.getMessage());
        }
    }

    private void handleUnmute(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            WebResponse.sendError(exchange, 405, "仅支持 POST");
            return;
        }
        if (!requireAuth(exchange) || !requireFeature(exchange, "mute")) return;

        try {
            JsonObject json = JsonParser.parseString(WebResponse.readBody(exchange)).getAsJsonObject();
            String target = json.get("target").getAsString();
            if (target == null || target.isBlank()) {
                WebResponse.sendError(exchange, 400, "target 不能为空");
                return;
            }
            final String finalActor = authManager.resolveActor(extractToken(exchange));
            boolean isIp = org.leng.util.IpPatternMatcher.looksLikeIp(target);
            String normalized = isIp ? org.leng.util.IpPatternMatcher.normalizeIpOrCidr(target) : null;
            if (isIp && normalized == null) {
                WebResponse.sendError(exchange, 400, "无效的 IP 或 CIDR 格式");
                return;
            }
            final String finalTarget = normalized != null ? normalized : target;

            AtomicReference<Boolean> permissionDenied = new AtomicReference<>(false);
            AtomicBoolean removed = new AtomicBoolean(false);
            boolean completed = runSync(exchange, () -> {
                if (!plugin.getPunishmentGate().canPunishIpTarget(plugin.getPunishmentGate().getWebOperatorPriority(), finalTarget)) {
                    permissionDenied.set(true);
                    return;
                }
                removed.set(plugin.getMuteManager().unmutePlayer(finalTarget, finalActor));
            });
            if (!completed) return;
            if (permissionDenied.get()) {
                WebResponse.sendError(exchange, 403, "目标权重高于操作者,无法执行");
                return;
            }
            if (!removed.get() && plugin.getMuteManager().isPlayerMuted(finalTarget)) {
                WebResponse.sendError(exchange, 500, "解除禁言失败，请查看控制台日志");
                return;
            }

            JsonObject result = new JsonObject();
            result.addProperty("success", true);
            result.addProperty("message", finalTarget + " 已被解除禁言");
            WebResponse.sendJson(exchange, 200, result.toString());
        } catch (IOException e) {
            WebResponse.sendError(exchange, 413, e.getMessage());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 400, "解除禁言失败: " + e.getMessage());
        }
    }

    private void handleMuteList(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return;
        }
        if (!requireAuth(exchange)) return;

        try {
            List<MuteEntry> mutes = plugin.getMuteManager().getMuteList();
            Map<String, Long> startTimes = plugin.getDatabaseManager().getActiveStartTimes("mutes");
            JsonArray arr = new JsonArray();
            for (MuteEntry m : mutes) {
                JsonObject o = new JsonObject();
                o.addProperty("target", m.target());
                o.addProperty("staff", m.staff());
                o.addProperty("end_time", m.time());
                o.addProperty("reason", m.reason());
                o.addProperty("active", m.time() > System.currentTimeMillis());
                Long start = m.target() == null ? null : startTimes.get(m.target().toLowerCase(java.util.Locale.ROOT));
                o.addProperty("duration", TimeFormats.formatDurationBetween(start == null ? 0L : start, m.time()));
                o.addProperty("remaining", TimeFormats.formatRemainingTime(m.time()));
                arr.add(o);
            }
            JsonObject result = new JsonObject();
            result.add("mutes", arr);
            result.addProperty("total", arr.size());
            WebResponse.sendJson(exchange, 200, result.toString());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 500, "查询禁言列表失败");
        }
    }
}
