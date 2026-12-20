package org.leng.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.OfflinePlayer;
import org.leng.Lengbanlist;
import org.leng.object.BanIpEntry;
import org.leng.object.PlayerIdentity;
import org.leng.util.IpPatternMatcher;
import org.leng.util.MessageUtils;
import org.leng.util.TimeFormats;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.command.TabCompleter;
import org.leng.integration.ModelManager;
import org.leng.models.Model;
import org.leng.object.BanEntry;
import org.leng.object.MuteEntry;
import org.leng.object.WarnEntry;
import java.util.Comparator;
import java.util.Map;
import org.leng.integration.IpGeoLocator;
import org.leng.service.PlayerIpHistoryService;
import org.leng.util.ServerScheduler;
import java.net.InetSocketAddress;
import org.leng.integration.GitHubReleaseClient;
import java.lang.management.ManagementFactory;

public final class QueryCommands {

    private QueryCommands() {}

    public static final class Check implements CommandExecutor {
        private final Lengbanlist plugin;

        public Check(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        public boolean execute(CommandSender sender, String commandLabel, String[] args) {
            if (!plugin.isFeatureSwitchOn("check")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }

            if (!sender.hasPermission("lengbanlist.check")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }

            if (args.length < 1) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l命令格式不对喵，正确格式：/check <玩家名/IP>");
                return true;
            }

            String target = args[0];

            if (IpPatternMatcher.isValidIpOrCidrOrWildcard(target) || target.contains(":")) {
                checkIpInfo(sender, target);
            } else {
                checkPlayerInfo(sender, target);
            }
            return true;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            return execute(sender, label, args);
        }

        private void checkPlayerInfo(CommandSender sender, String playerName) {
            Player online = plugin.getServer().getPlayerExact(playerName);
            if (online != null) {
                describePlayer(sender, playerName, online);
                return;
            }
            org.leng.util.PlayerProfileResolver.lookupAsync(playerName, player -> {
                if (player == null) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c未找到玩家：" + playerName + "（离线查询不可用，请在 Folia 服务端查询在线玩家）");
                    return;
                }
                describePlayer(sender, playerName, player);
            });
        }

