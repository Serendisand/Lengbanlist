package org.leng.extension;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;
import org.leng.Lengbanlist;
import org.leng.api.ApiVersion;
import org.leng.api.CommandRegistrar;
import org.leng.api.CommandSpec;
import org.leng.api.ExtensionConfig;
import org.leng.api.ExtensionContext;
import org.leng.api.ExtensionLoadException;
import org.leng.api.LengbanlistExtension;
import org.leng.api.SelfGatedExtension;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 扩展注册表：核心的"功能提供者"总账。
 *
 * <p>它同时管理两类提供者，两者走<b>完全相同</b>的注册路径：
 *
 * <ul>
 *   <li><b>内置</b>：仍是核心 jar 里的代码，由 {@link BuiltinFeatureCatalog} 注册。
 *       它们存在的意义是让"功能由提供者声明"这件事从第一天就成立，
 *       这样 Phase 1-3 把它们搬出 jar 时不需要再改机制。</li>
 *   <li><b>外部</b>：独立的 Bukkit 插件，通过 {@code LengbanlistCore.enable} 注册。</li>
 * </ul>
 *
 * <p>它同时是<b>统一门控</b>的唯一入口：{@link #isFeatureAvailable(String)}
 * 把"功能键"解析为"归属提供者 + 开关"两个条件。
 */
public final class ExtensionRegistry {

    private final Lengbanlist plugin;
    // 注册/重载发生在主线程，isFeatureAvailable 会被异步聊天与 Web 线程调用；
    // 用同步包装保住线程安全，同时保留 LinkedHashMap 的注册顺序。
    private final Map<String, Registration> byId =
            Collections.synchronizedMap(new LinkedHashMap<>());
    // 功能键查询在每条聊天/命令的热路径上，换成并发 Map 避免全局锁
    private final Map<String, Registration> byFeature = new java.util.concurrent.ConcurrentHashMap<>();

    /** 注册表发生变化（新增/移除扩展）时回调，用于刷新命令表。 */
    private volatile Runnable onChanged;

    public ExtensionRegistry(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    public void setOnChanged(Runnable onChanged) {
        this.onChanged = onChanged;
    }

    // ---------------------------------------------------------------- 注册

    /**
     * 注册并启用一个扩展。
     *
     * <p>会先校验 id 与 {@code requiredApi}，再建立上下文并调用
     * {@link LengbanlistExtension#onEnable}。启用失败时本次注册会被完整回滚，
     * 不留半截状态。
     */
    public ExtensionContext register(LengbanlistExtension extension) throws ExtensionLoadException {
        if (extension == null) {
            throw new ExtensionLoadException("扩展实例为空");
        }
        String id = extension.id();
        if (id == null || id.isBlank()) {
            throw new ExtensionLoadException("扩展 id 为空");
        }
        if (byId.containsKey(id)) {
            throw new ExtensionLoadException("扩展 id 已被占用: " + id);
        }
        // 契约版本与插件版本解耦：插件发 3.0 不会把按 2.x 契约写的扩展全部挡掉
        String apiVersion = ApiVersion.CONTRACT_VERSION;
        if (!ApiVersion.satisfies(extension.requiredApi(), apiVersion)) {
            throw new ExtensionLoadException("扩展 " + id + " 需要的契约版本 " + extension.requiredApi()
                    + " 与当前契约 " + apiVersion + " 不兼容");
        }

        Registration reg = new Registration(extension);
        byId.put(id, reg);

        // 扩展主类通常同时是 Bukkit 插件（设计上如此），据此决定配置目录与日志前缀；
        // 内置提供者没有自己的插件，落在核心数据目录下的 extensions/ 里。
        Plugin owner = extension instanceof Plugin bukkitPlugin ? bukkitPlugin : null;
        DefaultExtensionContext context = new DefaultExtensionContext(plugin, this, id, new Registrar(reg), reg.hooks, owner);
        reg.context = context;
        // 迁移必须赶在 onEnable 之前：扩展（尤其是 Lua）会在启用时把配置读进内存，
        // 之后再写文件，它这一轮看不到迁移结果。
        migrateLegacyToggles(extension, context);
        try {
            extension.onEnable(context);
        } catch (Throwable t) {
            byId.remove(id);
            // 回滚必须连 onDisable 一起调：扩展可能已经起了定时任务或占了别的资源，
            // 只从索引里摘掉的话，那些东西会一直活着，而且再也没人拿得到句柄。
            try {
                extension.onDisable();
            } catch (Throwable cleanup) {
                plugin.getLogger().warning("回滚扩展 " + id + " 时出错: " + cleanup);
            }
            throw new ExtensionLoadException("扩展 " + id + " 启用失败: "
                    + (t.getMessage() == null ? t.toString() : t.getMessage()), t);
        }

        for (CommandSpec spec : reg.commands) {
            byFeature.putIfAbsent(spec.feature(), reg);
        }
        // 只提供钩子、没有命令的功能（如免疫系统）也要登记功能键归属，
        // 否则 isFeatureAvailable 会把它当"未知功能"而只看向开关。
        for (String feature : extension.features()) {
            if (feature != null && !feature.isBlank()) {
                byFeature.putIfAbsent(feature, reg);
            }
        }
        notifyChanged();
        return context;
    }

    /** 停用并移除一个扩展，连带注销它注册过的命令。 */
    public void unregister(String extensionId) {
        Registration reg = byId.remove(extensionId);
        if (reg == null) {
            return;
        }
        reg.enabled = false;
        reg.hooks.clear();
        synchronized (byFeature) {
            byFeature.values().removeIf(r -> r == reg);
        }
        try {
            reg.extension.onDisable();
        } catch (Exception e) {
            plugin.getLogger().warning("扩展 " + extensionId + " 停用时出错: " + e);
        }
        notifyChanged();
    }

    public void unregisterAll() {
        List<String> ids;
        synchronized (byId) {
            ids = new ArrayList<>(byId.keySet());
        }
        for (String id : ids) {
            unregister(id);
        }
    }

    private void notifyChanged() {
        Runnable hook = onChanged;
        if (hook != null) {
            try {
                hook.run();
            } catch (Throwable t) {
                plugin.getLogger().warning("刷新扩展命令表时出错: " + t);
            }
        }
    }

    // ---------------------------------------------------------------- 查询

    public boolean isRegistered(String extensionId) {
        return byId.containsKey(extensionId);
    }

    public Set<String> getRegisteredExtensionIds() {
        synchronized (byId) {
            return Collections.unmodifiableSet(new LinkedHashSet<>(byId.keySet()));
        }
    }

    /** 全部已注册扩展贡献的命令声明，按注册顺序（内置在前）。 */
    public List<CommandSpec> commandSpecs() {
        List<CommandSpec> specs = new ArrayList<>();
        synchronized (byId) {
            for (Registration reg : byId.values()) {
                if (reg.enabled) {
                    synchronized (reg) {
                        specs.addAll(reg.commands);
                    }
                }
            }
        }
        return specs;
    }

    /**
     * 外部 Java 扩展的快照，给 {@code /lban ext list} 用。
     *
     * <p>只列 {@code extension instanceof Plugin} 的扩展——内置提供者数量太多，Lua 扩展由
     * {@code LuaExtensionLoader} 自己列，两边不重复。
     */
    public List<ExtensionInfo> externalExtensions() {
        List<ExtensionInfo> result = new ArrayList<>();
        synchronized (byId) {
            for (Registration reg : byId.values()) {
                if (!(reg.extension instanceof Plugin)) {
                    continue;
                }
                boolean selfGated = reg.extension instanceof SelfGatedExtension;
                boolean on = reg.enabled && (selfGated
                        ? ((SelfGatedExtension) reg.extension).isFeatureEnabled(reg.extension.id())
                        : plugin.isFeatureSwitchOn(reg.extension.id()));
                String configPath = "";
                if (reg.context != null) {
                    try {
                        configPath = reg.context.config().file().getPath();
                    } catch (Exception e) {
                        configPath = "";
                    }
                }
                result.add(new ExtensionInfo(reg.extension.id(), reg.extension.name(),
                        reg.extension.version(), on, configPath));
            }
        }
        return result;
    }

    /**
     * 打开/关闭一个外部 Java 扩展：写它自己配置里的 {@code enabled}，再刷新命令表。
     *
     * <p>不卸载扩展——注册表里的钩子仍然在，但门控每次现读配置，所以关掉后立即失效；
     * 重新打开时命令会重新注册。监听器需要扩展自己在入口查 {@code isFeatureAvailable}。
     *
     * @return 不是外部 Java 扩展（或写配置失败）时返回 false
     */
    public boolean setExternalEnabled(String extensionId, boolean enabled) {
        Registration reg = byId.get(extensionId);
        if (reg == null || !(reg.extension instanceof Plugin)
                || !(reg.extension instanceof SelfGatedExtension) || reg.context == null) {
            return false;
        }
        try {
            ExtensionConfig config = reg.context.config();
            config.raw().set("enabled", enabled);
            config.save();
            notifyChanged();
            return true;
        } catch (Exception e) {
            plugin.getLogger().warning("切换扩展 " + extensionId + " 开关失败: " + e);
            return false;
        }
    }

    /** {@link #externalExtensions()} 的一行。 */
    public record ExtensionInfo(String id, String name, String version,
                                boolean enabled, String configPath) {
    }

    /** 某个功能键归属的扩展 id；未知返回 {@code null}。 */
    public String getFeatureOwnerId(String feature) {
        Registration reg = byFeature.get(feature);
        return reg == null ? null : reg.extension.id();
    }

    /**
     * 取某个功能键归属扩展注册的钩子。
     *
     * <p>没有归属扩展、或该扩展没注册这种钩子时返回 {@code null}——
     * 调用方据此回落到默认行为，这正是"扩展缺席不等于功能失效"的实现方式。
     */
    public <T> T getHook(String feature, Class<T> type) {
        Registration reg = byFeature.get(feature);
        return reg == null ? null : reg.hooks.get(type);
    }

    /**
     * 统一门控：功能是否生效 = 归属提供者已启用 <b>且</b> 开关为 true。
     *
     * <p>对内置提供者而言"已启用"恒为真、开关来自 {@code config.yml} 的
     * {@code features.<key>}，因此行为与改造前完全一致；对外部扩展而言，未安装的扩展
     * 自然不生效——这正是"已安装 且 开启"的语义，且修掉了"缺失键默认 true"带来的误导。
     *
     * <p>开关的来源由提供者自己决定：实现 {@link SelfGatedExtension} 的扩展
     * （如 Lua 扩展）从自己的目录读，其余仍读核心配置。两处不会同时生效。
     *
     * <p>未知功能键沿用旧语义（只看开关），以免尚未登记的功能被静默关闭。
     */
    public boolean isFeatureAvailable(String feature) {
        Registration reg = byFeature.get(feature);
        if (reg == null) {
            // 扩展在 onEnable 期间还没来得及把命令/功能键交上来，此时按 id 认领一次：
            // context.isFeatureAvailable(自己的 id) 在启用过程中也要答得出来。
            reg = byId.get(feature);
        }
        if (reg == null) {
            return plugin.isFeatureSwitchOn(feature);
        }
        return reg.enabled && isEnabled(reg, feature);
    }

    private boolean isEnabled(Registration reg, String feature) {
        return reg.extension instanceof SelfGatedExtension self
                ? self.isFeatureEnabled(feature)
                : plugin.isFeatureSwitchOn(feature);
    }

    /**
     * 该功能是否由<b>核心自带</b>的提供者提供（区别于用户装进来的扩展）。
     *
     * <p>{@code /lban help} 拿它决定要不要自动补行：内置命令在模型文件的 help 列表里是手工
     * 编排的（分区标题、运算符说明、刻意省略若干条），自动补行会搅乱那份编排；而用户装的
     * 扩展改不了别人的模型文件，它们提供的命令必须自动出现，否则装完没人知道有哪些命令。
     */
    public boolean isBuiltinProvided(String feature) {
        Registration reg = byFeature.get(feature);
        return reg != null && reg.extension instanceof BuiltinFeatureCatalog.CoreProvided;
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 把旧版核心 {@code config.yml} 里的 {@code features.<键>} 搬进自带开关的扩展配置。
     *
     * <p>扩展的开关应当只有一个来源。迁移只在扩展配置里还没有对应键时写一次，
     * 之后核心那个键就被彻底忽略——不做长期双读，避免再次出现"两处开关互相覆盖"。
     * 扩展没装时旧键会留在用户配置里，装上后第一次注册时自动消费掉。
     *
     * <p>要迁移的功能键必须由 {@link LengbanlistExtension#features()} 声明：
     * 命令里的功能键要到 {@code onEnable} 才交上来，赶不上迁移窗口。
     */
    private void migrateLegacyToggles(LengbanlistExtension extension, DefaultExtensionContext context) {
        if (!(extension instanceof SelfGatedExtension)) {
            return;
        }
        try {
            FileConfiguration core = plugin.getConfig();
            if (core == null) {
                return;
            }
            String legacyKey = null;
            boolean legacyEnabled = true;
            for (String feature : extension.features()) {
                if (feature == null || feature.isBlank()) {
                    continue;
                }
                String key = "features." + feature;
                if (!core.contains(key)) {
                    continue;
                }
                if (legacyKey == null) {
                    legacyKey = key;
                    legacyEnabled = core.getBoolean(key, true);
                } else if (legacyEnabled != core.getBoolean(key, true)) {
                    plugin.getLogger().warning("config.yml 的 " + key + " 与 " + legacyKey
                            + " 值不一致，迁移时以 " + legacyKey + " 为准");
                }
            }
            if (legacyKey == null) {
                return;
            }
            ExtensionConfig target = context.config();
            // 扩展自己的开关统一是顶层 enabled（LuaExtension 与 setExternalEnabled 都读写它）。
            // 旧版把值搬成 features.<id>，扩展根本不读那个键，等于开关悄悄失效。
            if (target.raw().contains("enabled")) {
                plugin.getLogger().warning("config.yml 的 " + legacyKey
                        + " 已废弃：开关现在由扩展 " + extension.id()
                        + " 自己管（配置里的 enabled），这一行可以删掉");
                return;
            }
            target.raw().set("enabled", legacyEnabled);
            target.save();
            plugin.getLogger().info("已把 config.yml 的 " + legacyKey
                    + "=" + legacyEnabled + " 迁移为扩展 " + extension.id() + " 的 enabled");
        } catch (Exception e) {
            // 迁移失败最多是开关留在原处，绝不能让扩展加载失败
            plugin.getLogger().warning("迁移扩展 " + extension.id() + " 的旧开关失败: " + e);
        }
    }

    private static final class Registration {
        private final LengbanlistExtension extension;
        private final List<CommandSpec> commands = new ArrayList<>();
        private final ExtensionHookRegistry hooks = new ExtensionHookRegistry();
        private volatile boolean enabled = true;
        private DefaultExtensionContext context;

        private Registration(LengbanlistExtension extension) {
            this.extension = extension;
        }
    }

    /** 绑定到某个注册项的 {@link CommandRegistrar}。 */
    private static final class Registrar implements CommandRegistrar {
        private final Registration registration;

        private Registrar(Registration registration) {
            this.registration = registration;
        }

        @Override
        public void register(CommandSpec spec) {
            if (spec == null) {
                return;
            }
            if (!spec.isComplete()) {
                throw new IllegalArgumentException("命令声明不完整: name=" + spec.name()
                        + " feature=" + spec.feature() + " permission=" + spec.permission()
                        + " usage=" + spec.usage());
            }
            synchronized (registration) {
                // 同名命令覆盖而不是叠加，保证重复注册是幂等的
                registration.commands.removeIf(existing -> existing.name().equals(spec.name()));
                registration.commands.add(spec);
            }
        }

        @Override
        public List<String> registeredNames() {
            synchronized (registration) {
                return registration.commands.stream().map(CommandSpec::name).toList();
            }
        }
    }
}
