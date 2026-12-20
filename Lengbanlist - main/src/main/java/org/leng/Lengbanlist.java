package org.leng;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.leng.api.BroadcastService;
import org.leng.api.VanishService;
import org.leng.command.CommandRegistry;
import org.leng.command.LengbanlistCommand;
import org.leng.extension.BuiltinFeatureCatalog;
import org.leng.extension.LengbanlistCoreService;
import org.leng.extension.AutoDurationPolicy;
import org.leng.extension.ExtensionRegistry;
import org.leng.extension.PunishmentAccessGate;
import org.leng.extension.lua.LuaExtensionLoader;
import org.leng.gui.GuiCommands;
import org.leng.gui.GuiSessionStore;
import org.leng.gui.ReportManageGui;
import org.leng.gui.ReportSubmitGui;
import org.leng.gui.ChatWizardManager;
import org.leng.integration.AutoUpdater;
import org.leng.integration.GitHubReleaseClient;
import org.leng.integration.ExtensionMarketClient;
import org.leng.integration.ModelMarketClient;
import org.leng.integration.ModelManager;
import org.leng.integration.ThemeManager;
import org.leng.integration.WebhookNotifier;
import org.leng.listener.ChatListener;
import org.leng.listener.FreezeListener;
import org.leng.listener.GuiCleanupListener;
import org.leng.listener.ModelChoiceListener;
import org.leng.listener.MuteCommandBlockListener;
import org.leng.listener.OpJoinListener;
import org.leng.listener.PlayerJoinListener;
import org.leng.migration.ConfigMigrationManager;
import org.leng.models.Model;
import org.leng.network.HttpDownloader;
import org.leng.network.DownloadOptions;
import org.leng.service.AppealManager;
import org.leng.service.AuditManager;
import org.leng.service.BanManager;
import org.leng.service.BanStatsBroadcaster;
import org.leng.service.ExpiryReminderJob;
import org.leng.service.FreezeManager;
import org.leng.service.IpAssociationManager;
import org.leng.service.MuteManager;
import org.leng.service.ReportManager;
import org.leng.service.SyncManager;
import org.leng.service.WarnManager;
import org.leng.storage.DatabaseManager;
import org.leng.storage.PlayerIdentityResolver;
import org.leng.storage.StorageMigrationManager;
import org.leng.util.ConsoleMessages;
import org.leng.util.ErrorReporter;
import org.leng.util.BStatsMetrics;
import org.leng.util.MessageUtils;
import org.leng.util.ServerScheduler;
import org.leng.web.WebServer;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class Lengbanlist extends JavaPlugin {
    private static volatile Lengbanlist instance;
    public BanManager banManager;
    public MuteManager muteManager;
    public volatile SyncManager syncManager;
    public WarnManager warnManager;
    public volatile AuditManager auditManager;
    public volatile ReportManager reportManager;
    public volatile IpAssociationManager ipAssociationManager;
    public WebServer webServer;
    private ServerScheduler.SchedulerTask broadcastTask;
    private ServerScheduler.SchedulerTask historyCleanupTask;
    private ServerScheduler.SchedulerTask expiryReminderTask;
    private ExpiryReminderJob expiryReminderJob;
    private GuiSessionStore guiSessionStore;
    private GuiCommands.Gui guiCommand;
    private ReportSubmitGui reportSubmitGui;
    private ReportManageGui reportManageGui;
    private volatile ModelMarketClient modelMarketClient;
    private volatile ExtensionMarketClient extensionMarketClient;
    private GuiCommands.Alts altsCommand;
    private CommandRegistry commandRegistry;
    private ExtensionRegistry extensionRegistry;
    private LengbanlistCoreService coreService;
    private PunishmentAccessGate punishmentGate;
    private AutoDurationPolicy durationPolicy;
    private LuaExtensionLoader luaExtensionLoader;
    private boolean isBroadcast;
    private volatile FileConfiguration broadcastFC;
    private volatile BanStatsBroadcaster broadcastManager;
    private volatile FileConfiguration chatConfig;
    private ModelChoiceListener modelChoiceListener;
    private ChatListener chatListener;
    private FreezeListener freezeListener;
    private MuteCommandBlockListener muteCommandBlockListener;
    private String hitokoto;
    private DatabaseManager databaseManager;
    private volatile ThemeManager themeManager;
    private volatile FreezeManager freezeManager;
    private volatile ChatWizardManager chatWizardManager;
    private volatile WebhookNotifier webhookNotifier;
    private volatile AppealManager appealManager;
    private FileConfiguration eulaFC;
    private volatile FileConfiguration storageConfig;
    private BStatsMetrics metrics;

    private boolean eulaAgreed = false;
    private boolean initializationFailed = false;
    // 聊天/命令热路径每次都读 features.* 和 prefix，YAML 路径解析开销不小，这里缓存到配置重载
    private final Map<String, Boolean> featureSwitchCache = new ConcurrentHashMap<>();
    private volatile String cachedMessagePrefix;

    @Override
    public void reloadConfig() {
        super.reloadConfig();
        invalidateRootConfigCaches();
    }

    private void invalidateRootConfigCaches() {
        featureSwitchCache.clear();
        cachedMessagePrefix = null;
    }

@Override
public void onLoad() {
    instance = this;

    ServerScheduler.init(this);

    File eulaFile = new File(getDataFolder(), "eula.yml");
    if (!eulaFile.exists()) {
        eulaFile.getParentFile().mkdirs();
        saveResource("eula.yml", false);
        eulaAgreed = false;
        return;
    }

    eulaFC = YamlConfiguration.loadConfiguration(eulaFile);
    Object agreementValue = eulaFC.get("I have read and agree to the above terms");
    String agreement = agreementValue == null ? "no" : String.valueOf(agreementValue).trim();
    eulaAgreed = "yes".equalsIgnoreCase(agreement) || "true".equalsIgnoreCase(agreement);

    if (!eulaAgreed) {
        return;
    }

    File configFile = new File(getDataFolder(), "config.yml");
    boolean firstLoad = !configFile.exists();
    saveDefaultConfig();
    if (firstLoad && getConfig().getBoolean("model-auto-detect", true)) {
        String language = java.util.Locale.getDefault().getLanguage();
        String detectedModel = language != null && language.toLowerCase(Locale.ROOT).startsWith("zh") ? "Default" : "English";
        getConfig().set("Model", detectedModel);
        try {
            getConfig().save(configFile);
        } catch (IOException e) {
            getLogger().warning(getConsoleMessage("model-detect-save-failed", "error", e.getMessage()));
        }
        getLogger().info(getConsoleMessage("model-detected", "language", language, "model", detectedModel));
    }

    new ConfigMigrationManager(this).migrateRootConfig();

    loadStorageConfig();

    databaseManager = new DatabaseManager(this);
    try {
        databaseManager.initialize();
        new StorageMigrationManager(this, databaseManager).migrateYamlIfNeeded();
        muteManager = new MuteManager(this);
    } catch (Exception e) {
        ErrorReporter.record(this, "数据库初始化失败，插件将停止启用", e);
        initializationFailed = true;
        return;
    }

    banManager = new BanManager(this);
    warnManager = new WarnManager(this);
    punishmentGate = new PunishmentAccessGate(this);
    durationPolicy = new AutoDurationPolicy(this);
    guiSessionStore = new GuiSessionStore();
    guiCommand = new GuiCommands.Gui(this);
    reportSubmitGui = new ReportSubmitGui(this);
    reportManageGui = new ReportManageGui(this);
    webServer = new WebServer(this);

    File modelsDir = new File(getDataFolder(), "models");
    if (!modelsDir.exists()) {
        modelsDir.mkdirs();
    }
    File baseModelFile = new File(modelsDir, "_base.yml");
    if (!baseModelFile.exists()) {
        saveResource("models/_base.yml", false);
        getLogger().info(getConsoleMessage("preset-base"));
    }
    for (String builtin : new String[]{"default", "english"}) {
        File target = new File(modelsDir, builtin + ".yml");
        if (!target.exists()) {
            saveResource("models/" + builtin + ".yml", false);
            getLogger().info(getConsoleMessage("preset-builtin", "name", builtin));
        }
    }

    ModelManager.getInstance();
    File chatConfigFile = new File(getDataFolder(), "chatconfig.yml");
    if (!chatConfigFile.exists()) {
        chatConfigFile.getParentFile().mkdirs();
        saveResource("chatconfig.yml", false);
    }
    chatConfig = YamlConfiguration.loadConfiguration(chatConfigFile);

    loadBroadcastConfig();
}

/**
 * 加载 broadcast.yml。
 *
 * <p>广播是核心自带功能，老版本把开关放在 config.yml 的
 * {@code opensendtime}/{@code sendtime}，迁移交给 {@link ConfigMigrationManager}。
 */
private void loadBroadcastConfig() {
    File broadcastFile = new File(getDataFolder(), "broadcast.yml");
    boolean freshFile = !broadcastFile.exists();
    if (freshFile) {
        broadcastFile.getParentFile().mkdirs();
        saveResource("broadcast.yml", false);
    }
    broadcastFC = YamlConfiguration.loadConfiguration(broadcastFile);
    new ConfigMigrationManager(this).migrateBroadcastConfig(broadcastFile, freshFile);
    isBroadcast = broadcastFC.getBoolean("opensendtime", true);
}

private void loadStorageConfig() {
    File storageFile = new File(getDataFolder(), "storage.yml");
    boolean freshFile = !storageFile.exists();
    if (freshFile) {
        saveResource("storage.yml", false);
    }
    storageConfig = YamlConfiguration.loadConfiguration(storageFile);
    new ConfigMigrationManager(this).migrateStorageConfig(storageFile, freshFile);
}

public FileConfiguration getStorageConfig() {
    return storageConfig;
}

public String getServerName() {
    if (storageConfig == null) {
        return "";
    }
    String name = storageConfig.getString("server-name", "");
    return name == null ? "" : name.trim();
}

public int historyRetentionDays() {
    if (storageConfig != null && storageConfig.contains("database.retention.history-days")) {
        return Math.max(1, storageConfig.getInt("database.retention.history-days", 7));
    }
    return Math.max(1, getConfig().getInt("history-retention-days", 7));
}

@Override
public void onEnable() {
    if (initializationFailed) {
        getLogger().severe("==================================================");
        getLogger().severe(getConsoleMessage("db-init-failed"));
        getLogger().severe("==================================================");
        Bukkit.getPluginManager().disablePlugin(Lengbanlist.this);
        return;
    }

    if (!eulaAgreed) {
        getLogger().severe("==================================================");
        getLogger().severe(getConsoleMessage("eula-required"));
        getLogger().severe(getConsoleMessage("eula-hint"));
        getLogger().severe("==================================================");
        Bukkit.getPluginManager().disablePlugin(Lengbanlist.this);
        return;
    }

    consoleMessage("loading");
    ServerScheduler.runAsync(this, () -> {
        String fetchedHitokoto = fetchRandomQuote();
        if (!Lengbanlist.this.isEnabled()) {
            return;
        }
        ServerScheduler.runTask(this, () -> {
            if (!Lengbanlist.this.isEnabled()) {
                return;
            }
            hitokoto = fetchedHitokoto;
            // 只输出模型文案，不再前置模型名：模型自己的措辞（如"堂主悄悄告诉你"）
            // 已经带了口吻，再挂一个 "Hutao" 是重复；而且这是全插件唯一一条
            // 在 getMessagePrefix() 之后又拼模型名的控制台消息，与 consoleMessage() 的约定不一致。
            consoleMessage("tip", "tip", hitokoto);
        });
    });

    getServer().getPluginManager().registerEvents(new PlayerJoinListener(Lengbanlist.this), Lengbanlist.this);
    chatListener = new ChatListener(Lengbanlist.this);
    getServer().getPluginManager().registerEvents(chatListener, Lengbanlist.this);
    getServer().getPluginManager().registerEvents(new OpJoinListener(Lengbanlist.this), Lengbanlist.this);
    modelChoiceListener = new ModelChoiceListener(Lengbanlist.this);
    getServer().getPluginManager().registerEvents(modelChoiceListener, Lengbanlist.this);
    muteCommandBlockListener = new MuteCommandBlockListener(this);
    getServer().getPluginManager().registerEvents(muteCommandBlockListener, Lengbanlist.this);
    getServer().getPluginManager().registerEvents(new GuiCleanupListener(this), this);
    getServer().getPluginManager().registerEvents(guiCommand, Lengbanlist.this);
    getServer().getPluginManager().registerEvents(reportSubmitGui, Lengbanlist.this);
    getServer().getPluginManager().registerEvents(reportManageGui, Lengbanlist.this);
    freezeListener = new FreezeListener(this);
    getServer().getPluginManager().registerEvents(freezeListener, Lengbanlist.this);

    LengbanlistCommand lbanCmd = new LengbanlistCommand("lban", Lengbanlist.this);
    PluginCommand lban = getCommand("lban");
    if (lban != null) {
        lban.setExecutor(lbanCmd);
        lban.setTabCompleter(lbanCmd);
    }
    altsCommand = new GuiCommands.Alts(this);

    // 扩展注册表先建好并装入内置提供者，命令表随后从它派生。
    extensionRegistry = new ExtensionRegistry(this);
    BuiltinFeatureCatalog.registerCommandProviders(this, extensionRegistry);
    BuiltinFeatureCatalog.registerBuiltinServiceHooks(this, extensionRegistry);
    BuiltinFeatureCatalog.registerFeatureOnlyProviders(this, extensionRegistry);
    coreService = new LengbanlistCoreService(this, extensionRegistry);
    getServer().getServicesManager().register(org.leng.api.LengbanlistCore.class, coreService,
            this, org.bukkit.plugin.ServicePriority.Normal);

    commandRegistry = new CommandRegistry(this, extensionRegistry);
    // 回调必须在命令表就绪后才挂：注册内置提供者期间每次都会通知变更，
    // 提前挂上就会打到还是 null 的 commandRegistry。
    extensionRegistry.setOnChanged(this::refreshFeatureCommands);
    refreshFeatureCommands();

    luaExtensionLoader = new LuaExtensionLoader(this, extensionRegistry);
    luaExtensionLoader.loadAll();

    if (isBroadcast && isFeatureAvailable("broadcast")) {
        startBroadcastTask();
    }

    getServer().getConsoleSender().sendMessage(getConsoleMessage("ready",
            "version", getPluginVersion(),
            "model", ModelManager.getInstance().getCurrentModelName(),
            "server", Bukkit.getServer().getVersion()));

    metrics = new BStatsMetrics(this);
    metrics.addModelUsageChart();

    if (getConfig().getBoolean("features.auto-update", false)) {
        getLogger().info(getConsoleMessage("auto-update"));
        ServerScheduler.runAsyncDelayed(this, this::checkUpdate, 5000);
    } else if (isUpdateCheckEnabled()) {
        ServerScheduler.runAsync(this, GitHubReleaseClient::checkUpdate);
    }

    if (getConfig().getBoolean("web.enabled", false)) {
        if (webServer.start()) {
            getThemeManager().refreshBingBackgroundAsync();
        }
    }

    if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
        new org.leng.integration.PlaceholderAPIHook(Lengbanlist.this).register();
        getServer().getConsoleSender().sendMessage(getMessagePrefix() + getConsoleMessage("placeholder-hook"));
    }

    startHistoryCleanupTask();
    startIdentityBackfillTask();

    if (isFeatureAvailable("sync")) {
        getSyncManager().startAutoSync();
    }

    if (isFeatureAvailable("expiry-reminder")) {
        long periodTicks = Math.max(20L, getConfig().getInt("expiry-reminder.interval", 60) * 20L);
        if (expiryReminderJob == null) expiryReminderJob = new ExpiryReminderJob(this);
        expiryReminderTask = ServerScheduler.runTaskTimerAsynchronously(this, expiryReminderJob, 200L, periodTicks);
    }
}

