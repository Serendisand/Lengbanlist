package org.leng.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.leng.Lengbanlist;
import org.leng.api.ApiVersion;
import org.leng.extension.ExtensionInstallRegistry;
import org.leng.network.HttpDownloader;
import org.leng.network.DownloadOptions;
import org.leng.network.DownloadMirrors;
import org.leng.network.MirrorEndpoint;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.regex.Pattern;

/**
 * 云端扩展市场：拉索引、下载 jar / Lua 扩展。
 *
 * <p>结构照搬 {@link ModelMarketClient}：镜像链 + 24 小时索引缓存 + sha256 校验。
 * 区别只在产物类型：
 *
 * <ul>
 *   <li>{@code jar}：下载到 {@code plugins/<扩展名>.jar}，<b>重启服务器后生效</b>；</li>
 *   <li>{@code lua}：下载到 {@code plugins/Lengbanlist/extensions/<扩展名>.lua}，
 *       配置落到同名子目录，下载完成后由命令层触发 {@code LuaExtensionLoader.reload()}。</li>
 * </ul>
 *
 * <p>安全边界：sha256 + HTTPS 只保证"产物没被篡改"，不保证扩展本身没有恶意行为；
 * jar 会额外检查 {@code plugin.yml} 里是否声明了 {@code depend: [Lengbanlist]}，
 * 至少挡住"随便一个 jar 被塞进来"的低级错误。
 */
public final class ExtensionMarketClient implements AutoCloseable {

