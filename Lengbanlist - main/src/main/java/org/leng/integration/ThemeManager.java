package org.leng.integration;

import org.bukkit.configuration.file.YamlConfiguration;
import org.json.JSONArray;
import org.json.JSONObject;
import org.leng.Lengbanlist;
import org.leng.network.HttpDownloader;
import org.leng.network.DownloadOptions;
import org.leng.util.ServerScheduler;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.Locale;

public class ThemeManager {

    private static final String CFG_PREFIX = "web.theme";

    public static final Set<String> ALL_BUTTONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "ban", "unban", "mute", "unmute", "warn", "report",
            "audit", "player", "ip", "history", "alts", "broadcast"
    )));

    public static final long MAX_UPLOAD_BYTES = 5L * 1024 * 1024;
    public static final List<String> ALLOWED_EXTENSIONS = Arrays.asList("png", "jpg", "jpeg", "webp", "gif");

    private static final String BING_API = "https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=";
    private static final String BING_FILE_PREFIX = "bing-";
    private static final String WALLPAPER_USER_AGENT = "Lengbanlist-BingWallpaper/1.0";
    private static final int BING_CONNECT_TIMEOUT_MS = 5000;
    private static final int BING_READ_TIMEOUT_MS = 10000;
    private static final long BING_REFRESH_INTERVAL_MS = 6L * 60 * 60 * 1000;
    private static final long MAX_BING_BYTES = 12L * 1024 * 1024;

    private final Lengbanlist plugin;
    private final File webAssetsDir;
    private final Logger logger;

    private volatile String bingFileName = "";
    private volatile long bingFetchedAt;
    private final java.util.concurrent.atomic.AtomicBoolean bingFetching = new java.util.concurrent.atomic.AtomicBoolean();

    // Web 请求线程读、主线程 reload 写，字段整体替换而不是原地修改，因此 volatile 足够。
    private volatile String backgroundType = "default";
    private volatile String backgroundUrl = "";
    private volatile String backgroundFile = "";
    private volatile Set<String> hiddenButtons = new HashSet<>();

    public ThemeManager(Lengbanlist plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.webAssetsDir = new File(plugin.getDataFolder(), "web-assets/background");
        if (!webAssetsDir.exists()) {
            webAssetsDir.mkdirs();
        }
        migrateLegacyThemeYml();
        load();
    }

    private void migrateLegacyThemeYml() {
        File legacy = new File(plugin.getDataFolder(), "theme.yml");
        if (!legacy.exists()) {
            return;
        }
        try {
            if (!plugin.getConfig().contains(CFG_PREFIX + ".background-type")) {
                YamlConfiguration yaml = YamlConfiguration.loadConfiguration(legacy);
                plugin.getConfig().set(CFG_PREFIX + ".background-type", yaml.getString("background-type", "default"));
                plugin.getConfig().set(CFG_PREFIX + ".background-url", yaml.getString("background-url", ""));
                plugin.getConfig().set(CFG_PREFIX + ".background-file", yaml.getString("background-file", ""));
                plugin.getConfig().set(CFG_PREFIX + ".hidden-buttons", yaml.getStringList("hidden-buttons"));
                plugin.saveConfig();
            }
            if (!legacy.delete()) {
                legacy.deleteOnExit();
            }
            logger.info("theme.yml 已迁移到 config.yml 的 " + CFG_PREFIX + " 节（旧文件已移除）");
        } catch (Exception e) {
            logger.warning("theme.yml 迁移失败（将仍读取旧文件）: " + e.getMessage());
        }
    }

    public File getWebAssetsDir() {
        return webAssetsDir;
    }

    public String getBingBackgroundUrl() {
        String name = bingFileName;
        return name.isEmpty() ? "" : "/api/theme/file/" + name;
    }

    public boolean isBingBackgroundEnabled() {
        return plugin.getConfig().getBoolean("web.background.bing-enabled", true);
    }

    public boolean isBingBackgroundStale() {
        String name = bingFileName;
        return name.isEmpty() || System.currentTimeMillis() - bingFetchedAt > BING_REFRESH_INTERVAL_MS;
    }

    public void refreshBingBackgroundAsync() {
        if (!bingFetching.compareAndSet(false, true)) {
            return;
        }
        ServerScheduler.runAsync(plugin, () -> {
            try {
                refreshBingBackground();
            } catch (Throwable t) {
                logger.warning("必应壁纸刷新失败: " + t.getMessage());
            } finally {
                bingFetching.set(false);
            }
        });
    }

    void refreshBingBackground() {
        adoptCachedBingBackground();
        if (!isBingBackgroundEnabled() || !isBingBackgroundStale()) {
            return;
        }
        String path = fetchBingImagePath();
        if (path.isEmpty()) {
            logger.warning("必应壁纸接口未返回可用地址，沿用现有背景");
            return;
        }
        String url = path.startsWith("http") ? path : "https://www.bing.com" + path;
        byte[] data = downloadBingImage(url);
        String extension = imageExtension(data);
        if (extension.isEmpty()) {
            logger.warning("必应壁纸下载内容不是有效图片，沿用现有背景");
            return;
        }
        String name = BING_FILE_PREFIX + dayStamp() + extension;
        Path target = Paths.get(webAssetsDir.getAbsolutePath(), name);
        Path staged = target.resolveSibling(name + ".download");
        try {
            // 上传/下载都先写临时文件再改名，避免 Web 线程读到半张图。
            Files.write(staged, data);
            try {
                Files.move(staged, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(staged, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            try { Files.deleteIfExists(staged); } catch (IOException ignored) {}
            logger.warning("必应壁纸写入失败: " + e.getMessage());
            return;
        }
        bingFileName = name;
        bingFetchedAt = System.currentTimeMillis();
        cleanupBingFiles(name);
        logger.info("必应壁纸已缓存到 web-assets/background/" + name);
    }

    private void adoptCachedBingBackground() {
        File[] files = webAssetsDir.listFiles((dir, n) -> n.startsWith(BING_FILE_PREFIX));
        if (files == null || files.length == 0) {
            return;
        }
        File newest = null;
        for (File file : files) {
            if (!file.isFile() || imageExtension(readHead(file)).isEmpty()) {
                continue;
            }
            if (newest == null || file.lastModified() > newest.lastModified()) {
                newest = file;
            }
        }
        if (newest == null) {
            return;
        }
        bingFileName = newest.getName();
        bingFetchedAt = newest.lastModified();
    }

    private byte[] readHead(File file) {
        try (java.io.InputStream in = Files.newInputStream(file.toPath())) {
            byte[] head = new byte[8];
            int read = in.read(head);
            if (read <= 0) {
                return new byte[0];
            }
            byte[] trimmed = new byte[read];
            System.arraycopy(head, 0, trimmed, 0, read);
            return trimmed;
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private HttpDownloader bingClient() {
        return new HttpDownloader(
                new DownloadOptions(BING_CONNECT_TIMEOUT_MS, BING_READ_TIMEOUT_MS, WALLPAPER_USER_AGENT, true));
    }

    private String fetchBingImagePath() {
        String market = plugin.getConfig().getString("web.background.bing-market", "zh-CN");
        try (HttpDownloader downloads = bingClient()) {
            String body = downloads.get(BING_API + market, "application/json");
            if (body == null || body.trim().isEmpty()) {
                return "";
            }
            JSONArray images = new JSONObject(body).optJSONArray("images");
            if (images == null || images.isEmpty()) {
                return "";
            }
            JSONObject first = images.optJSONObject(0);
            if (first == null) {
                return "";
            }
            String url = first.optString("url", "");
            return url.startsWith("/") || url.startsWith("http") ? url : "";
        } catch (Exception e) {
            return "";
        }
    }

    private byte[] downloadBingImage(String url) {
        try (HttpDownloader downloads = bingClient()) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            final long[] size = {0L};
            downloads.download(url, chunk -> {
                size[0] += chunk.length;
                if (size[0] > MAX_BING_BYTES) {
                    throw new IllegalStateException("必应壁纸超过 " + MAX_BING_BYTES + " 字节上限，已中断下载");
                }
                out.write(chunk, 0, chunk.length);
            }, total -> { });
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private static String imageExtension(byte[] data) {
        if (data == null || data.length < 4) {
            return "";
        }
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) {
            return ".jpg";
        }
        if ((data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return ".png";
        }
        return "";
    }

    /** 上传允许的图片类型比必应壁纸多，额外认 GIF 与 WebP。 */
    private static String detectImageExtension(byte[] data) {
        if (data == null || data.length < 4) {
            return "";
        }
        String basic = imageExtension(data);
        if (!basic.isEmpty()) {
            return basic;
        }
        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8') {
            return ".gif";
        }
        if (data.length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return ".webp";
        }
        return "";
    }

    private static String dayStamp() {
        return new java.text.SimpleDateFormat("yyyyMMdd").format(new java.util.Date());
    }

    private void cleanupBingFiles(String keep) {
        File[] files = webAssetsDir.listFiles((dir, n) -> n.startsWith(BING_FILE_PREFIX) && !n.equals(keep));
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isFile() && !file.delete()) {
                file.deleteOnExit();
            }
        }
    }

    public void load() {
        String type = plugin.getConfig().getString(CFG_PREFIX + ".background-type", "default");
        String url = plugin.getConfig().getString(CFG_PREFIX + ".background-url", "");
        String file = plugin.getConfig().getString(CFG_PREFIX + ".background-file", "");
        if (url != null && !isAllowedBackgroundUrl(url)) {
            logger.warning("config.yml 中的背景地址不是合法的 http(s) URL，已忽略: " + url);
            url = "";
        }
        if (file != null && !isSafeBackgroundFile(file)) {
            logger.warning("config.yml 中的背景文件名不合法，已忽略: " + file);
            file = "";
        }
        backgroundType = type == null || type.isBlank() ? "default" : type;
        backgroundUrl = url == null ? "" : url;
        backgroundFile = file == null ? "" : file;
        hiddenButtons = new HashSet<>(plugin.getConfig().getStringList(CFG_PREFIX + ".hidden-buttons"));
    }

    public void save() {
        ServerScheduler.runSync(plugin, () -> {
            plugin.getConfig().set(CFG_PREFIX + ".background-type", backgroundType);
            plugin.getConfig().set(CFG_PREFIX + ".background-url", backgroundUrl);
            plugin.getConfig().set(CFG_PREFIX + ".background-file", backgroundFile);
            plugin.getConfig().set(CFG_PREFIX + ".hidden-buttons", new ArrayList<>(hiddenButtons));
            plugin.saveConfig();
        });
    }

    public String getBackgroundType() { return backgroundType; }

    public String getBackgroundUrl() { return backgroundUrl; }

    public String getBackgroundFile() { return backgroundFile; }

    /**
     * 只接受 http(s) 地址，且不含引号、括号、反斜杠和控制字符——
     * 面板会把它直接拼进 {@code style.backgroundImage = "url('...')"}，这些字符能逃出 CSS 字符串。
     */
    static boolean isAllowedBackgroundUrl(String url) {
        if (url == null) {
            return true;
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return url.isEmpty() || url.chars().allMatch(Character::isWhitespace);
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '\'' || c == '"' || c == '\\' || c == '(' || c == ')'
                    || c < 0x20 || c == 0x7f) {
                return false;
            }
        }
        try {
            java.net.URI uri = java.net.URI.create(trimmed);
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && uri.getHost() != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static boolean isSafeBackgroundFile(String file) {
        return file == null || file.isEmpty() || file.matches("[a-zA-Z0-9.\\-]+");
    }

    /** @return false 表示地址不合法，调用方应提示用户重新填写 */
    public boolean setBackgroundUrl(String url) {
        String value = url == null ? "" : url.trim();
        if (!isAllowedBackgroundUrl(value)) {
            return false;
        }
        this.backgroundType = value.isEmpty() ? "default" : "url";
        this.backgroundUrl = value;
        save();
        return true;
    }

    public boolean setBackgroundFile(String filename) {
        if (filename != null && !isSafeBackgroundFile(filename)) {
            return false;
        }
        this.backgroundType = filename == null || filename.isEmpty() ? "default" : "upload";
        this.backgroundFile = filename == null ? "" : filename;
        save();
        return true;
    }

    public void resetBackground() {
        this.backgroundType = "default";
        this.backgroundUrl = "";
        this.backgroundFile = "";

        File[] files = webAssetsDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && !f.getName().startsWith(BING_FILE_PREFIX)) {
                    if (!f.delete()) {
                        f.deleteOnExit();
                    }
                }
            }
        }
        save();
    }

    public String saveBackgroundUpload(byte[] data, String originalFilename) throws IOException {
        if (data == null || data.length == 0) {
            throw new IOException("上传内容为空");
        }
        if (data.length > MAX_UPLOAD_BYTES) {
            throw new IOException("文件超过 5MB 上限 (实际 " + data.length + " bytes)");
        }

        String ext = "";
        if (originalFilename != null) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot > 0 && dot < originalFilename.length() - 1) {
                ext = originalFilename.substring(dot + 1).toLowerCase(Locale.ROOT);
            }
        }
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new IOException("不支持的文件扩展名: " + ext + " (允许: " + ALLOWED_EXTENSIONS + ")");
        }
        String detected = detectImageExtension(data);
        if (detected.isEmpty()) {
            throw new IOException("文件内容不是受支持的图片格式");
        }
        // 以文件头为准决定扩展名，避免把伪造扩展名的内容当成图片发出去
        ext = detected.substring(1);

        String safeName = UUID.randomUUID().toString().replace("-", "") + "." + ext;
        Path target = Paths.get(webAssetsDir.getAbsolutePath(), safeName);
        // 先写临时文件再原子改名：Web 线程可能在写入过程中读到半张图。
        Path staged = target.resolveSibling(safeName + ".upload");
        Files.write(staged, data);
        try {
            Files.move(staged, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(staged, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException e) {
            Files.deleteIfExists(staged);
            throw e;
        }

        if (!backgroundFile.isEmpty() && !backgroundFile.equals(safeName)) {
            Path assetsRoot = webAssetsDir.toPath().toAbsolutePath().normalize();
            Path old = assetsRoot.resolve(backgroundFile).normalize();
            if (!old.equals(assetsRoot) && old.startsWith(assetsRoot)) {
                try { Files.deleteIfExists(old); } catch (IOException ignored) {}
            }
        }

        setBackgroundFile(safeName);
        return safeName;
    }

    public Set<String> getHiddenButtons() {
        return Collections.unmodifiableSet(hiddenButtons);
    }

    public void setHiddenButtons(Set<String> buttons) {
        Set<String> filtered = new HashSet<>();
        for (String b : buttons) {
            if (ALL_BUTTONS.contains(b)) filtered.add(b);
        }
        this.hiddenButtons = filtered;
        save();
    }
}