public void refreshFeatureCommands() {
    commandRegistry.refreshCommands();
    getLogger().fine("功能命令刷新完成(features.* 变更已生效)。");
}

public boolean reloadWebServer() {
    boolean enabled = getConfig().getBoolean("web.enabled", false);
    if (enabled && !webServer.isRunning()) {
        return webServer.start();
    } else if (!enabled && webServer.isRunning()) {
        webServer.stop();
        return true;
    } else if (enabled && webServer.isRunning()) {
        webServer.stop();
        return webServer.start();
    }
    return true;
}

public void reloadStorageConfig() {
    loadStorageConfig();
}

/** 配置重载后清掉监听器里的配置快照，让下一次事件读取新值。 */
public void invalidateListenerConfigCaches() {
    if (freezeListener != null) {
        freezeListener.invalidateConfigCache();
    }
    if (muteCommandBlockListener != null) {
        muteCommandBlockListener.invalidateConfigCache();
    }
}

public void restartScheduledTasks() {
    isBroadcast = broadcastFC != null
            ? broadcastFC.getBoolean("opensendtime", true)
            : getConfig().getBoolean("opensendtime", true);
    if (broadcastTask != null) {
        broadcastTask.cancel();
        broadcastTask = null;
    }
    if (isBroadcast && isFeatureAvailable("broadcast")) {
        startBroadcastTask();
    }

    if (expiryReminderTask != null) {
        expiryReminderTask.cancel();
        expiryReminderTask = null;
    }
    if (isFeatureAvailable("expiry-reminder")) {
        long periodTicks = Math.max(20L, getConfig().getInt("expiry-reminder.interval", 60) * 20L);
        if (expiryReminderJob == null) expiryReminderJob = new ExpiryReminderJob(this);
        expiryReminderTask = ServerScheduler.runTaskTimerAsynchronously(this, expiryReminderJob, 200L, periodTicks);
    }

}