    private static final String DEFAULT_REPO = "Serendisand/Lengbanlist-Extensions";
    private static final String DEFAULT_BRANCH = "main";
    private static final long INDEX_CACHE_TTL_MS = 24L * 60 * 60 * 1000;
    private static final String USER_AGENT = "Lengbanlist-ExtensionCloud/1.0";

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9-]{1,32}");
    private static final Pattern FILE_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,128}\\.(jar|lua)");
    private static final Pattern CONFIG_PATTERN = Pattern.compile("[a-z0-9-]{1,32}/config\\.yml");

    /**
     * 国内常见的 GitHub 加速前缀。索引拉取与 Release 资产下载都走它们；
     * 这些站点会批量失效，所以只作为候选，失败就跳过，配置里可以覆盖。
     */
    private static final List<String> GITHUB_PROXIES = List.of(
            "https://ghfast.top/",
            "https://ghproxy.net/",
            "https://github.moeyy.xyz/",
            "https://gh-proxy.com/",
            "https://mirror.ghproxy.com/"
    );

    private final Lengbanlist plugin;
    private final HttpDownloader downloads;
    private final ExtensionInstallRegistry installRecord;
    private final AtomicReference<ExtensionIndex> cachedIndex = new AtomicReference<>();
    private volatile long cacheLoadedAt = 0;
    private volatile DownloadMirrors chain;

    public ExtensionMarketClient(Lengbanlist plugin) {
        this.plugin = plugin;
        this.downloads = new HttpDownloader(DownloadOptions.from(plugin.getConfig(), USER_AGENT));
        this.installRecord = new ExtensionInstallRegistry(plugin);
    }

    /** 停服时释放 HTTP 客户端持有的线程与连接。 */
    @Override
    public void close() {
        downloads.close();
    }

    // ------------------------------------------------------------ 索引模型

    public enum Kind {
        JAR,
        LUA;

        static Kind parse(String raw) {
            if (raw == null) {
                return null;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "jar" -> JAR;
                case "lua" -> LUA;
                default -> null;
            };
        }
    }

    public record ExtensionInfo(String id, Kind kind, String name, String author, String version,
                                String requiredApi, String minCore, String url, String file,
                                String config, String sha256, String description) {

        static ExtensionInfo fromJson(JsonObject obj) {
            Kind kind = Kind.parse(str(obj, "type"));
            String id = str(obj, "id");
            if (kind == null || id == null || !isValidId(id)) {
                return null;
            }
            return new ExtensionInfo(
                    id.toLowerCase(Locale.ROOT),
                    kind,
                    str(obj, "name"),
                    str(obj, "author"),
                    str(obj, "version"),
                    str(obj, "requiredApi"),
                    str(obj, "minCore"),
                    str(obj, "url"),
                    str(obj, "file"),
                    str(obj, "config"),
                    str(obj, "sha256"),
                    str(obj, "description")
            );
        }

        /** 占位版本（0.0.0 / 空）表示"还没发布产物"，不参与安装。 */
        public boolean ready() {
            return version != null && !version.isBlank() && !"0.0.0".equals(version);
        }
    }

    public record ExtensionIndex(int schemaVersion, String updated, List<ExtensionInfo> extensions) {

        static ExtensionIndex fromJson(JsonObject obj) {
            int schema = obj.has("schemaVersion") ? obj.get("schemaVersion").getAsInt() : 1;
            String updated = str(obj, "updated");
            List<ExtensionInfo> extensions = new ArrayList<>();
            if (obj.has("extensions") && obj.get("extensions").isJsonArray()) {
                JsonArray arr = obj.getAsJsonArray("extensions");
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) {
                        continue;
                    }
                    ExtensionInfo info = ExtensionInfo.fromJson(el.getAsJsonObject());
                    if (info != null) {
                        extensions.add(info);
                    }
                }
            }
            return new ExtensionIndex(schema, updated, extensions);
        }
    }

    // ------------------------------------------------------------ 结果

    public enum InstallResult {
        INSTALLED,
        ALREADY_INSTALLED,
        NOT_READY,
        NOT_FOUND,
        INCOMPATIBLE,
        FAILED
    }

    public record InstallOutcome(InstallResult result, Kind kind, String target, String detail) {
        public boolean installed() {
            return result == InstallResult.INSTALLED;
        }
    }

    public record BatchOutcome(int installed, int skipped, int failed, boolean luaInstalled, String detail) {
    }

    // ------------------------------------------------------------ 配置与镜像

    public boolean isEnabled() {
        return plugin.getConfig().getBoolean("extensions-cloud.enabled", true);
    }

    public String getRepository() {
        String repo = plugin.getConfig().getString("extensions-cloud.repo", DEFAULT_REPO);
        if (repo == null || !repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            repo = DEFAULT_REPO;
        }
        return repo;
    }

    public String getBranch() {
        String branch = plugin.getConfig().getString("extensions-cloud.branch", DEFAULT_BRANCH);
        if (branch == null || !branch.matches("[A-Za-z0-9_.-]+")) {
            branch = DEFAULT_BRANCH;
        }
        return branch;
    }

    public List<String> getMirrors() {
        List<String> unified = DownloadOptions.mirrors(plugin.getConfig(), "extensions")
                .stream().map(MirrorEndpoint::url).toList();
        if (!unified.isEmpty()) {
            return unified.stream().filter(HttpDownloader::isAllowedUrl).toList();
        }
        List<String> list = plugin.getConfig().getStringList("extensions-cloud.mirrors");
        if (list != null && !list.isEmpty()) {
            return list.stream().filter(HttpDownloader::isAllowedUrl).toList();
        }
        String baseRaw = "https://raw.githubusercontent.com/" + getRepository() + "/" + getBranch() + "/index.json";
        List<String> chain = new ArrayList<>();
        chain.add(baseRaw);
        chain.add("https://cdn.jsdelivr.net/gh/" + getRepository() + "@" + getBranch() + "/index.json");
        for (String proxy : GITHUB_PROXIES) {
            chain.add(proxy + baseRaw);
        }
        return chain;
    }

    private DownloadMirrors beginTask() {
        DownloadMirrors fresh = new DownloadMirrors(toSpecs(getMirrors()));
        this.chain = fresh;
        return fresh;
    }

    private DownloadMirrors chain() {
        DownloadMirrors current = chain;
        return current != null ? current : beginTask();
    }

    private static List<MirrorEndpoint> toSpecs(List<String> urls) {
        List<MirrorEndpoint> specs = new ArrayList<>(urls.size());
        for (String url : urls) {
            if (HttpDownloader.isAllowedUrl(url)) {
                specs.add(MirrorEndpoint.custom(url));
            }
        }
        return specs;
    }

    // ------------------------------------------------------------ 索引读取

    public Optional<ExtensionIndex> fetchIndex() {
        DownloadMirrors task = beginTask();
        for (String url : task.filterUnreachable(getMirrors())) {
            try {
                String body = downloads.get(url, "application/json");
                ExtensionIndex index = ExtensionIndex.fromJson(JsonParser.parseString(body).getAsJsonObject());
                cachedIndex.set(index);
                cacheLoadedAt = System.currentTimeMillis();
                writeIndexCache(body);
                return Optional.of(index);
            } catch (IOException | InterruptedException e) {
                if (task.noteFailure(url, e)) {
                    plugin.getLogger().info("[ExtCloud] 镜像源 " + MirrorEndpoint.hostOf(url)
                            + " 本次任务不可达（" + e.getMessage() + "），后续请求将跳过它。");
                }
                plugin.getLogger().log(Level.WARNING, "[ExtCloud] 镜像拉取失败: " + url + " — " + e.getMessage());
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "[ExtCloud] 索引解析失败: " + url + " — " + e.getMessage());
            }
        }
        return Optional.empty();
    }

    public CompletableFuture<Optional<ExtensionIndex>> fetchIndexAsync() {
        return CompletableFuture.supplyAsync(this::fetchIndex);
    }

    public Optional<ExtensionIndex> getCachedIndex() {
        ExtensionIndex mem = cachedIndex.get();
        if (mem != null) {
            return Optional.of(mem);
        }
        return readIndexCache();
    }

    public Optional<ExtensionIndex> getIndex() {
        ExtensionIndex mem = cachedIndex.get();
        if (mem != null && System.currentTimeMillis() - cacheLoadedAt < INDEX_CACHE_TTL_MS) {
            return Optional.of(mem);
        }
        Optional<ExtensionIndex> disk = readIndexCache();
        if (disk.isPresent() && cacheFileFresh()) {
            cachedIndex.set(disk.get());
            cacheLoadedAt = System.currentTimeMillis();
            return disk;
        }
        Optional<ExtensionIndex> fetched = fetchIndex();
        if (fetched.isPresent()) {
            return fetched;
        }
        if (disk.isPresent()) {
            cachedIndex.set(disk.get());
            cacheLoadedAt = System.currentTimeMillis();
            return disk;
        }
        return Optional.empty();
    }

    public Optional<ExtensionInfo> findInIndex(String id) {
        if (!isValidId(id)) {
            return Optional.empty();
        }
        return getIndex().flatMap(index -> index.extensions().stream()
                .filter(info -> info.id().equalsIgnoreCase(id))
                .findFirst());
    }

    private Path cacheFile() {
        return plugin.getDataFolder().toPath().resolve("extensions/.cache/index.json");
    }

    private boolean cacheFileFresh() {
        try {
            Path p = cacheFile();
            return Files.exists(p)
                    && System.currentTimeMillis() - Files.getLastModifiedTime(p).toMillis() < INDEX_CACHE_TTL_MS;
        } catch (IOException e) {
            return false;
        }
    }

    private void writeIndexCache(String body) {
        try {
            Path p = cacheFile();
            Files.createDirectories(p.getParent());
            Files.writeString(p, body, StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "[ExtCloud] 写入索引缓存失败", e);
        }
    }

    private Optional<ExtensionIndex> readIndexCache() {
        Path p = cacheFile();
        if (!Files.exists(p)) {
            return Optional.empty();
        }
        try {
            String body = Files.readString(p, StandardCharsets.UTF_8);
            return Optional.of(ExtensionIndex.fromJson(JsonParser.parseString(body).getAsJsonObject()));
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "[ExtCloud] 读取索引缓存失败", e);
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------ 安装

    public Path getPluginsDirectory() {
        return plugin.getDataFolder().toPath().getParent();
    }

    public Path getExtensionsDirectory() {
        return plugin.getDataFolder().toPath().resolve("extensions");
    }

    public Path getInstallTarget(ExtensionInfo info) {
        return info.kind() == Kind.JAR
                ? getPluginsDirectory().resolve(info.id() + ".jar")
                : getExtensionsDirectory().resolve(info.id() + ".lua");
    }

    public boolean isInstalled(String id) {
        return findInIndex(id).map(this::isInstalled).orElse(false);
    }

    public boolean isInstalled(ExtensionInfo info) {
        return Files.isRegularFile(getInstallTarget(info));
    }

    public InstallOutcome install(String id) {
        if (!isValidId(id)) {
            return new InstallOutcome(InstallResult.NOT_FOUND, null, null, "扩展 id 非法");
        }
        beginTask();
        Optional<ExtensionInfo> found = findInIndex(id);
        if (found.isEmpty()) {
            return new InstallOutcome(InstallResult.NOT_FOUND, null, null, "云端索引里没有这个扩展");
        }
        ExtensionInfo info = found.get();
        if (!info.ready()) {
            return new InstallOutcome(InstallResult.NOT_READY, info.kind(), null, "云端尚未上架（占位版本）");
        }
        String incompatibility = incompatibility(info);
        if (incompatibility != null) {
            return new InstallOutcome(InstallResult.INCOMPATIBLE, info.kind(), null, incompatibility);
        }
        boolean installed = isInstalled(info);
        if (installed && !isManaged(info)) {
            return new InstallOutcome(InstallResult.FAILED, info.kind(), getInstallTarget(info).toString(),
                    "已存在同名文件但不是市场安装的，为避免覆盖你的改动已跳过；如需更新请先手动删除");
        }
        if (installed && isCurrent(info)) {
            return new InstallOutcome(InstallResult.ALREADY_INSTALLED, info.kind(), getInstallTarget(info).toString(),
                    "本地已是 " + info.version());
        }
        return info.kind() == Kind.JAR ? installJar(info) : installLua(info);
    }

    public BatchOutcome installAll() {
        beginTask();
        Optional<ExtensionIndex> index = getIndex();
        if (index.isEmpty()) {
            return new BatchOutcome(0, 0, 0, false, "云端索引不可用");
        }
        int installed = 0;
        int skipped = 0;
        int failed = 0;
        boolean luaInstalled = false;
        for (ExtensionInfo info : index.get().extensions()) {
            if (!info.ready()) {
                skipped++;
                continue;
            }
            InstallOutcome outcome = install(info.id());
            switch (outcome.result()) {
                case INSTALLED -> {
                    installed++;
                    luaInstalled |= outcome.kind() == Kind.LUA;
                }
                case ALREADY_INSTALLED -> skipped++;
                default -> failed++;
            }
        }
        return new BatchOutcome(installed, skipped, failed, luaInstalled, "");
    }

    private String incompatibility(ExtensionInfo info) {
        // requiredApi 比的是契约版本；minCore 比的是插件版本（核心发布日期线），两者不能混用
        String apiVersion = ApiVersion.CONTRACT_VERSION;
        if (info.requiredApi() != null && !info.requiredApi().isBlank()
                && !ApiVersion.satisfies(info.requiredApi(), apiVersion)) {
            return "需要契约 " + info.requiredApi() + "，当前契约 " + apiVersion;
        }
        // minCore 是"最低核心版本"，不是精确版本：2.1.6 必须放行 2.1.9。
        // 这里不能用 satisfies——三位数版本在它那里是精确匹配。
        String coreVersion = plugin.getPluginVersion();
        if (info.minCore() != null && !info.minCore().isBlank()
                && ApiVersion.compare(coreVersion, info.minCore()) < 0) {
            return "需要核心 " + info.minCore() + " 及以上，当前 " + coreVersion;
        }
        return null;
    }

    private InstallOutcome installJar(ExtensionInfo info) {
        Path root = getPluginsDirectory().toAbsolutePath().normalize();
        Path target = getInstallTarget(info).toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            return new InstallOutcome(InstallResult.FAILED, Kind.JAR, null, "写入路径越界，已拒绝");
        }
        if (blank(info.sha256())) {
            return new InstallOutcome(InstallResult.FAILED, Kind.JAR, null,
                    "索引没有提供 sha256，出于安全考虑拒绝安装");
        }
        String file = validJarFile(info) ? info.file() : info.id() + ".jar";
        List<String> urls = candidates(info.url(), file);
        if (urls.isEmpty()) {
            return new InstallOutcome(InstallResult.FAILED, Kind.JAR, null, "索引没有可用的下载地址");
        }

        Path staged = target.resolveSibling(target.getFileName() + ".download");
        DownloadMirrors task = chain();
        for (String url : task.filterUnreachable(urls)) {
            try {
                HttpDownloader.DownloadResult result =
                        downloads.downloadToFile(url, staged, info.sha256(), "application/java-archive");
                if (!result.ok()) {
                    plugin.getLogger().warning("[ExtCloud] 扩展 " + info.id() + " 校验未通过 (" + url + "): " + result.error());
                    continue;
                }
                String problem = validateJar(staged);
                if (problem != null) {
                    Files.deleteIfExists(staged);
                    return new InstallOutcome(InstallResult.FAILED, Kind.JAR, null, problem);
                }
                try {
                    Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException locked) {
                    // Windows 上正在使用中的 jar 会被锁住；另存一份，让管理员停服后改名
                    Path pending = target.resolveSibling(info.id() + ".jar.new");
                    Files.move(staged, pending, StandardCopyOption.REPLACE_EXISTING);
                    return new InstallOutcome(InstallResult.INSTALLED, Kind.JAR, pending.toString(),
                            "旧 jar 正被占用，已下载为 " + pending.getFileName()
                                    + "，请停服后改名替换并重启");
                }
                recordInstalled(info, result.sha256());
                plugin.getLogger().info("[ExtCloud] 扩展已安装: " + info.id() + " v" + info.version()
                        + " -> " + target + " (来源 " + url + ")");
                return new InstallOutcome(InstallResult.INSTALLED, Kind.JAR, target.toString(), "");
            } catch (IOException | InterruptedException e) {
                noteFailure(task, url, e);
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        safeDelete(staged);
        return new InstallOutcome(InstallResult.FAILED, Kind.JAR, null, "所有镜像均不可用");
    }

    private InstallOutcome installLua(ExtensionInfo info) {
        Path root = getExtensionsDirectory().toAbsolutePath().normalize();
        Path target = getInstallTarget(info).toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            return new InstallOutcome(InstallResult.FAILED, Kind.LUA, null, "写入路径越界，已拒绝");
        }
        if (blank(info.sha256())) {
            return new InstallOutcome(InstallResult.FAILED, Kind.LUA, null,
                    "索引没有提供 sha256，出于安全考虑拒绝安装");
        }
        String file = validLuaFile(info) ? info.file() : info.id() + ".lua";
        List<String> urls = candidates(info.url(), file);
        if (urls.isEmpty()) {
            return new InstallOutcome(InstallResult.FAILED, Kind.LUA, null, "索引没有可用的下载地址");
        }

        Path staged = target.resolveSibling(target.getFileName() + ".download");
        DownloadMirrors task = chain();
        for (String url : task.filterUnreachable(urls)) {
            try {
                HttpDownloader.DownloadResult result =
                        downloads.downloadToFile(url, staged, info.sha256(), "text/plain");
                if (!result.ok()) {
                    plugin.getLogger().warning("[ExtCloud] 扩展 " + info.id() + " 校验未通过 (" + url + "): " + result.error());
                    continue;
                }
                String body = Files.readString(staged, StandardCharsets.UTF_8);
                if (body.isBlank() || !body.contains("leng.")) {
                    Files.deleteIfExists(staged);
                    return new InstallOutcome(InstallResult.FAILED, Kind.LUA, null,
                            "下载内容不像 Lua 扩展脚本（缺少 leng.* 调用）");
                }
                Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
                installLuaConfig(info);
                recordInstalled(info, result.sha256());
                plugin.getLogger().info("[ExtCloud] Lua 扩展已安装: " + info.id() + " v" + info.version()
                        + " -> " + target + " (来源 " + url + ")");
                return new InstallOutcome(InstallResult.INSTALLED, Kind.LUA, target.toString(), "");
            } catch (IOException | InterruptedException e) {
                noteFailure(task, url, e);
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        safeDelete(staged);
        return new InstallOutcome(InstallResult.FAILED, Kind.LUA, null, "所有镜像均不可用");
    }

    /** 默认配置只在本地还没有时释放；用户改过的配置绝不能被市场覆盖。 */
    private void installLuaConfig(ExtensionInfo info) {
        if (blank(info.config()) || !CONFIG_PATTERN.matcher(info.config()).matches()) {
            return;
        }
        Path dir = getExtensionsDirectory().toAbsolutePath().normalize();
        Path target = dir.resolve(info.config()).normalize();
        if (!target.startsWith(dir) || Files.exists(target)) {
            return;
        }
        Path staged = target.resolveSibling(target.getFileName() + ".download");
        for (String url : candidates(null, info.config())) {
            try {
                HttpDownloader.DownloadResult result = downloads.downloadToFile(url, staged, null, "text/yaml");
                if (!result.ok() || Files.size(staged) == 0) {
                    continue;
                }
                Files.createDirectories(target.getParent());
                Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (IOException | InterruptedException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        safeDelete(staged);
    }

    // ------------------------------------------------------------ 安装记录

    private void recordInstalled(ExtensionInfo info, String sha256) {
        installRecord.record(info.id(), info.version(), info.kind().name().toLowerCase(Locale.ROOT), sha256);
    }

    /**
     * 这个文件是不是"市场装的、且没被用户改过"。
     *
     * <p>只认安装记录里的 sha256：版本不同可以更新，但内容对不上就说明用户动过手，
     * 宁可拒绝覆盖，也不能把别人的修改冲掉。
     */
    private boolean isManaged(ExtensionInfo info) {
        Optional<ExtensionInstallRegistry.Entry> entry = installRecord.find(info.id());
        if (entry.isEmpty() || blank(entry.get().sha256())) {
            return false;
        }
        Path file = getInstallTarget(info);
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            return entry.get().sha256().equalsIgnoreCase(HttpDownloader.sha256Hex(file));
        } catch (IOException e) {
            return false;
        }
    }

    private boolean isCurrent(ExtensionInfo info) {
        return installRecord.find(info.id())
                .map(entry -> info.version() != null && info.version().equals(entry.version()))
                .orElse(false);
    }

    // ------------------------------------------------------------ 下载地址

    private List<String> candidates(String explicitUrl, String relativePath) {
        List<String> result = new ArrayList<>();
        if (!blank(explicitUrl) && HttpDownloader.isAllowedUrl(explicitUrl)) {
            String url = explicitUrl.trim();
            result.add(url);
            // Release 资产在 github.com 上，直连不通时用加速前缀包一层；
            // 仓库里的 Lua 文件走下面的"索引镜像 + 相对路径"。
            if (url.startsWith("https://github.com/")) {
                for (String proxy : GITHUB_PROXIES) {
                    String candidate = proxy + url;
                    if (HttpDownloader.isAllowedUrl(candidate) && !result.contains(candidate)) {
                        result.add(candidate);
                    }
                }
            }
        }
        // 仓库里的 Lua / 配置文件才按"索引镜像 + 相对路径"推导；
        // jar 是 Release 资产，不在仓库里，只走显式 URL 与它的加速前缀。
        boolean deriveFromMirrors = blank(explicitUrl) || !relativePath.endsWith(".jar");
        if (!deriveFromMirrors) {
            return result;
        }
        for (String indexUrl : getMirrors()) {
            String base = indexUrl.endsWith("/index.json")
                    ? indexUrl.substring(0, indexUrl.length() - "index.json".length())
                    : (indexUrl.endsWith("/") ? indexUrl : indexUrl + "/");
            String candidate = base + relativePath;
            if (HttpDownloader.isAllowedUrl(candidate) && !result.contains(candidate)) {
                result.add(candidate);
            }
        }
        return result;
    }

    private void noteFailure(DownloadMirrors task, String url, Exception error) {
        if (task.noteFailure(url, error)) {
            plugin.getLogger().info("[ExtCloud] 镜像源 " + MirrorEndpoint.hostOf(url)
                    + " 本次任务不可达（" + error.getMessage() + "），后续请求将跳过它。");
        }
        plugin.getLogger().log(Level.FINE, "[ExtCloud] 下载候选失败: " + url + " — " + error.getMessage());
    }

    // ------------------------------------------------------------ 校验

    public static boolean isValidId(String id) {
        return id != null && ID_PATTERN.matcher(id).matches();
    }

    private static boolean validJarFile(ExtensionInfo info) {
        return info.file() != null && FILE_PATTERN.matcher(info.file()).matches()
                && info.file().endsWith(".jar");
    }

    private static boolean validLuaFile(ExtensionInfo info) {
        return info.file() != null && FILE_PATTERN.matcher(info.file()).matches()
                && info.file().endsWith(".lua");
    }

    private String validateJar(Path file) {
        try (JarFile jar = new JarFile(file.toFile())) {
            JarEntry entry = jar.getJarEntry("plugin.yml");
            if (entry == null) {
                return "下载内容不是有效的 Bukkit 插件（缺少 plugin.yml）";
            }
            String yml;
            try (InputStream in = jar.getInputStream(entry)) {
                yml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!yml.contains("main:")) {
                return "plugin.yml 缺少 main 入口";
            }
            if (!yml.matches("(?s).*depend\\s*:.*Lengbanlist.*")) {
                return "不是 Lengbanlist 扩展（plugin.yml 缺少 depend: [Lengbanlist]）";
            }
            return null;
        } catch (IOException e) {
            return "无法读取 jar: " + e.getMessage();
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static void safeDelete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 清理失败不影响结果
        }
    }

    private static String str(JsonObject obj, String key) {
        return obj != null && obj.has(key) && !obj.get(key).isJsonNull()
                ? obj.get(key).getAsString()
                : null;
    }
}
