package org.leng.integration;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.leng.Lengbanlist;
import org.leng.network.HttpDownloader;
import org.leng.network.DownloadOptions;

import java.io.IOException;

public final class IpGeoLocator {

    private static final String API_URL = "https://ip-api.com/json/%s?lang=zh-CN";
    private static final String USER_AGENT = "Lengbanlist-IPLoc/1.0";
    private static final int TIMEOUT_MS = 3000;

    /** 同进程内复用同一个 HTTP 客户端：每次 /getip 都新建会留下一串 HttpClient 选择器线程。 */
    private static volatile HttpDownloader sharedDownloads;

    private final Lengbanlist plugin;

    public IpGeoLocator(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    private static HttpDownloader sharedDownloads() {
        HttpDownloader local = sharedDownloads;
        if (local == null) {
            synchronized (IpGeoLocator.class) {
                if (sharedDownloads == null) {
                    sharedDownloads = new HttpDownloader(
                            new DownloadOptions(TIMEOUT_MS, TIMEOUT_MS, USER_AGENT, true));
                }
                local = sharedDownloads;
            }
        }
        return local;
    }

    /** 停服时释放共享客户端，避免残留 HttpClient 选择器线程。 */
    public static void closeShared() {
        HttpDownloader local = sharedDownloads;
        sharedDownloads = null;
        if (local != null) {
            local.close();
        }
    }

    public String lookup(String ip) {
        if (ip == null || ip.isEmpty() || !org.leng.util.IpPatternMatcher.isIp(ip)) {
            return null;
        }
        String url = String.format(API_URL, ip);
        try {
            String response = sharedDownloads().get(url, "*/*");
            JsonObject obj = JsonParser.parseString(response).getAsJsonObject();
            if (!"success".equals(safeGetString(obj, "status"))) {
                plugin.getLogger().warning("[IpGeoLocator] IP API 请求失败: " + safeGetString(obj, "message"));
                return null;
            }
            String country = safeGetString(obj, "country");
            String region = safeGetString(obj, "regionName");
            String city = safeGetString(obj, "city");
            return country + ", " + region + ", " + city;
        } catch (IOException | InterruptedException e) {
            org.leng.util.ErrorReporter.record(plugin, "[IpGeoLocator] 查询失败: " + ip, e);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return null;
        } catch (RuntimeException e) {
            org.leng.util.ErrorReporter.record(plugin, "[IpGeoLocator] 查询解析失败: " + ip, e);
            return null;
        }
    }

    private static String safeGetString(JsonObject obj, String key) {
        return obj != null && obj.has(key) && !obj.get(key).isJsonNull()
                ? obj.get(key).getAsString()
                : "未知";
    }
}
