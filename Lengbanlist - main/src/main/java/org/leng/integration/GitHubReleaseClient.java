package org.leng.integration;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.leng.Lengbanlist;
import org.leng.network.HttpDownloader;
import org.leng.network.DownloadOptions;
import org.leng.network.DownloadMirrors;
import org.leng.network.MirrorKind;
import org.leng.network.MirrorEndpoint;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.leng.util.ErrorReporter;
import java.util.Locale;

public class GitHubReleaseClient {
    public static final String RELEASES_URL = "https://github.com/Serendisand/Lengbanlist/releases";
    public static final String LATEST_RELEASE_URL = RELEASES_URL + "/latest";

    private static final String GITHUB_API_URL = "https://api.github.com/repos/Serendisand/Lengbanlist/releases/latest";
    private static final int MAX_RETRIES = 3;
    private static final long CACHE_TTL_MS = 10 * 60 * 1000L;

    private static class Mirror {
        final String name;
        final String type;
        final String url;

        Mirror(String name, String type, String url) {
            this.name = name;
            this.type = type;
            this.url = url;
        }
    }

    private static class UpdateInfo {
        final String sourceName;
        final String version;
        final String downloadUrl;
        final String sha256;
        final String pageUrl;
        final String releaseName;
        final String body;

        UpdateInfo(String sourceName, String version, String downloadUrl) {
            this(sourceName, version, downloadUrl, null, null, null, null);
        }

        UpdateInfo(String sourceName, String version, String downloadUrl, String sha256) {
            this(sourceName, version, downloadUrl, sha256, null, null, null);
        }

        UpdateInfo(String sourceName, String version, String downloadUrl, String sha256,
                   String pageUrl, String releaseName, String body) {
            this.sourceName = sourceName;
            this.version = version;
            this.downloadUrl = downloadUrl;
            this.sha256 = sha256;
            this.pageUrl = pageUrl;
            this.releaseName = releaseName;
            this.body = body;
        }
    }

    /**
     * 更新提示的三行内容：版本对比、发布说明摘要、下载页。
     *
     * <p>发布说明按提交规范归类：新功能（feat/add/feature/新增…）、问题修复
     * （fix/hotfix/bug/修复…）、优化改进（improve/refactor/perf/优化…）与
     * 其他（docs/style/chore/test 以及没有匹配上的条目）。
     *
     * <p>只做解析与计数，不发网络请求也不碰 Bukkit，调用方可安心在异步线程构造。
     */
    public record ReleaseSummary(String version, String previousVersion, String pageUrl,
                                 String downloadUrl, String headline,
                                 int features, int fixes, int improvements, int others) {

        /** 第二行：简要说明；拿不到发布说明时给出可读兜底。 */
        public String summaryLine() {
            StringBuilder sb = new StringBuilder();
            if (headline != null && !headline.isBlank()) {
                sb.append(headline);
            }
            String counts = categoryLine();
            if (!counts.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append("；");
                }
                sb.append(counts);
            }
            if (sb.length() == 0) {
                sb.append("发布说明见更新页面");
            }
            return sb.toString();
        }

        /** 本次更新条目总数。 */
        public int total() {
            return features + fixes + improvements + others;
        }

        /** 分类计数文案；全为 0 时返回空串。带总数前缀，例如“本次更新共 5 项：修复 4 个问题，优化 1 项”。 */
        public String categoryLine() {
            int total = total();
            if (total <= 0) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            if (Zhs.isChinese()) {
                sb.append("本次更新共 ").append(total).append(" 项：");
            } else {
                sb.append(total).append(total == 1 ? " change in total: " : " changes in total: ");
            }
            append(sb, features, "新增 {n} 项功能", "{n} new feature(s)");
            append(sb, fixes, "修复 {n} 个问题", "{n} bug fix(es)");
            append(sb, improvements, "优化 {n} 项", "{n} improvement(s)");
            append(sb, others, "其他 {n} 项", "{n} other change(s)");
            return sb.toString();
        }

