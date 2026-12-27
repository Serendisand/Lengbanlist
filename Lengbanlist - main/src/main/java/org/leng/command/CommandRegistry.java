package org.leng.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.CommandMap;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitTask;
import org.leng.Lengbanlist;
import org.leng.api.CommandSpec;
import org.leng.extension.BuiltinFeatureCatalog;
import org.leng.extension.ExtensionRegistry;
import org.leng.util.MessageUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class CommandRegistry {

    private final Lengbanlist plugin;
    private final ExtensionRegistry extensions;
    private final Map<String, FeatureGatedCommand> registered = new LinkedHashMap<>();

    private final Map<String, Command> displaced = new LinkedHashMap<>();

    private final Map<String, Long> lastClaimLog = new LinkedHashMap<>();

    private BukkitTask claimGuard;

    private boolean filterInstalled;

    /** 扩展提供的子命令，键为子命令名（小写）。它们不进 Bukkit 命令表，由父命令分派。 */
    private final Map<String, Spec> subcommands = new LinkedHashMap<>();

    /** 独立使用时自建一个只含内置提供者的注册表（测试与单模块复用）。 */
    public CommandRegistry(Lengbanlist plugin) {
        this(plugin, builtinRegistry(plugin));
    }

    public CommandRegistry(Lengbanlist plugin, ExtensionRegistry extensions) {
        this.plugin = plugin;
        this.extensions = extensions;
    }

    private static ExtensionRegistry builtinRegistry(Lengbanlist plugin) {
        ExtensionRegistry registry = new ExtensionRegistry(plugin);
        BuiltinFeatureCatalog.registerCommandProviders(plugin, registry);
        return registry;
    }

    public ExtensionRegistry extensions() {
        return extensions;
    }

    public void refreshCommands() {
        // 子命令不进命令表，因此必须在 CommandMap 判空之前收集——
        // 否则反射取不到 CommandMap 的服务器上，扩展子命令会静默失效。
        refreshSubcommands();
        CommandMap commandMap = commandMap();
        if (commandMap == null) {
            return;
        }
        installFilter(commandMap);
        boolean changed = false;

        // 先摘掉已经不属于任何提供者的命令。卸载扩展（或 /lban reload 重载它）之后，
        // 它的 spec 从 getCommandSpecs() 里整体消失，光靠下面那个循环永远走不到 remove 分支——
        // 命令名会被一个死执行器永久占着，重装同一个扩展时还会因为 existing != null
        // 而继续用旧的执行器。
        Set<String> live = new HashSet<>();
        for (Spec spec : getCommandSpecs()) {
            if (!spec.isSubcommand()) {
                live.add(spec.name());
            }
        }
        for (Iterator<Map.Entry<String, FeatureGatedCommand>> it = registered.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, FeatureGatedCommand> entry = it.next();
            if (!live.contains(entry.getKey())) {
                unregister(commandMap, entry.getValue());
                it.remove();
                changed = true;
            }
        }

        for (Spec spec : getCommandSpecs()) {
            if (spec.isSubcommand()) {
                continue;   // 交给 /lban 分派，不占用独立的命令名
            }
            try {
                FeatureGatedCommand existing = registered.get(spec.name());
                if (!extensions.isFeatureAvailable(spec.feature())) {
                    if (existing != null) {
                        unregister(commandMap, existing);
                        registered.remove(spec.name());
                        changed = true;
                        plugin.getLogger().fine("功能 " + spec.feature() + " 已禁用，/" + spec.name() + " 命令未注册。");
                    }
                    continue;
                }
                if (existing != null) {
                    continue;
                }
                FeatureGatedCommand command = new FeatureGatedCommand(plugin, extensions, spec.name(), spec.feature(), spec.permission(),
                        spec.description(), spec.usage(), new ArrayList<>(), spec.executor(), spec.tabCompleter());
                String prefix = plugin.getName().toLowerCase(Locale.ROOT);
                boolean bareName = commandMap.register(prefix, command);
                Command displacedCommand = claim(knownCommands(commandMap), prefix, spec.name(), command);
                if (displacedCommand != null) {
                    displaced.putIfAbsent(spec.name(), displacedCommand);
                    bareName = true;
                    plugin.getLogger().info("命令 /" + spec.name() + " 已从 " + ownerOf(displacedCommand) + " 接管");
                }
                registered.put(spec.name(), command);
                changed = true;
                if (bareName) {
                    plugin.getLogger().fine("已注册命令 /" + spec.name() + "(功能 " + spec.feature() + ")");
                } else {
                    plugin.getLogger().warning("命令名 /" + spec.name() + " 已被其他插件占用，本插件只能通过 /"
                            + plugin.getName().toLowerCase(Locale.ROOT) + ":" + spec.name() + " 调用。");
                }
            } catch (Throwable t) {
                plugin.getLogger().warning("刷新命令 " + spec.name() + " 时出错: " + t);
            }
        }
        ensureClaimGuard();
        if (changed) {
            syncClientCommands();
        }
    }

    public void unregisterAll() {
        subcommands.clear();
        CommandMap commandMap = commandMap();
        if (commandMap == null) {
            return;
        }
        for (FeatureGatedCommand command : registered.values()) {
            unregister(commandMap, command);
        }
        registered.clear();
        syncClientCommands();
    }

    /** 父命令名：目前只有 /lban。 */
    public static final String SUBCOMMAND_PARENT = "lban";

    /**
     * 重新收集扩展提供的 {@code /lban} 子命令。
     *
     * <p>门控在这里做：功能未生效的子命令根本不会进表，于是 {@code /lban <它>}
     * 会落到"未知子命令"分支，与顶层命令未注册时的表现一致。
     */
    void refreshSubcommands() {
        subcommands.clear();
        for (Spec spec : getCommandSpecs()) {
            if (!spec.isSubcommand() || !spec.parent().equalsIgnoreCase(SUBCOMMAND_PARENT)) {
                continue;
            }
            if (!extensions.isFeatureAvailable(spec.feature())) {
                continue;
            }
            subcommands.put(spec.name().toLowerCase(Locale.ROOT), spec);
        }
    }

    /** 当前生效的扩展子命令名快照（小写）。 */
    public List<String> subcommandNames() {
        return new ArrayList<>(subcommands.keySet());
    }

    /**
     * 分派一条由扩展提供的子命令。
     *
     * <p><b>必须在核心自己的子命令分支全部落空之后才调用</b>：这样即使扩展注册了与
     * 内置同名的子命令，也不可能把它顶替掉。
     *
     * @param label 父命令的 label（如 {@code lban}），会拼成 {@code "lban <sub>"} 传给执行器
     * @return 是否已认领；{@code false} 表示没有扩展提供这个子命令
     */
    public boolean dispatchSubcommand(String parent, String sub, CommandSender sender,
                                      String label, String[] args) {
        if (parent == null || sub == null || !parent.equalsIgnoreCase(SUBCOMMAND_PARENT)) {
            return false;
        }
        Spec spec = subcommands.get(sub.toLowerCase(Locale.ROOT));
        if (spec == null) {
            return false;
        }
        if (!spec.permission().isEmpty() && !sender.hasPermission(spec.permission())) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
            return true;
        }
        String[] tail = args != null && args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0];
        return spec.executor().onCommand(sender, null, label + " " + sub, tail);
    }

    /**
     * 扩展子命令的补全。
     *
     * <p>子命令不占独立的命令名，因此它的 {@code TabCompleter} 不会被 Bukkit 直接调用，
     * 必须由父命令转发过来——否则 {@code /lban <扩展子命令>} 敲 Tab 什么都不会出。
     *
     * @return {@code null} 表示没有这个子命令（调用方照旧用自己的补全表）；
     *         空列表表示有这个子命令但它没提供补全
     */
    public List<String> completeSubcommand(String parent, String sub, CommandSender sender,
                                           String label, String[] args) {
        if (parent == null || sub == null || !parent.equalsIgnoreCase(SUBCOMMAND_PARENT)) {
            return null;
        }
        Spec spec = subcommands.get(sub.toLowerCase(Locale.ROOT));
        if (spec == null) {
            return null;
        }
        if (!spec.permission().isEmpty() && !sender.hasPermission(spec.permission())) {
            return List.of();
        }
        if (spec.tabCompleter() == null) {
            return List.of();
        }
        String[] tail = args != null && args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0];
        List<String> completed = spec.tabCompleter().onTabComplete(sender, null, label + " " + sub, tail);
        return completed == null ? List.of() : completed;
    }

    private String ownerOf(Command command) {
        if (command instanceof PluginCommand) {
            return ((PluginCommand) command).getPlugin().getName();
        }
        return command.getName();
    }

    private void ensureClaimGuard() {
        if (claimGuard != null || Bukkit.getServer() == null) {
            return;
        }
        try {
            claimGuard = Bukkit.getScheduler().runTaskTimer(plugin, this::reclaimBareNames, 20L, 40L);
        } catch (Throwable t) {
            plugin.getLogger().warning("启动命令名守护任务失败: " + t.getMessage());
        }
    }

    private void reclaimBareNames() {
        CommandMap commandMap = commandMap();
        if (commandMap == null) {
            return;
        }
        Map<String, Command> known = knownCommands(commandMap);
        if (known == null) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Command> entry : reservedCommands().entrySet()) {
            String label = entry.getKey();
            Command command = entry.getValue();
            Command previous = known.get(label);
            if (previous == command) {
                continue;
            }
            known.put(label, command);
            if (previous == null) {
                continue;
            }
            displaced.putIfAbsent(label, previous);
            Long last = lastClaimLog.get(label);
            if (last == null || now - last > 60000L) {
                lastClaimLog.put(label, now);
                plugin.getLogger().info("命令 /" + label + " 被 " + ownerOf(previous) + " 重新注册，已取回");
            }
        }
    }

    Command ownedCommand(String label) {
        if (label == null) {
            return null;
        }
        return reservedCommands().get(label.toLowerCase(Locale.ROOT));
    }

    private Map<String, Command> reservedCommands() {
        Map<String, Command> names = new LinkedHashMap<>();
        String prefix = plugin.getName().toLowerCase(Locale.ROOT);
        for (Map.Entry<String, FeatureGatedCommand> entry : registered.entrySet()) {
            names.put(entry.getKey(), entry.getValue());
            names.put(prefix + ":" + entry.getKey(), entry.getValue());
        }
        try {
            Map<String, Map<String, Object>> declared = plugin.getDescription().getCommands();
            if (declared != null) {
                for (Map.Entry<String, Map<String, Object>> entry : declared.entrySet()) {
                    Command command = plugin.getCommand(entry.getKey());
                    if (command == null) {
                        continue;
                    }
                    String label = entry.getKey().toLowerCase(Locale.ROOT);
                    names.put(label, command);
                    names.put(prefix + ":" + label, command);
                    Object aliases = entry.getValue().get("aliases");
                    if (aliases instanceof Iterable) {
                        for (Object alias : (Iterable<?>) aliases) {
                            if (alias == null) {
                                continue;
                            }
                            String name = String.valueOf(alias).toLowerCase(Locale.ROOT);
                            names.put(name, command);
                            names.put(prefix + ":" + name, command);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().fine("读取 plugin.yml 命令声明跳过: " + t.getClass().getSimpleName());
        }
        return names;
    }

    void reportRejectedRegistration(String label, Command command) {
        long now = System.currentTimeMillis();
        Long last = lastClaimLog.get(label);
        if (last != null && now - last <= 60000L) {
            return;
        }
        lastClaimLog.put(label, now);
        plugin.getLogger().info("已拒绝 " + ownerOf(command) + " 注册 /" + label + "，该命令名由本插件保留");
    }

    private void installFilter(CommandMap commandMap) {
        if (filterInstalled) {
            return;
        }
        Field field = findField(commandMap.getClass(), "knownCommands");
        if (field == null) {
            plugin.getLogger().warning("无法读取 CommandMap 注册表，命令名过滤未启用。");
            return;
        }
        try {
            Object value = field.get(commandMap);
            if (value instanceof CommandNameFilter) {
                filterInstalled = true;
                return;
            }
            if (!(value instanceof Map)) {
                plugin.getLogger().warning("CommandMap 注册表类型异常，命令名过滤未启用。");
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, Command> known = (Map<String, Command>) value;
            field.set(commandMap, new CommandNameFilter(known, this));
            filterInstalled = true;
            plugin.getLogger().info("已接管命令注册表：其他插件无法再占用本插件的命令名");
        } catch (Throwable t) {
            plugin.getLogger().warning("接管命令注册表失败，改由定时巡检兜底: " + t);
        }
    }

    private Command claim(Map<String, Command> known, String prefix, String label, Command command) {
        if (known == null) {
            return null;
        }
        Command previous = known.get(label);
        if (previous == command) {
            return null;
        }
        known.put(prefix + ":" + label, command);
        known.put(label, command);
        return previous;
    }

    private void unregister(CommandMap commandMap, Command command) {
        Map<String, Command> known = knownCommands(commandMap);
        if (known == null) {
            return;
        }
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, Command> entry : known.entrySet()) {
            if (entry.getValue() == command) {
                keys.add(entry.getKey());
            }
        }
        for (String key : keys) {
            try {
                known.remove(key);
                if (known.get(key) == command) {
                    plugin.getLogger().warning("命令 /" + key + " 注销后仍留在注册表中，该命令名可能无法让给其他插件。");
                }
            } catch (Exception e) {
                plugin.getLogger().warning("注销命令 " + command.getName() + " 失败: " + e.getMessage());
            }
        }
        for (Iterator<Map.Entry<String, Command>> it = displaced.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Command> entry = it.next();
            if (known.get(entry.getKey()) == null) {
                known.put(entry.getKey(), entry.getValue());
                it.remove();
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Command> knownCommands(CommandMap commandMap) {
        Field field = findField(commandMap.getClass(), "knownCommands");
        if (field == null) {
            plugin.getLogger().warning("无法读取 CommandMap 注册表，功能命令注销失败。");
            return null;
        }
        try {
            Object value = field.get(commandMap);
            return value instanceof Map ? (Map<String, Command>) value : null;
        } catch (Exception e) {
            plugin.getLogger().warning("读取 CommandMap 注册表时出错: " + e.getMessage());
            return null;
        }
    }

    private CommandMap commandMap() {
        if (Bukkit.getServer() == null) {
            // 只有测试环境（未初始化 Bukkit）会走到这里，生产里服务端一定非空。
            // 注意不能只对 getPluginManager() 的返回值判空：服务端为空时
            // getPluginManager() 自身就会抛 NPE，那样根本来不及判空。
            // 这里转成"取不到命令表"的既有路径。
            return null;
        }
        PluginManager pluginManager = Bukkit.getPluginManager();
        Field field = findField(pluginManager.getClass(), "commandMap");
        if (field == null) {
            plugin.getLogger().warning("无法获取 CommandMap，功能命令未注册。");
            return null;
        }
        try {
            Object value = field.get(pluginManager);
            if (value instanceof CommandMap) {
                return (CommandMap) value;
            }
        } catch (Exception e) {
            plugin.getLogger().warning("获取 CommandMap 时出错: " + e.getMessage());
        }
        return null;
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private void syncClientCommands() {
        try {
            Method method = Bukkit.getServer().getClass().getMethod("syncCommands");
            method.invoke(Bukkit.getServer());
        } catch (Throwable t) {
            plugin.getLogger().fine("客户端命令树同步跳过: " + t.getClass().getSimpleName());
        }
    }

    record Spec(String feature, String name, String permission, String usage, String description,
                CommandExecutor executor, TabCompleter tabCompleter, String parent) {

        boolean isSubcommand() {
            return parent != null && !parent.isEmpty();
        }
    }

    /** 命令表由 {@link ExtensionRegistry} 提供；内置提供者由 BuiltinFeatureCatalog 注册。 */
    List<Spec> getCommandSpecs() {
        List<Spec> specs = new ArrayList<>();
        for (CommandSpec commandSpec : extensions.commandSpecs()) {
            specs.add(new Spec(commandSpec.feature(), commandSpec.name(), commandSpec.permission(),
                    commandSpec.usage(), commandSpec.description(), commandSpec.executor(),
                    commandSpec.tabCompleter(), commandSpec.parent()));
        }
        return specs;
    }

    /**
     * {@code /lban} 子命令的帮助过滤表。
     *
     * <p>已注册命令的 (usage → feature) 关系**不在这里**——它由
     * {@link BuiltinFeatureCatalog#declarations()} 派生。改造前本表手工重复了那 20 条命令条目，
     * 两处一旦漂移，{@code /lban help} 就会漏行或显示已关闭的功能，而测试也只能靠人工核对。
     * 现在只剩无法从注册命令推导的子命令。
     */
    private static final Map<String, String> SUBCOMMAND_FEATURES = new LinkedHashMap<>();

    static {
        SUBCOMMAND_FEATURES.put("/lban add", "ban");
        SUBCOMMAND_FEATURES.put("/lban remove", "unban");
        SUBCOMMAND_FEATURES.put("/lban list", "ban");
        SUBCOMMAND_FEATURES.put("/lban a", "broadcast");
        SUBCOMMAND_FEATURES.put("/lban toggle", "broadcast");
        SUBCOMMAND_FEATURES.put("/lban list-mute", "mute");
        SUBCOMMAND_FEATURES.put("/lban mute", "mute");
        SUBCOMMAND_FEATURES.put("/lban unmute", "mute");
        SUBCOMMAND_FEATURES.put("/lban warn", "warn");
        SUBCOMMAND_FEATURES.put("/lban unwarn", "unwarn");
        SUBCOMMAND_FEATURES.put("/lban freeze", "freeze");
        SUBCOMMAND_FEATURES.put("/lban unfreeze", "freeze");
        SUBCOMMAND_FEATURES.put("/lban check", "check");
        SUBCOMMAND_FEATURES.put("/lban history", "history");
        SUBCOMMAND_FEATURES.put("/lban getip", "getip");
        SUBCOMMAND_FEATURES.put("/lban audit export", "export");
        SUBCOMMAND_FEATURES.put("/lban audit", "audit");
        SUBCOMMAND_FEATURES.put("/lban alts", "alts");
        SUBCOMMAND_FEATURES.put("/lban sync", "sync");
        SUBCOMMAND_FEATURES.put("/lban rollback", "rollback");
        SUBCOMMAND_FEATURES.put("/lban model", "model");
        SUBCOMMAND_FEATURES.put("/lban open", "chest-ui");
        SUBCOMMAND_FEATURES.put("/lban info", "info");
        SUBCOMMAND_FEATURES.put("/lban handle", "report");
        SUBCOMMAND_FEATURES.put("/lban admin", "admin");
    }

    /**
     * 按用法串反查功能键：<b>先问注册表</b>（含 Lua 扩展注册的命令），再回落到内置声明表。
     *
     * <p>注册表优先是必须的：功能搬进扩展之后，声明表里就没有它了，若只查内置表，
     * {@code /lban help} 会把已禁用的功能照常列出来——帮助里写着、敲下去说"功能已禁用"，
     * 这是最让管理员困惑的一种不一致。
     */
    public String featureForUsage(String usage) {
        if (usage == null || usage.isEmpty()) {
            return null;
        }
        String bestKey = null;
        String bestFeature = null;
        for (CommandSpec spec : extensions.commandSpecs()) {
            String key = usageKeyOf(spec);
            if (matchesKey(usage, key) && (bestKey == null || key.length() > bestKey.length())) {
                bestKey = key;
                bestFeature = spec.feature();
            }
        }
        return bestFeature != null ? bestFeature : findDeclaredFeatureForUsage(usage);
    }

    /** 一条命令声明对应的用法串前缀：顶层 {@code /name}，子命令 {@code /parent name}。 */
    private static String usageKeyOf(CommandSpec spec) {
        return spec.parent() == null || spec.parent().isEmpty()
                ? "/" + spec.name()
                : "/" + spec.parent() + " " + spec.name();
    }

    /**
     * 只查内置声明表的功能键反查。
     *
     * <p>剩下的都是<b>没有注册命令</b>的核心子命令（{@code /lban vanish}、{@code /lban freeze}
     * 这些写死在 {@code /lban} 的 switch 里，不占命令名），它们无法从注册表推导，
     * 所以这张手工表还得留着。能推导的部分一律走 {@link #featureForUsage(String)}。
     */
    public static String findDeclaredFeatureForUsage(String usage) {
        if (usage == null || usage.isEmpty()) {
            return null;
        }
        String bestKey = null;
        String bestFeature = null;
        for (BuiltinFeatureCatalog.Declaration declaration : BuiltinFeatureCatalog.declarations()) {
            String key = "/" + declaration.name();
            if (matchesKey(usage, key) && (bestKey == null || key.length() > bestKey.length())) {
                bestKey = key;
                bestFeature = declaration.feature();
            }
        }
        for (Map.Entry<String, String> entry : SUBCOMMAND_FEATURES.entrySet()) {
            String key = entry.getKey();
            if (matchesKey(usage, key) && (bestKey == null || key.length() > bestKey.length())) {
                bestKey = key;
                bestFeature = entry.getValue();
            }
        }
        return bestFeature;
    }

    private static boolean matchesKey(String usage, String key) {
        return usage.equals(key) || usage.startsWith(key + " ");
    }
}