        private void describePlayer(CommandSender sender, String playerName, OfflinePlayer player) {
            String uuid = player.getUniqueId().toString();
            long lastLogin = player.getLastPlayed();
            String lastLoginTime = lastLogin == 0 ? "从未登录" : TimeFormats.formatTimestamp(lastLogin);
            boolean isMuted = plugin.getMuteManager().isPlayerMuted(playerName);
            boolean isBanned = plugin.getBanManager().isPlayerBanned(playerName)
                    || plugin.getBanManager().isPlayerBannedByUuid(uuid);
            boolean isOp = player.isOp();

            String specialTag = "a5dc2127-d472-4c87-90b6-0b9fff386236".equals(uuid) ? "§c[DEV] " : "";

            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a玩家信息：");
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b玩家名: " + specialTag + playerName);
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§bUUID: " + uuid);
            showIdentityNames(sender, uuid, playerName);
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b最后登录时间: " + lastLoginTime);
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b是否禁言: " + (isMuted ? "是" : "否"));
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b是否封禁: " + (isBanned ? "是" : "否"));
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b是否是OP: " + (isOp ? "是" : "否"));
            Player online = plugin.getServer().getPlayerExact(playerName);
            if (online != null) {
                org.leng.object.FreezeEntry freeze = plugin.getFreezeManager().get(online);
                if (freeze != null) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b冻结状态: §c已冻结 §7(处理人 " + freeze.staff() + "，理由：" + freeze.reason() + ")");
                }
                if (plugin.isVanished(online)) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b隐身状态: §d隐身中");
                }
            }

            if (plugin.isFeatureSwitchOn("ip-association")) {
                MessageUtils.sendMessage(sender, "§7--- §cIP关联信息 §7---");
                List<String[]> ipHistory = plugin.getIpAssociationManager().getPlayerIps(playerName);
                Set<String> ownNames = plugin.getIpAssociationManager().ownNames(uuid);
                ownNames.add(playerName.toLowerCase(Locale.ROOT));
                if (ipHistory.isEmpty()) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e暂无 IP 记录");
                } else {
                    for (String[] record : ipHistory) {
                        String ip = record[0];
                        String firstSeen = TimeFormats.formatTimestamp(Long.parseLong(record[1]));
                        List<String> others = new ArrayList<>();
                        for (String ap : plugin.getDatabaseManager().getPlayersByIpFromHistory(ip)) {
                            if (!ownNames.contains(ap.toLowerCase(Locale.ROOT))) {
                                others.add(ap);
                            }
                        }
                        StringBuilder line = new StringBuilder();
                        line.append(" §7- §f").append(ip).append(" §7(首次: ").append(firstSeen).append(")");
                        if (!others.isEmpty()) {
                            line.append(" §c关联: §f").append(String.join(" ", others));
                        }
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + line.toString());
                    }
                }
            }

            if ("a5dc2127-d472-4c87-90b6-0b9fff386236".equals(uuid)) {
                showSponsorInfo(sender);
            }

        }

        private void showIdentityNames(CommandSender sender, String uuid, String playerName) {
            PlayerIdentity identity = plugin.getIdentityResolver().resolve(uuid);
            if (!identity.hasUuid()) {
                identity = plugin.getIdentityResolver().resolve(playerName);
            }
            if (!identity.hasUuid()) {
                return;
            }
            if (!identity.name().isEmpty() && !identity.name().equalsIgnoreCase(playerName)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b当前名: §f" + identity.name());
            }
            List<String> aliases = new ArrayList<>();
            for (String name : identity.knownNames()) {
                if (!name.equalsIgnoreCase(identity.name())) {
                    aliases.add(name);
                }
            }
            if (!aliases.isEmpty()) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b曾用名: §f" + String.join("§7, §f", aliases));
            }
        }

        private void checkIpInfo(CommandSender sender, String ip) {

            if (!IpPatternMatcher.isValidIpOrCidrOrWildcard(ip)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c这不是合法的 IP 地址: §f" + ip);
                return;
            }
            String normalized = IpPatternMatcher.normalizeIpOrCidr(ip);
            if (normalized != null) ip = normalized;

            boolean isBanned = plugin.getBanManager().isIpBanned(ip);
            if (IpPatternMatcher.isIp(ip) && plugin.getBanManager().isIpBannedByCidr(ip)) {
                isBanned = true;
            }
            List<String> associatedPlayers = plugin.getDatabaseManager().getPlayersByIpFromHistory(ip);

            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§aIP信息：");
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§bIP: " + ip);
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b是否封禁: " + (isBanned ? "是" : "否"));

            if (IpPatternMatcher.isIp(ip)) {
                for (BanIpEntry entry : plugin.getBanManager().getBanIpList()) {
                    if (IpPatternMatcher.isCidrLike(entry.getIp()) && IpPatternMatcher.cidrMatches(ip, entry.getIp())) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c命中网段封禁: §f" + entry.getIp() + " §7原因: " + entry.getReason() + " §7解封时间: " + TimeFormats.formatTimestamp(entry.getExpiresAtMillis()));
                    }
                }
            }

            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b关联玩家: " + (associatedPlayers.isEmpty() ? "无" : String.join(", ", associatedPlayers)));
        }

        private void showSponsorInfo(CommandSender sender) {
            if (sender instanceof Player) {
                Player player = (Player) sender;

                TextComponent sponsorButton = new TextComponent(plugin.getMessagePrefix() + "§6支持作者，让他更有动力开发插件！§b[§a点击赞助§b]");
                sponsorButton.setHoverEvent(new HoverEvent(net.md_5.bungee.api.chat.HoverEvent.Action.SHOW_TEXT,
                        new ComponentBuilder("§a点击支持作者§bawa").create()));
                sponsorButton.setClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, "https://afdian.com/a/lengmc"));

                player.spigot().sendMessage(sponsorButton);

                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§b请我喝杯奶茶：￥20.00 CNY/月 - 加入感谢名单，优先反馈");
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§bBETA权限组：￥50.00 CNY/月 - 解锁高级功能，优先支持");
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§b一次性打赏：任意金额 - 表达你的支持");
            } else {

                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§6支持作者，让他更有动力开发插件！§b[§a点击赞助§b] §c(https://afdian.com/a/lengmc)");
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b请我喝杯奶茶：￥20.00 CNY/月 - 加入感谢名单，优先反馈");
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§bBETA权限组：￥50.00 CNY/月 - 解锁高级功能，优先支持");
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b一次性打赏：任意金额 - 表达你的支持");
            }
        }
    }

    public static final class History implements CommandExecutor, TabCompleter {
        private final Lengbanlist plugin;

        public History(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            List<String> completions = new ArrayList<>();
            if (args.length == 1) {
                String prefix = args[0].toLowerCase(Locale.ROOT);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        completions.add(p.getName());
                    }
                }
            }
            return completions;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("history")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }
            if (!sender.hasPermission("lengbanlist.history")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }
            if (args.length < 1) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法喵: /" + label + " <玩家名/IP>");
                return true;
            }

            String target = args[0];
            String normalizedTarget = IpPatternMatcher.normalizeIpOrCidr(target);
            if (normalizedTarget != null) target = normalizedTarget;

            List<HistoryEntry> raw = new ArrayList<>();

            boolean isIp = IpPatternMatcher.looksLikeIp(target);

            if (!isIp) {
                showKnownNames(sender, target);
            }

            Map<Long, Long> banStarts = plugin.getDatabaseManager().getStartTimesByPlayer("bans", target);
            Map<Long, Long> ipBanStarts = plugin.getDatabaseManager().getStartTimesByPlayer("ip_bans", target);
            Map<Long, Long> muteStarts = plugin.getDatabaseManager().getStartTimesByPlayer("mutes", target);

            if (isIp) {
                for (BanIpEntry ban : plugin.getDatabaseManager().getIpBansByIp(target)) {
                    raw.add(new HistoryEntry(ban.getExpiresAtMillis(), "ipban", ban, startOf(ipBanStarts, ban.getExpiresAtMillis())));
                }
            } else {
                for (BanEntry ban : plugin.getDatabaseManager().getBansByPlayer(target)) {
                    raw.add(new HistoryEntry(ban.getExpiresAtMillis(), "ban", ban, startOf(banStarts, ban.getExpiresAtMillis())));
                }
            }

            for (MuteEntry mute : plugin.getDatabaseManager().getMutesByPlayer(target)) {
                raw.add(new HistoryEntry(mute.getExpiresAtMillis(), "mute", mute, startOf(muteStarts, mute.getExpiresAtMillis())));
            }

            for (WarnEntry warn : plugin.getDatabaseManager().getWarnings(target, false)) {
                raw.add(new HistoryEntry(warn.getTime(), "warn", warn, 0L));
            }

            raw.sort(Comparator.comparingLong(e -> e.time));

            List<String> entries = new ArrayList<>();
            for (HistoryEntry he : raw) {
                String line = he.format();
                if (!line.isEmpty()) entries.add(line);
            }

            if (entries.isEmpty()) {
                if (isIp) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7该IP暂无封禁记录。");
                } else {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7该玩家暂无处罚记录。");
                }
                return true;
            }

            Model model = ModelManager.getInstance().getCurrentModel();
            String result = model.getHistory(target, entries);
            for (String line : result.split("\n")) {
                MessageUtils.sendMessage(sender, line);
            }
            return true;
        }

        private static long startOf(Map<Long, Long> startTimes, long endTime) {
            Long value = startTimes.get(endTime);
            return value == null ? 0L : value;
        }

        private void showKnownNames(CommandSender sender, String target) {
            PlayerIdentity identity = plugin.getIdentityResolver().resolve(target);
            List<String> aliases = new ArrayList<>();
            for (String name : identity.knownNames()) {
                if (!name.equalsIgnoreCase(identity.name())) {
                    aliases.add(name);
                }
            }
            if (!aliases.isEmpty()) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§b曾用名: §f" + String.join("§7, §f", aliases));
            }
        }

        private static class HistoryEntry {
            final long time;
            final String type;
            final Object data;
            final long startTime;

            HistoryEntry(long time, String type, Object data, long startTime) {
                this.time = time;
                this.type = type;
                this.data = data;
                this.startTime = startTime;
            }

            String format() {
                switch (type) {
                    case "ban": {
                        BanEntry b = (BanEntry) data;
                        boolean inactive = !b.isActive();
                        boolean expired = b.isExpired();
                        boolean permanent = b.getExpiresAtMillis() == Long.MAX_VALUE;
                        String durationPart = startTime > 0
                                ? " §7| 封禁时长: §e" + TimeFormats.formatDurationBetween(startTime, b.getExpiresAtMillis()) : "";
                        if (inactive || expired) {
                            String expiryAt = permanent ? "永久" : TimeFormats.formatTimestamp(b.getExpiresAtMillis());
                            return "§7- §c封禁 §7| §a已过期 §7| 过期时间: §f" + expiryAt + durationPart + " §7| 处理人: §b" + b.getStaff() + " §7| 原因: §f" + b.getReason();
                        }
                        String expiryStr = permanent ? "永久" : TimeFormats.formatTimestamp(b.getExpiresAtMillis());
                        return "§7- §c封禁 §7| 处理人: §b" + b.getStaff() + " §7| 封禁至: §f" + expiryStr + durationPart + " §7| 原因: §f" + b.getReason();
                    }
                    case "ipban": {
                        BanIpEntry b = (BanIpEntry) data;
                        boolean inactive = !b.isActive();
                        boolean expired = b.isExpired();
                        boolean permanent = b.getExpiresAtMillis() == Long.MAX_VALUE;
                        String durationPart = startTime > 0
                                ? " §7| 封禁时长: §e" + TimeFormats.formatDurationBetween(startTime, b.getExpiresAtMillis()) : "";
                        if (inactive || expired) {
                            String expiryAt = permanent ? "永久" : TimeFormats.formatTimestamp(b.getExpiresAtMillis());
                            return "§7- §cIP封禁 §7| §a已过期 §7| 过期时间: §f" + expiryAt + durationPart + " §7| 处理人: §b" + b.getStaff() + " §7| 原因: §f" + b.getReason();
                        }
                        String expiryStr = permanent ? "永久" : TimeFormats.formatTimestamp(b.getExpiresAtMillis());
                        return "§7- §cIP封禁 §7| 处理人: §b" + b.getStaff() + " §7| 封禁至: §f" + expiryStr + durationPart + " §7| 原因: §f" + b.getReason();
                    }
                    case "mute": {
                        MuteEntry m = (MuteEntry) data;
                        String durationPart = startTime > 0
                                ? " §7| 禁言时长: §e" + TimeFormats.formatDurationBetween(startTime, m.getExpiresAtMillis()) : "";
                        return "§7- §c禁言 §7| 处理人: §b" + m.getStaff() + " §7| 解禁时间: §f" + TimeFormats.formatTimestamp(m.getExpiresAtMillis()) + durationPart + " §7| 原因: §f" + m.getReason();
                    }
                    case "warn": {
                        WarnEntry w = (WarnEntry) data;
                        String status = w.isRevoked() ? "§a是" : "§c否";
                        return "§7- §e警告 §7| 是否撤销: " + status + " §7| 处理人: §b" + w.getStaff() + " §7| 时间: §f" + TimeFormats.formatTimestamp(w.getTime()) + " §7| 原因: §f" + w.getReason();
                    }
                    default:
                        return "";
                }
            }
        }
    }

    public static final class GetIp implements CommandExecutor {
        private final Lengbanlist plugin;
        private final IpGeoLocator ipGeoLookup;

        public GetIp(Lengbanlist plugin) {
            this.plugin = plugin;
            this.ipGeoLookup = new IpGeoLocator(plugin);
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!sender.hasPermission("lengbanlist.getip")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用该命令！");
                return true;
            }

            if (args.length == 0) {
                if (sender instanceof Player) {
                    Player player = (Player) sender;
                    java.net.InetSocketAddress addr = player.getAddress();
                    if (addr == null || addr.getAddress() == null) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c无法获取你的地址");
                        return true;
                    }
                    showIpLocation(player, addr.getAddress().getHostAddress(), "你");
                } else {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c请指定一个玩家名称，例如: /lban getip <玩家名称>");
                }
            } else {

                Player targetPlayer = plugin.getServer().getPlayer(args[0]);
                if (targetPlayer != null) {
                    java.net.InetSocketAddress addr = targetPlayer.getAddress();
                    if (addr == null || addr.getAddress() == null) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c该玩家没有可用地址");
                        return true;
                    }
                    showIpLocation(sender, addr.getAddress().getHostAddress(), "玩家 " + targetPlayer.getName());
                } else {
                    String cachedIp = PlayerIpHistoryService.getPlayerIp(args[0]);
                    if (cachedIp == null) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c未找到玩家：" + args[0]);
                        return true;
                    }
                    showIpLocation(sender, cachedIp, "玩家 " + args[0]);
                }
            }
            return true;
        }

        private void showIpLocation(CommandSender sender, String ip, String who) {
            if (isLocalIp(ip)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e" + who + " 的 IP 为 " + ip + "（本地/局域网地址，无法查询地理位置）");
                return;
            }
            getPlayerLocationAsync(ip, sender, location -> {
                if (location != null) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a" + who + " 的 IP 地理位置为：§e" + location);
                } else {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c无法获取 " + who + " 的 IP 地理位置信息！");
                }
            });
        }

        private boolean isLocalIp(String ip) {
            return ip == null || IpPatternMatcher.isPrivateOrReserved(ip);
        }

        private void getPlayerLocationAsync(String ip, CommandSender sender, java.util.function.Consumer<String> callback) {
            ServerScheduler.runAsync(plugin, () -> {
                String locationInfo = ipGeoLookup.lookup(ip);
                ServerScheduler.runTask(plugin, sender, () -> callback.accept(locationInfo));
            });
        }
    }

    public static final class Info implements CommandExecutor {
        private final Lengbanlist plugin;

        public Info(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("info")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }

            if (!sender.hasPermission("lengbanlist.info")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }

            boolean expanded = args.length > 0 && "full".equalsIgnoreCase(args[0]);

            org.leng.storage.DatabaseManager db = plugin.getDatabaseManager();
            Runtime runtime = Runtime.getRuntime();
            long usedMemory = runtime.totalMemory() - runtime.freeMemory();
            long totalMemory = runtime.totalMemory();
            String version = plugin.getPluginVersion();
            String model = ModelManager.getInstance().getCurrentModelName();
            String dbName = db == null ? "§c未加载" : db.getDatabaseProductName();
            String dbHealth = db == null || !db.isHealthy() ? "§c异常" : "§a正常";
            String webState = webStatus();
            String syncState = syncStatus();
            String extState = extensionStatus();

            sendLine(sender, "§b§l✦ Lengbanlist 信息面板 §7v" + version);
            sendLine(sender, "§7┌─ §b基础信息");
            sendLine(sender, "§7│ §7版本   §f" + version + "   §7模型 §f" + model);
            sendLine(sender, "§7│ §7服务   §f" + plugin.getServer().getName() + " §7| §f" + plugin.getServer().getVersion());
            sendLine(sender, "§7│ §7内存   §f" + usedMemory / (1024L * 1024L) + "MB §7/ §f" + totalMemory / (1024L * 1024L) + "MB");
            sendLine(sender, "§7│ §7CPU    §f" + String.format(Locale.ROOT, "%.2f", getCpuLoad()) + "%   §7在线 §f" + plugin.getServer().getOnlinePlayers().size());
            sendLine(sender, "§7├─ §b运行状态");
            sendLine(sender, "§7│ §7数据库 §f" + dbName + " §7连接 " + dbHealth);
            sendLine(sender, "§7│ §7Web    " + webState + "   §7跨服 " + syncState);
            sendLine(sender, "§7│ §7扩展   " + extState);
            sendLine(sender, "§7└─ §b" + (expanded ? "完整信息" : "摘要"));

            if (expanded) {
                sendFullInfo(sender, db, dbName, dbHealth, usedMemory, totalMemory);
                checkUpdates(sender, version);
            } else {
                sendExpandFooter(sender);
            }
            return true;
        }

        private void sendFullInfo(CommandSender sender, org.leng.storage.DatabaseManager db, String dbName, String dbHealth,
                                  long usedMemory, long totalMemory) {
            String serverName = plugin.getServerName();
            sendLine(sender, "§7┌─ §b服务器详情");
            sendLine(sender, "§7│ §7本服标识 §f" + (serverName.isEmpty() ? "未设置" : serverName));
            sendLine(sender, "§7│ §7隐身中   §f" + plugin.getVanishedPlayerCount() + "   §7冻结中 §f" + plugin.getFreezeManager().count());
            sendLine(sender, "§7│ §7JVM内存  §f" + usedMemory / (1024L * 1024L) + "MB §7/ §f" + totalMemory / (1024L * 1024L) + "MB");
            sendLine(sender, "§7└─ §b服务器详情");

            if (db != null) {
                sendLine(sender, "§7┌─ §b数据概览");
                sendLine(sender, "§7│ §7封禁 §f" + plugin.getBanManager().countActiveBans()
                        + "  §7IP封禁 §f" + plugin.getBanManager().countActiveIpBans()
                        + "  §7禁言 §f" + plugin.getMuteManager().countActiveMutes());
                sendLine(sender, "§7│ §7警告玩家 §f" + plugin.getWarnManager().countWarnedPlayers()
                        + "  §7待处理举报 §f" + plugin.getReportManager().getPendingReportCount()
                        + "  §7冻结 §f" + db.countFreezes());
                sendLine(sender, "§7└─ §b数据概览");
            }

            org.leng.service.SyncManager sync = plugin.getSyncManager();
            if (sync != null && sync.isAvailable()) {
                String lastPoll = sync.getLastPollAt() > 0L
                        ? TimeFormats.formatTimestamp(sync.getLastPollAt()) + "（耗时 " + sync.getLastPollMillis() + "ms）"
                        : "尚未轮询";
                sendLine(sender, "§7┌─ §b跨服同步");
                sendLine(sender, "§7│ §7游标 §b" + sync.getCursor() + "   §7事件 §f" + sync.getAppliedEvents());
                sendLine(sender, "§7│ §7轮询 §f" + lastPoll);
                if (!sync.getLastError().isEmpty()) {
                    sendLine(sender, "§7│ §7异常 §c" + sync.getLastError());
                }
                sendLine(sender, "§7└─ §b跨服同步");
            }

            if (plugin.getLuaExtensionLoader() != null) {
                var loader = plugin.getLuaExtensionLoader();
                int total = loader.getLoadedExtensions().size();
                long running = loader.getLoadedExtensions().stream()
                        .filter(ext -> loader.isRunning(ext.id())).count();
                sendLine(sender, "§7┌─ §bLua 扩展");
                sendLine(sender, "§7│ §7运行 §a" + running + "§7/§f" + total
                        + "   §7失败 §c" + loader.getLoadFailures().size());
                sendLine(sender, "§7└─ §bLua 扩展");
            }
        }

        private String webStatus() {
            try {
                org.leng.web.WebServer web = plugin.getWebServer();
                boolean enabled = plugin.getConfig().getBoolean("web.enabled", false);
                if (web != null && web.isRunning()) {
                    return "§a运行中§7 (" + plugin.getConfig().getString("web.host", "127.0.0.1")
                            + ":" + plugin.getConfig().getInt("web.port", 8080) + ")";
                }
                return enabled ? "§c已启用未运行" : "§7未启用";
            } catch (Exception e) {
                return "§c读取失败";
            }
        }

        private String syncStatus() {
            try {
                org.leng.service.SyncManager sync = plugin.getSyncManager();
                return sync != null && sync.isAvailable() ? "§a已启用" : "§7本地";
            } catch (Exception e) {
                return "§c读取失败";
            }
        }

        private String extensionStatus() {
            try {
                var loader = plugin.getLuaExtensionLoader();
                if (loader == null) {
                    return "§7未加载";
                }
                return "§a" + loader.getLoadedExtensions().size() + " 个"
                        + (loader.getLoadFailures().isEmpty() ? "" : " §c失败 " + loader.getLoadFailures().size());
            } catch (Exception e) {
                return "§c读取失败";
            }
        }

        private void checkUpdates(CommandSender sender, String version) {
            if (!plugin.isUpdateCheckEnabled()) {
                sendLine(sender, "§7┌─ §b更新检查");
                sendLine(sender, "§7│ §a更新检查已禁用");
                sendLine(sender, "§7└─ §b更新检查");
                return;
            }
            GitHubReleaseClient.getLatestReleaseSummaryAsync(plugin, version)
                    .thenAccept(summary -> ServerScheduler.runTask(plugin, sender, () -> {
                        sendLine(sender, "§7┌─ §b更新检查");
                        if (summary == null) {
                            sendLine(sender, "§7│ §c检查失败，请检查网络或稍后再试");
                        } else if (GitHubReleaseClient.compareVersions(version, summary.version()) < 0) {
                            sendLine(sender, "§7│ §e发现新版本 §f" + summary.version());
                            sendLine(sender, "§7│ §b更新地址 §f" + summary.pageUrl());
                        } else {
                            sendLine(sender, "§7│ §a当前已是最新版本");
                        }
                        sendLine(sender, "§7└─ §b更新检查");
                    }));
        }

        private static void sendLine(CommandSender sender, String line) {
            MessageUtils.sendMessage(sender, line);
        }

        private void sendExpandFooter(CommandSender sender) {
            if (!(sender instanceof Player)) {
                sendLine(sender, "§7提示：控制台使用 §f/lban info full §7查看完整信息");
                return;
            }
            TextComponent footer = new TextComponent("§7[§b【点击展开】§7] 查看完整信息");
            footer.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/lban info full"));
            footer.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                    new ComponentBuilder("§e点一下展开数据库 / 同步 / 扩展 / 更新详情").create()));
            ((Player) sender).spigot().sendMessage(footer);
        }

        private double getCpuLoad() {
            try {
                com.sun.management.OperatingSystemMXBean osBean =
                    (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
                double load = osBean.getCpuLoad();
                return load < 0 ? 0.0 : load * 100;
            } catch (Exception e) {
                return 0.0;
            }
        }
    }
}