@Override
public void onDisable() {
    getServer().getConsoleSender().sendMessage(getMessagePrefix() + getConsoleMessage("shutdown"));

    if (historyCleanupTask != null) historyCleanupTask.cancel();
    if (expiryReminderTask != null) expiryReminderTask.cancel();
    if (broadcastTask != null) {
        broadcastTask.cancel();
        broadcastTask = null;
    }
    saveBroadcastConfig();
    if (webhookNotifier != null) webhookNotifier.stop();
    // 先摘服务，避免其他插件拿着失效的门面继续调用
    getServer().getServicesManager().unregisterAll(this);
    if (extensionRegistry != null) {
        // 停服期间不再触发命令刷新，否则会在注销过程中反复重建命令
        extensionRegistry.setOnChanged(null);
        extensionRegistry.unregisterAll();
    }
    if (commandRegistry != null) {
        commandRegistry.unregisterAll();
    }
    if (syncManager != null) {
        syncManager.stopAutoSync();
    }
    if (webServer != null) webServer.stop();
    closeIntegrationClients();

    try {
        if (metrics != null) {
            metrics.shutdown();
        }
    } catch (Exception e) {
        getLogger().warning("关闭 bStats 统计时出错: " + e.getMessage());
    }

    if (databaseManager != null) {
        shutdownStorage();
    }

    getServer().getConsoleSender().sendMessage(getMessagePrefix() + getConsoleMessage("farewell"));
}

