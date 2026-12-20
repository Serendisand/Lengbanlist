package org.leng.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.leng.Lengbanlist;
import org.leng.object.BanEntry;
import org.leng.object.BanIpEntry;
import org.leng.object.MuteEntry;
import org.leng.util.TimeFormats;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class ExportController extends WebController {

    public ExportController(Lengbanlist plugin, WebAuthManager authManager) {
        super(plugin, authManager);
    }

    @Override
    public void registerRoutes(HttpServer server) {
        server.createContext("/api/exports/bans", this::handleBans);
        server.createContext("/api/exports/ipbans", this::handleIpBans);
        server.createContext("/api/exports/mutes", this::handleMutes);
    }

    private boolean requireExportAccess(HttpExchange exchange) {
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            handleOptions(exchange);
            return false;
        }
        return requireAuth(exchange) && requireFeature(exchange, "export");
    }

    private void handleBans(HttpExchange exchange) {
        if (!requireExportAccess(exchange)) return;
        try {
            List<BanEntry> bans = plugin.getBanManager().getBanList();
            StringBuilder sb = new StringBuilder(64 + bans.size() * 64);
            sb.append("target,staff,end_time,reason,active,remaining\n");
            for (BanEntry b : bans) {
                sb.append(csv(b.target())).append(',')
                        .append(csv(b.staff())).append(',')
                        .append(b.time()).append(',')
                        .append(csv(b.reason())).append(',')
                        .append(b.isActive()).append(',')
                        // 不能先做减法再格式化：永久封禁的 end_time 是 Long.MAX_VALUE，
                        // 减完会变成一个正常数字，导出成“两亿多年”而不是“永久”。
                        .append(csv(TimeFormats.formatRemainingTime(b.time()))).append('\n');
            }
            writeCsv(exchange, "bans.csv", sb.toString());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 500, "导出封禁列表失败");
        }
    }

    private void handleIpBans(HttpExchange exchange) {
        if (!requireExportAccess(exchange)) return;
        try {
            List<BanIpEntry> bans = plugin.getBanManager().getBanIpList();
            StringBuilder sb = new StringBuilder(64 + bans.size() * 64);
            sb.append("ip,staff,end_time,reason,active,remaining\n");
            for (BanIpEntry b : bans) {
                sb.append(csv(b.ip())).append(',')
                        .append(csv(b.staff())).append(',')
                        .append(b.time()).append(',')
                        .append(csv(b.reason())).append(',')
                        .append(b.isActive()).append(',')
                        .append(csv(TimeFormats.formatRemainingTime(b.time()))).append('\n');
            }
            writeCsv(exchange, "ipbans.csv", sb.toString());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 500, "导出 IP 封禁列表失败");
        }
    }

    private void handleMutes(HttpExchange exchange) {
        if (!requireExportAccess(exchange)) return;
        try {
            List<MuteEntry> mutes = plugin.getMuteManager().getMuteList();
            StringBuilder sb = new StringBuilder(64 + mutes.size() * 64);
            sb.append("target,staff,end_time,reason,active,remaining\n");
            for (MuteEntry m : mutes) {
                sb.append(csv(m.target())).append(',')
                        .append(csv(m.staff())).append(',')
                        .append(m.time()).append(',')
                        .append(csv(m.reason())).append(',')
                        .append(m.time() > System.currentTimeMillis()).append(',')
                        .append(csv(TimeFormats.formatRemainingTime(m.time()))).append('\n');
            }
            writeCsv(exchange, "mutes.csv", sb.toString());
        } catch (Exception e) {
            WebResponse.sendError(exchange, 500, "导出禁言列表失败");
        }
    }

    /**
     * CSV 转义。以 {@code = + - @} 开头的单元格会被表格软件当成公式执行，
     * 前置一个单引号按纯文本处理（OWASP CSV Injection 防护）。
     */
    static String csv(String value) {
        if (value == null) return "";
        if (!value.isEmpty() && isFormulaTrigger(value.charAt(0))) {
            value = "'" + value;
        }
        boolean needQuote = value.contains(",") || value.contains("\"")
                || value.contains("\n") || value.contains("\r");
        if (!needQuote) return value;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static boolean isFormulaTrigger(char c) {
        return c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r';
    }

    private void writeCsv(HttpExchange exchange, String filename, String body) throws IOException {
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        byte[] payload = new byte[bom.length + data.length];
        System.arraycopy(bom, 0, payload, 0, bom.length);
        System.arraycopy(data, 0, payload, bom.length, data.length);

        exchange.getResponseHeaders().set("Content-Type", "text/csv; charset=UTF-8");
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + filename + "\"");
        exchange.sendResponseHeaders(200, payload.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(payload);
        } finally {
            exchange.close();
        }
    }
}