        private static void append(StringBuilder sb, int count, String zh, String en) {
            if (count <= 0) {
                return;
            }
            String text = (Zhs.isChinese() ? zh : en).replace("{n}", String.valueOf(count));
            if (sb.length() > 0) {
                sb.append(Zhs.isChinese() ? "，" : ", ");
            }
            sb.append(text);
        }
    }

    /** 只用来决定分类计数用中文还是英文。 */
    private static final class Zhs {
        static boolean isChinese() {
            try {
                ModelManager manager = ModelManager.getInstance();
                String name = manager.getCurrentModelName();
                return name == null || !name.equalsIgnoreCase("english");
            } catch (Exception e) {
                return true;
            }
        }
    }

    private static volatile UpdateInfo cachedInfo;
    private static volatile long cachedAt;

    public static String getLatestReleaseVersion() throws Exception {
        return fetchUpdateInfo().version;
    }

    public static String getLatestDownloadUrl() throws Exception {
        UpdateInfo info = fetchUpdateInfo();
        if (info.downloadUrl != null && !info.downloadUrl.isEmpty()) {
            return info.downloadUrl;
        }
        return getDownloadUrl(info.version);
    }

    public static String getLatestSha256() throws Exception {
        UpdateInfo info = fetchUpdateInfo();
        return info.sha256;
    }

    /** 最新版本的发布摘要；网络失败时抛异常，调用方自行展示“检查失败”。 */
    public static ReleaseSummary getLatestReleaseSummary(String localVersion) throws Exception {
        UpdateInfo info = fetchUpdateInfo();
        String page = info.pageUrl == null || info.pageUrl.isBlank()
                ? LATEST_RELEASE_URL : info.pageUrl;
        String download = info.downloadUrl == null || info.downloadUrl.isBlank()
                ? getDownloadUrl(info.version) : info.downloadUrl;
        int[] counts = countReleaseItems(info.body);
        return new ReleaseSummary(info.version, localVersion, page, download,
                headlineOf(info.releaseName, info.body),
                counts[0], counts[1], counts[2], counts[3]);
    }

    /** 异步取发布摘要；回调在非主线程，发消息前记得切回玩家线程。 */
    public static CompletableFuture<ReleaseSummary> getLatestReleaseSummaryAsync(
            Lengbanlist plugin, String localVersion) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return getLatestReleaseSummary(localVersion);
            } catch (Exception e) {
                plugin.getLogger().fine("异步获取发布摘要失败: " + e.getMessage());
                return null;
            }
        });
    }

    /**
     * 从 GitHub Release 正文里按提交规范归类统计条目。
     *
     * <p>分类规则：
     * <ul>
     *   <li><b>新功能</b>：feat / add / feature / 新增 / 添加 / 新功能</li>
     *   <li><b>问题修复</b>：fix / hotfix / bug / 修复 / 修正</li>
     *   <li><b>优化改进</b>：improve / refactor / perf / 优化 / 重构 / 改进 / 改善</li>
     *   <li><b>其他</b>：docs / style / chore / test，以及没匹配上的条目</li>
     * </ul>
     *
     * <p>优先按 {@code ##}/{@code ###} 分区标题分类（GitHub 生成的 “Features”
     * “Bug Fixes” 都在这一层）；没有标题时逐条按关键词猜。只数 Markdown 列表项，
     * 正文段落不计入，避免把长段描述算成几十个条目。
     *
     * @return {@code [新功能, 问题修复, 优化改进, 其他]}
     */
    static int[] countReleaseItems(String body) {
        int features = 0;
        int fixes = 0;
        int improvements = 0;
        int others = 0;
        if (body == null || body.isBlank()) {
            return new int[]{0, 0, 0, 0};
        }
        int section = NONE;
        for (String rawLine : body.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#")) {
                String heading = line.replaceFirst("^#+\\s*", "");
                String lower = heading.toLowerCase(Locale.ROOT);
                boolean generic = lower.contains("changelog") || lower.contains("what's changed")
                        || lower.contains("whats changed") || lower.contains("contributor")
                        || lower.equals("changes") || lower.equals("change list");
                // 泛标题只是容器，里面的条目逐条按关键词分类
                section = generic ? NONE : classify(heading);
                continue;
            }
            String item = bulletItem(line);
            if (item == null) {
                continue;
            }
            // 条目自身能识别就按自身分类；识别不出时才沿用分区标题的分类
            int kind = classify(item);
            if (kind == OTHER && section != NONE) {
                kind = section;
            }
            switch (kind) {
                case FEATURE -> features++;
                case FIX -> fixes++;
                case IMPROVE -> improvements++;
                default -> others++;
            }
        }
        return new int[]{features, fixes, improvements, others};
    }

    /** 去掉列表项前缀（- * + • ·）；不是列表项时返回 null。 */
    private static String bulletItem(String line) {
        if (line.length() >= 2 && "-*+•·".indexOf(line.charAt(0)) >= 0
                && Character.isWhitespace(line.charAt(1))) {
            return line.substring(2).trim();
        }
        if (line.length() >= 1 && "•·".indexOf(line.charAt(0)) >= 0) {
            return line.substring(1).trim();
        }
        return null;
    }

    private static final int NONE = -1;
    private static final int FEATURE = 0;
    private static final int FIX = 1;
    private static final int IMPROVE = 2;
    private static final int OTHER = 3;

    /** 按关键词把一段文本归入四类之一；都不匹配时归“其他”。 */
    static int classify(String text) {
        if (text == null) {
            return OTHER;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (containsAny(lower, "修复", "修正")
                || matchesWord(lower, "fix", "fixes", "fixed", "fixing", "hotfix", "bug", "bugs")) {
            return FIX;
        }
        if (containsAny(lower, "新增", "添加", "新功能")
                || matchesWord(lower, "feat", "feature", "features", "add", "adds", "added",
                "adding", "new")) {
            return FEATURE;
        }
        if (containsAny(lower, "优化", "重构", "改进", "改善")
                || matchesWord(lower, "improve", "improved", "improves", "improvement",
                "improvements", "refactor", "refactored", "perf", "performance",
                "optimize", "optimized", "optimization")) {
            return IMPROVE;
        }
        return OTHER;
    }

    /** 英文关键词按单词边界匹配，避免 “fix” 命中 “prefix”、“add” 命中 “address”。 */
    private static boolean matchesWord(String text, String... words) {
        for (String word : words) {
            if (java.util.regex.Pattern.compile("(^|[^a-z])" + word + "([^a-z]|$)")
                    .matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAny(String text, String... keys) {
        for (String key : keys) {
            if (text.contains(key)) {
                return true;
            }
        }
        return false;
    }

    /** 发布说明首行/Release 名称作为一句话摘要，去掉 Markdown 记号并限长。 */
    static String headlineOf(String releaseName, String body) {
        String name = cleanMarkdown(releaseName);
        if (!name.isBlank()) {
            return name;
        }
        if (body == null || body.isBlank()) {
            return "";
        }
        for (String rawLine : body.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("- ")
                    || line.startsWith("* ") || line.startsWith("+ ") || line.startsWith("**Full Changelog")) {
                continue;
            }
            String cleaned = cleanMarkdown(line);
            if (!cleaned.isBlank()) {
                return cleaned.length() > 80 ? cleaned.substring(0, 80) + "…" : cleaned;
            }
        }
        return "";
    }

    private static String cleanMarkdown(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("[\\[\\]()*_`#>]", "")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public static int compareVersions(String v1, String v2) {
        int[] a = parseVersion(v1);
        int[] b = parseVersion(v2);
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int[] parseVersion(String ver) {
        if (ver == null || ver.isBlank()) {
            return new int[]{0};
        }
        String[] s = ver.replaceAll("^v", "").split("\\.");
        List<Integer> parts = new ArrayList<>();
        for (String part : s) {
            String digits = part.replaceAll("\\D+", "");
            if (digits.isEmpty()) {
                continue;
            }
            try {
                parts.add(Integer.parseInt(digits));
            } catch (NumberFormatException e) {
                // 超长数字段（或恶意 tag）不能让整个更新检查崩掉
                parts.add(0);
            }
        }
        if (parts.isEmpty()) {
            parts.add(0);
        }
        int[] arr = new int[parts.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = parts.get(i);
        }
        return arr;
    }

    public static boolean isUpdateAvailable(String localVersion) throws Exception {
        return compareVersions(localVersion, getLatestReleaseVersion()) < 0;
    }

    public static CompletableFuture<String> getLatestReleaseVersionAsync(Lengbanlist plugin) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return getLatestReleaseVersion();
            } catch (Exception e) {
                plugin.getLogger().fine("异步获取最新版本失败: " + e.getMessage());
                return null;
            }
        });
    }

    public static void checkUpdate() {
        try {
            Lengbanlist plugin = Lengbanlist.getInstance();
            String localVersion = plugin.getDescription().getVersion();
            ReleaseSummary summary = getLatestReleaseSummary(localVersion);
            if (compareVersions(localVersion, summary.version()) < 0) {
                // 控制台没有点击事件，链接直接以文字给出
                plugin.getLogger().info("发现新版本：" + localVersion + " -> " + summary.version());
                if (summary.headline() != null && !summary.headline().isBlank()) {
                    plugin.getLogger().info(summary.headline());
                }
                String counts = summary.categoryLine();
                if (!counts.isEmpty()) {
                    plugin.getLogger().info(counts);
                }
                plugin.getLogger().info("下载地址：" + summary.pageUrl());
            } else {
                plugin.getLogger().fine("更新检查完成：已是最新版本");
            }
        } catch (Exception e) {
            if (isPluginRunning()) {
                ErrorReporter.record(Lengbanlist.getInstance(), "检测更新时出错", e);
            }
        }
    }

    public static String getDownloadUrl(String version) {
        return RELEASES_URL + "/download/" + version + "/" + getGitHubFileName(version);
    }

    public static String getGitHubFileName(String version) {
        return "Lengbanlist-" + version + ".jar";
    }

    public static String getLocalFileName(String version) {
        return "Lengbanlist-" + version + ".jar";
    }

    public static String generateNewFileName(String currentFileName, String newVersion) {
        if (currentFileName.startsWith("Lengbanlist-") && currentFileName.endsWith(".jar")) {
            String baseName = currentFileName.substring(0, currentFileName.lastIndexOf("-"));
            return baseName + "-" + newVersion + ".jar";
        }
        return getLocalFileName(newVersion);
    }

    /** 统一从 download.* 读取，缺失时回退到既有的 update-check.* 键。 */
    private static DownloadOptions settings() {
        return DownloadOptions.from(Lengbanlist.getInstance().getConfig(), "Lengbanlist-UpdateChecker");
    }

    public static String getUserAgent() {
        return settings().userAgent();
    }

    public static boolean isSslVerifyEnabled() {
        return settings().sslVerify();
    }

    private static List<Mirror> loadMirrors() {
        List<Mirror> mirrors = new ArrayList<>();
        // 统一配置（download.mirrors.update）优先；未配置时回退到既有的 update-check.mirrors
        for (MirrorEndpoint spec : DownloadOptions.mirrors(Lengbanlist.getInstance().getConfig(), "update")) {
            mirrors.add(new Mirror(spec.name(), spec.type().configName(), spec.url()));
        }
        try {
            Object raw = mirrors.isEmpty()
                    ? Lengbanlist.getInstance().getConfig().get("update-check.mirrors")
                    : null;
            if (raw instanceof List) {
                for (Object item : (List<?>) raw) {
                    if (!(item instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> map = (Map<?, ?>) item;
                    String name = str(map.get("name"), "");
                    String type = str(map.get("type"), "");
                    String url = str(map.get("url"), "");
                    if (type.isEmpty() || url.isEmpty()) {
                        continue;
                    }
                    if (name.isEmpty()) {
                        name = type;
                    }
                    mirrors.add(new Mirror(name, type, url));
                }
            }
        } catch (Exception ignored) {
        }
        if (mirrors.isEmpty()) {
            mirrors.add(new Mirror("gh-proxy", "github-proxy", "https://gh-proxy.com/https://api.github.com/repos/Serendisand/Lengbanlist/releases/latest"));
            mirrors.add(new Mirror("jsDelivr", "jsdelivr", "https://data.jsdelivr.com/v1/packages/gh/Serendisand/Lengbanlist"));
            mirrors.add(new Mirror("GitHub直连", "github", GITHUB_API_URL));
        }
        return mirrors;
    }

    private static String str(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }

    private static boolean isPluginRunning() {
        Lengbanlist plugin = Lengbanlist.getInstance();
        return plugin != null && plugin.isEnabled();
    }

    private static UpdateInfo fetchUpdateInfo() throws Exception {
        if (cachedInfo != null && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
            return cachedInfo;
        }
        synchronized (GitHubReleaseClient.class) {
            if (cachedInfo != null && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
                return cachedInfo;
            }
            List<Mirror> mirrors = loadMirrors();
            DownloadMirrors chain = new DownloadMirrors(toSpecs(mirrors));
            Exception lastException = null;
            for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
                for (Mirror mirror : mirrors) {
                    String host = MirrorEndpoint.hostOf(mirror.url);
                    if (host != null && chain.unreachableHosts().contains(host)) {
                        continue;
                    }
                    if (!isPluginRunning()) {
                        throw new Exception("插件已停用，取消更新检查");
                    }
                    try {
                        UpdateInfo info = fetchFromMirror(mirror);
                        cachedInfo = info;
                        cachedAt = System.currentTimeMillis();
                        Lengbanlist.getInstance().getLogger().info("更新检查成功：来源 " + info.sourceName + "，最新版本 " + info.version);
                        return info;
                    } catch (Exception e) {
                        lastException = e;
                        if (chain.noteFailure(mirror.url, e)) {
                            Lengbanlist.getInstance().getLogger().info("更新检查：镜像源 " + host
                                    + " 本次不可达，后续轮次将跳过它。");
                        }
                        Lengbanlist.getInstance().getLogger().fine("更新检查失败：" + mirror.name
                                + "（第" + attempt + "轮）— " + e.getMessage());
                    }
                }
                if (attempt < MAX_RETRIES) {
                    Thread.sleep(1000);
                }
            }
            throw new Exception("所有更新源均不可用（共 " + mirrors.size() + " 个镜像 × " + MAX_RETRIES + " 轮）", lastException);
        }
    }

    private static List<MirrorEndpoint> toSpecs(List<Mirror> mirrors) {
        List<MirrorEndpoint> specs = new ArrayList<>(mirrors.size());
        for (Mirror mirror : mirrors) {
            specs.add(new MirrorEndpoint(mirror.name, MirrorKind.fromConfig(mirror.type), mirror.url));
        }
        return specs;
    }

    private static UpdateInfo fetchFromMirror(Mirror mirror) throws Exception {
        String payload = doFetch(mirror.url);
        JsonObject obj;
        try {
            obj = JsonParser.parseString(payload).getAsJsonObject();
        } catch (Exception e) {
            throw new Exception("响应解析失败: " + e.getMessage(), e);
        }
        if ("jsdelivr".equals(mirror.type)) {
            if (!obj.has("versions") || obj.get("versions").getAsJsonArray().size() == 0) {
                throw new Exception("jsDelivr 返回了空的版本列表");
            }
            String bestVersion = null;
            for (com.google.gson.JsonElement element : obj.get("versions").getAsJsonArray()) {
                String v = element.getAsJsonObject().get("version").getAsString();
                if (bestVersion == null || compareVersions(v, bestVersion) > 0) {
                    bestVersion = v;
                }
            }
            return new UpdateInfo(mirror.name, bestVersion, null);
        }
        if ("github".equals(mirror.type) || "github-proxy".equals(mirror.type) || "gitee".equals(mirror.type)) {
            if (!obj.has("tag_name")) {
                throw new Exception("响应中缺少 tag_name 字段");
            }
            String version = obj.get("tag_name").getAsString();
            String downloadUrl = null;
            String sha256 = null;
            String pageUrl = obj.has("html_url") && !obj.get("html_url").isJsonNull()
                    ? obj.get("html_url").getAsString() : null;
            String releaseName = obj.has("name") && !obj.get("name").isJsonNull()
                    ? obj.get("name").getAsString() : null;
            String releaseBody = obj.has("body") && !obj.get("body").isJsonNull()
                    ? obj.get("body").getAsString() : null;
            if (obj.has("assets") && obj.get("assets").getAsJsonArray().size() > 0) {
                JsonObject asset = obj.get("assets").getAsJsonArray().get(0).getAsJsonObject();
                if (asset.has("browser_download_url")) {
                    downloadUrl = asset.get("browser_download_url").getAsString();
                }
                if (asset.has("digest") && !asset.get("digest").isJsonNull()) {
                    sha256 = asset.get("digest").getAsString();
                }
            }
            if ("github-proxy".equals(mirror.type)) {
                String proxyBase = getProxyBase(mirror.url);
                if (downloadUrl == null) {
                    downloadUrl = getDownloadUrl(version);
                }
                if (proxyBase != null && downloadUrl != null && downloadUrl.startsWith("https://github.com/")) {
                    downloadUrl = proxyBase + downloadUrl;
                }
            }
            return new UpdateInfo(mirror.name, version, downloadUrl, sha256, pageUrl, releaseName, releaseBody);
        }
        throw new Exception("未知的镜像类型: " + mirror.type);
    }

    private static String getProxyBase(String mirrorUrl) {
        String lower = mirrorUrl.toLowerCase(Locale.ROOT);
        int idx = lower.indexOf("https://api.github.com");
        if (idx <= 0) idx = lower.indexOf("http://api.github.com");
        if (idx <= 0) idx = lower.indexOf("https://github.com");
        if (idx <= 0) idx = lower.indexOf("http://github.com");
        return idx > 0 ? mirrorUrl.substring(0, idx) : null;
    }

    private static String doFetch(String url) throws Exception {
        DownloadOptions current = settings();
        if (!current.sslVerify()) {
            logSslWarningIfNeeded();
        }
        try (HttpDownloader downloads = new HttpDownloader(current)) {
            return downloads.get(url, "application/json");
        } catch (java.io.IOException e) {
            throw new java.io.IOException("连接失败: " + url + "（" + e.getMessage() + "）", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.io.IOException("更新检查被中断");
        }
    }

    private static volatile boolean sslWarningLogged = false;

    private static void logSslWarningIfNeeded() {
        if (!sslWarningLogged) {
            sslWarningLogged = true;
            Lengbanlist.getInstance().getLogger().warning("!!! update-check.ssl-verify=false：更新检查将跳过 SSL 证书校验，存在中间人攻击风险，请仅在可信网络环境使用！");
        }
    }

}