void shutdownStorage() {
    try {
        if (databaseManager != null) {
            databaseManager.close();
        }
    } catch (Exception e) {
        getLogger().warning("关闭数据库时出错: " + e.getMessage());
    }
}

    private int configuredBroadcastIntervalMinutes() {
        return broadcastFC != null ? broadcastFC.getInt("sendtime", 5) : 5;
    }

    private void startBroadcastTask() {
        if (broadcastTask != null) {
            broadcastTask.cancel();
            broadcastTask = null;
        }
        // 间隔最小 1 分钟：0 或负数会让 runTaskTimer 以极大频率刷屏
        long interval = Math.max(configuredBroadcastIntervalMinutes(), 1) * 1200L;
        broadcastTask = ServerScheduler.runTaskTimer(this, getBroadcastManager(), 200L, interval);
    }

    /** 释放各集成模块按需创建的 HTTP 客户端，避免停服/重载后留下线程。 */
    private void closeIntegrationClients() {
        closeQuietly(modelMarketClient, "模型市场");
        closeQuietly(extensionMarketClient, "扩展市场");
        closeQuietly(ipAssociationManager, "IP 关联");
        try {
            org.leng.integration.IpGeoLocator.closeShared();
        } catch (Exception e) {
            getLogger().warning("关闭 IP 归属地客户端时出错: " + e.getMessage());
        }
    }

    private void closeQuietly(AutoCloseable closeable, String name) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception e) {
            getLogger().warning("关闭" + name + "网络客户端时出错: " + e.getMessage());
        }
    }

    private void startIdentityBackfillTask() {
        if (storageConfig != null && !storageConfig.getBoolean("database.identity-backfill", true)) {
            return;
        }
        ServerScheduler.runAsyncDelayed(this, () -> {
            long start = System.currentTimeMillis();
            try {
                int filled = databaseManager.backfillIdentityUuids(200);
                if (filled > 0) {
                    getLogger().info("身份层回填完成：为 " + filled + " 条历史记录补上了 UUID（耗时 "
                            + (System.currentTimeMillis() - start) + " 毫秒）");
                }
            } catch (Exception e) {
                getLogger().warning("身份层回填失败，下次启动会自动重试: " + e.getMessage());
            }
        }, 200L);
    }

    private void startHistoryCleanupTask() {
        historyCleanupTask = ServerScheduler.runTaskTimerAsynchronously(this, () -> {
            try {
                databaseManager.deactivateExpiredBans();
                boolean removed = databaseManager.cleanupOldData(historyRetentionDays());

                if (removed) {
                    databaseManager.reclaimSpace();
                }
            } catch (Exception e) {

                getLogger().warning("历史数据维护任务执行出错: " + e.getMessage());
            }
        }, 6000L, 72000L);
    }

    public String getMessagePrefix() {
        String cached = cachedMessagePrefix;
        if (cached != null) {
            return cached;
        }
        String configured = getConfig().getString("prefix", "§b[Lengbanlist]§r ");
        cached = configured == null ? "" : configured;
        cachedMessagePrefix = cached;
        return cached;
    }

    /**
     * 取一条模型化的控制台文案。迁移器等内部组件也需要复用同一套文案。
     */
    public String getConsoleMessage(String key, String... placeholders) {
        Model model = ModelManager.getCurrentModel();
        String template = model == null ? "" : model.getConsoleMessage(key);
        if (template == null || template.isEmpty()) {
            return ConsoleMessages.builtIn(key, placeholders);
        }
        return ConsoleMessages.fill(template, placeholders);
    }

    private void consoleMessage(String key, String... placeholders) {
        String text = getConsoleMessage(key, placeholders);
        if (!text.isEmpty()) {
            getServer().getConsoleSender().sendMessage(getMessagePrefix() + text);
        }
    }

    public static Lengbanlist getInstance() {
        return instance;
    }

    /**
     * 扩展注册表。门控与命令表都以它为准。
     *
     * <p>{@link #isFeatureSwitchOn(String)} 只回答"配置里的开关是不是 true"，
     * 不回答"这个功能现在能不能用"——后者必须问
     * {@code getExtensionRegistry().isFeatureAvailable(feature)}，
     * 否则未安装的扩展会被当成已启用。
     */
    public ExtensionRegistry getExtensionRegistry() {
        return extensionRegistry;
    }

    /**
     * 隐身扩展提供的只读/切换服务；扩展没装时返回 {@code null}。
     *
     * <p>核心的查询、举报目标列表与箱子菜单只通过它读取隐身状态，
     * 不再持有 {@code VanishManager}——功能搬走之后核心仍然编译得过、跑得动。
     */
    public VanishService getVanishService() {
        ExtensionRegistry registry = extensionRegistry;
        return registry == null ? null : registry.getHook("vanish", VanishService.class);
    }

    public boolean isVanished(Player player) {
        VanishService service = getVanishService();
        return service != null && service.isVanished(player);
    }

    public int getVanishedPlayerCount() {
        VanishService service = getVanishService();
        return service == null ? 0 : service.count();
    }

    /** 观察者能不能看见隐身玩家；没有隐身扩展时人人可见。 */
    public boolean canSeeVanishedPlayers(Player viewer) {
        VanishService service = getVanishService();
        return service == null || service.canSee(viewer);
    }

    /** 广播服务。广播已回归核心，因此正常情况下不会为 {@code null}。 */
    public BroadcastService getBroadcastService() {
        ExtensionRegistry registry = extensionRegistry;
        return registry == null ? null : registry.getHook("broadcast", BroadcastService.class);
    }

    public BanStatsBroadcaster getBroadcastManager() {
        if (broadcastManager == null) {
            synchronized (this) {
                if (broadcastManager == null) {
                    broadcastManager = new BanStatsBroadcaster(this);
                }
            }
        }
        return broadcastManager;
    }

    public FileConfiguration getBroadcastConfig() {
        return broadcastFC;
    }

    /** 重建而不是原地 load，避免定时任务读到半加载的配置。 */
    public void reloadBroadcastConfig(File broadcastFile)
            throws IOException, InvalidConfigurationException {
        FileConfiguration loaded = new YamlConfiguration();
        loaded.load(broadcastFile);
        broadcastFC = loaded;
        new ConfigMigrationManager(this).migrateBroadcastConfig(broadcastFile);
        isBroadcast = loaded.getBoolean("opensendtime", true);
    }

    public void saveBroadcastConfig() {
        FileConfiguration config = broadcastFC;
        if (config == null) {
            return;
        }
        try {
            config.save(new File(getDataFolder(), "broadcast.yml"));
        } catch (IOException e) {
            ErrorReporter.record(this, "保存 broadcast.yml 失败", e);
        }
    }

    /**
     * 处罚放行闸门。命令与 Web 面板都必须经它判断"能不能罚"，
     * 不要直接调用权重实现——闸门才负责"策略缺席时一律放行"的兜底。
     */
    public PunishmentAccessGate getPunishmentGate() {
        return punishmentGate;
    }

    /**
     * 自动时长闸门。使用 auto 时长的命令必须经它取时长，
     * 不要直接调用升级实现——闸门才负责"策略缺席时按警告数兜底"。
     */
    public AutoDurationPolicy getDurationPolicy() {
        return durationPolicy;
    }

    /**
     * 统一门控：功能是否生效 = 归属扩展已安装 <b>且</b> {@code features.<key>} 为 true。
     *
     * <p>所有判断"这个功能现在能不能用"的地方都必须走这里，而不是
     * {@link #isFeatureSwitchOn(String)}——后者只回答"配置里的开关是不是 true"，
     * 对未安装的扩展会给出误导性的 true。注册表尚未建立时（onLoad 阶段）
     * 自动退回只看开关。
     */
    public boolean isFeatureAvailable(String feature) {
        ExtensionRegistry registry = extensionRegistry;
        return registry == null ? isFeatureSwitchOn(feature) : registry.isFeatureAvailable(feature);
    }

    public boolean isFeatureSwitchOn(String feature) {
        Boolean cached = featureSwitchCache.get(feature);
        if (cached == null) {
            cached = getConfig().getBoolean("features." + feature, true);
            featureSwitchCache.put(feature, cached);
        }
        return cached;
    }

    /** Lua 扩展加载器。装载在此处发生，重载与列表也走它——别绕过去直接动 extensions/ 目录。 */
    public LuaExtensionLoader getLuaExtensionLoader() {
        return luaExtensionLoader;
    }

    /** 封禁提示屏开关（config.yml 的 ban-screen）。 */
    public boolean isBanScreenEnabled() {
        return getConfig().getBoolean("ban-screen", true);
    }

    /** OP 进服更新提示开关（config.yml 的 update-check.notify）。 */
    public boolean isUpdateNoticeEnabled() {
        return getConfig().getBoolean("update-check.notify", true);
    }

    public boolean isUpdateCheckEnabled() {
        return getConfig().getBoolean("update-check.enabled", true);
    }

    /** 命令注册表。{@code /lban} 用它分派扩展提供的子命令（见 {@code CommandSpec.parent}）。 */
    public CommandRegistry getCommandRegistry() {
        return commandRegistry;
    }

    public void sendFeatureDisabledMessage(CommandSender sender) {
        MessageUtils.sendMessage(sender, getMessagePrefix() + "§c该功能已被管理员禁用。");
    }

    public boolean isAutoBroadcastEnabled() {
        return isBroadcast;
    }

    /**
     * 开关自动广播。
     *
     * <p>只写 broadcast.yml 的 {@code opensendtime}；{@code features.broadcast}
     * 是更上层的总开关，由管理员改配置，不在命令里动。
     */
    public void setAutoBroadcastEnabled(boolean enabled) {
        this.isBroadcast = enabled;
        FileConfiguration config = broadcastFC;
        if (config != null) {
            config.set("opensendtime", enabled);
            saveBroadcastConfig();
        } else {
            getConfig().set("opensendtime", enabled);
            saveConfig();
        }
        if (broadcastTask != null) {
            broadcastTask.cancel();
            broadcastTask = null;
        }
        if (enabled && isFeatureAvailable("broadcast")) {
            startBroadcastTask();
        }
    }

    public String toggleAutoBroadcast() {
        setAutoBroadcastEnabled(!isAutoBroadcastEnabled());
        return isAutoBroadcastEnabled() ? "§a已开启" : "§c已关闭";
    }

    public ModelManager getModelManager() {
        return ModelManager.getInstance();
    }

    public String getPluginVersion() {
        return getDescription().getVersion();
    }

    public SyncManager getSyncManager() {
        if (syncManager == null) {
            synchronized (this) {
                if (syncManager == null) {
                    syncManager = new SyncManager(this);
                }
            }
        }
        return syncManager;
    }

    public BanManager getBanManager() {
        return banManager;
    }

    public MuteManager getMuteManager() {
        return muteManager;
    }

    public WarnManager getWarnManager() {
        return warnManager;
    }

    public GuiSessionStore getGuiSessionStore() {
        return guiSessionStore;
    }

    public ReportSubmitGui getReportSubmitGui() {
        return reportSubmitGui;
    }

    public ReportManageGui getReportManageGui() {
        return reportManageGui;
    }

    public ModelMarketClient getModelMarketClient() {
        if (modelMarketClient == null) {
            synchronized (this) {
                if (modelMarketClient == null) {
                    modelMarketClient = new ModelMarketClient(this);
                }
            }
        }
        return modelMarketClient;
    }

    /** 云端扩展市场。首次使用时才建，避免没人用还占一个下载客户端。 */
    public ExtensionMarketClient getExtensionMarketClient() {
        if (extensionMarketClient == null) {
            synchronized (this) {
                if (extensionMarketClient == null) {
                    extensionMarketClient = new ExtensionMarketClient(this);
                }
            }
        }
        return extensionMarketClient;
    }

    public GuiCommands.Alts getAltsCommand() {
        return altsCommand;
    }

    public AuditManager getAuditManager() {
        if (auditManager == null) {
            synchronized (this) {
                if (auditManager == null) {
                    auditManager = new AuditManager(this);
                }
            }
        }
        return auditManager;
    }

    public WebhookNotifier getWebhookNotifier() {
        if (webhookNotifier == null) {
            synchronized (this) {
                if (webhookNotifier == null) {
                    webhookNotifier = new WebhookNotifier(this);
                }
            }
        }
        return webhookNotifier;
    }

    public ReportManager getReportManager() {
        if (reportManager == null) {
            synchronized (this) {
                if (reportManager == null) {
                    reportManager = new ReportManager(this);
                }
            }
        }
        return reportManager;
    }

    public AppealManager getAppealManager() {
        if (appealManager == null) {
            synchronized (this) {
                if (appealManager == null) {
                    appealManager = new AppealManager(this);
                }
            }
        }
        return appealManager;
    }

    public IpAssociationManager getIpAssociationManager() {
        if (ipAssociationManager == null) {
            synchronized (this) {
                if (ipAssociationManager == null) {
                    ipAssociationManager = new IpAssociationManager(this);
                }
            }
        }
        return ipAssociationManager;
    }

    public WebServer getWebServer() {
        return webServer;
    }

    public ChatListener getChatListener() {
        return chatListener;
    }

    public DatabaseManager getDatabaseManager() {
        return databaseManager;
    }

    public PlayerIdentityResolver getIdentityResolver() {
        return databaseManager.getIdentityResolver();
    }

    public ThemeManager getThemeManager() {
        if (themeManager == null) {
            synchronized (this) {
                if (themeManager == null) {
                    themeManager = new ThemeManager(this);
                }
            }
        }
        return themeManager;
    }

    public FreezeManager getFreezeManager() {
        if (freezeManager == null) {
            synchronized (this) {
                if (freezeManager == null) {
                    freezeManager = new FreezeManager(this);
                }
            }
        }
        return freezeManager;
    }

    public ChatWizardManager getChatWizardManager() {
        if (chatWizardManager == null) {
            synchronized (this) {
                if (chatWizardManager == null) {
                    chatWizardManager = new ChatWizardManager(this);
                }
            }
        }
        return chatWizardManager;
    }

    public FileConfiguration getChatConfig() {
        return chatConfig;
    }

    /** 重建而不是原地 load，避免聊天异步线程读到半加载的配置。 */
    public void reloadChatConfig(File chatConfigFile) throws IOException, InvalidConfigurationException {
        FileConfiguration loaded = new YamlConfiguration();
        loaded.load(chatConfigFile);
        chatConfig = loaded;
    }

    public String fetchRandomQuote() {
        try (HttpDownloader downloads = new HttpDownloader(
                new DownloadOptions(3000, 3000, "Mozilla/5.0", true))) {
            String jsonResponse = downloads.get("https://v1.hitokoto.cn/", "*/*");
            JsonObject json = JsonParser.parseString(jsonResponse).getAsJsonObject();
            String text = json.has("hitokoto") ? json.get("hitokoto").getAsString() : "";
            String from = json.has("from") ? json.get("from").getAsString() : "";
            if (text.isEmpty()) {
                return "我不说了，嘿嘿~";
            }
            return from.isEmpty() ? text : text + " —— " + from;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "我不说了，嘿嘿~";
        } catch (Exception e) {
            return "我不说了，嘿嘿~";
        }
    }

    public void checkUpdate() {
        new AutoUpdater(this).checkAndAutoUpdate();
    }

    public boolean isFoliaServer() {
        return ServerScheduler.isFolia();
    }
}
