package org.leng.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.service.BanManager;
import org.leng.service.BanResultFeedback;
import org.leng.api.DurationPolicyHook;
import org.leng.object.BanEntry;
import org.leng.util.CommandTextUtils;
import org.leng.util.MessageUtils;
import org.leng.util.TimeFormats;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.net.InetSocketAddress;
import org.leng.util.IpPatternMatcher;
import org.leng.object.BanIpEntry;
import org.leng.object.PlayerIdentity;
import org.leng.models.Model;
import org.leng.util.ServerScheduler;
import java.util.Locale;

public final class BanCommands {

    private BanCommands() {}

    public static final class Ban implements CommandExecutor, TabCompleter {

        private final Lengbanlist plugin;

        public Ban(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("ban")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }


            if (sender instanceof Player) {
                Player player = (Player) sender;
                if (!sender.isOp() && !player.hasPermission("lengbanlist.ban")) {
                    MessageUtils.sendMessage(sender, "§c你没有权限使用此命令。");
                    return false;
                }
            }


            CommandArguments.Args parsed = CommandArguments.parseSilent(args);
            boolean silent = parsed.silent();
            args = parsed.values();

            if (args.length < 3) {
                sendUsage(sender);
                return false;
            }

            String target = args[0];
            String timeArg = args[1];
            String rawReason = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
            String reason = CommandArguments.presetReason(plugin, rawReason);


            if (!plugin.getPunishmentGate().canPunish(sender, target)) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatImmunityDenied(target));
                return false;
            }

            if (plugin.getBanManager().isPlayerBanned(target)) {
                MessageUtils.sendMessage(sender, "§c玩家 " + target + " 已经被封禁");
                return false;
            }

            long banDuration;
            boolean isAuto = false;
            DurationPolicyHook.Decision escalationResult = null;

            if (timeArg.equalsIgnoreCase("auto")) {
                isAuto = true;
                escalationResult = plugin.getDurationPolicy().autoBan(target);
                banDuration = escalationResult.durationMillis();
            } else {
                banDuration = TimeFormats.parseDurationToMillis(timeArg);
                if (banDuration <= 0) {
                    CommandTextUtils.sendTimeFormatHint(sender, "", "封禁");
                    return false;
                }

            }

            long banEndTime = TimeFormats.calculateEndTime(banDuration);

            BanEntry entry = new BanEntry(
                    target,
                    CommandTextUtils.getSenderName(sender),
                    banEndTime,
                    reason,
                    isAuto
            );

            BanManager.BanMutationResult result = plugin.getBanManager().tryBanPlayer(entry, silent);
            if (!result.isApplied()) {
                BanResultFeedback.sendFailure(sender, result, target, false);
                return true;
            }

            if (escalationResult != null && escalationResult.offenseCount() > 0) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatEscalatedBan(
                        target, escalationResult.offenseCount(), TimeFormats.formatDuration(banDuration, TimeFormats.isEnglishLocale())));
            }
            return true;
        }

        private void sendUsage(CommandSender sender) {
            MessageUtils.sendMessage(sender, "§c用法错误喵: /ban <玩家> <时间/auto> <原因>");
            MessageUtils.sendMessage(sender, "§c时间单位喵: s(秒), m(分), h(时), d(天), w(周), M(月), y(年)");
            MessageUtils.sendMessage(sender, "§c使用 auto 自动计算封禁时间喵（基于警告次数）");
            MessageUtils.sendMessage(sender, "§7在第一位加上 -s 可静默执行（不向全服广播）喵");
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            int offset = (args.length > 0 && args[0].equalsIgnoreCase("-s")) ? 1 : 0;
            if (args.length - offset == 1) {
                String prefix = args[offset].toLowerCase(Locale.ROOT);
                List<String> completions = new ArrayList<>();
                if (offset == 0 && "-s".startsWith(prefix)) completions.add("-s");
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(p.getName());
                }
                return completions;
            }
            if (args.length - offset == 3) {
                String prefix = args[offset + 2].toLowerCase(Locale.ROOT);
                List<String> presets = plugin.getConfig().getStringList("preset-reasons");

                if (presets.isEmpty() && plugin.getConfig().isConfigurationSection("preset-reasons")) {
                    presets = new ArrayList<>(plugin.getConfig().getConfigurationSection("preset-reasons").getKeys(false));
                }
                List<String> completions = new ArrayList<>();
                for (String key : presets) {
                    if (key.toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(key);
                }
                return completions;
            }
            return null;
        }

    }

    public static final class BanIp implements CommandExecutor, TabCompleter {

        private final Lengbanlist plugin;

        public BanIp(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        public boolean execute(CommandSender sender, String s, String[] args) {
            if (!plugin.isFeatureSwitchOn("ban-ip")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }

            if (sender instanceof Player) {
                Player player = (Player) sender;
                if (!sender.isOp() && !player.hasPermission("lengbanlist.banip")) {
                    MessageUtils.sendMessage(sender, "§c你没有权限使用此命令。");
                    return false;
                }
            }

            CommandArguments.Args parsed = CommandArguments.parseSilent(args);
            boolean silent = parsed.silent();
            args = parsed.values();

            if (args.length < 3) {
                MessageUtils.sendMessage(sender, "§c用法错误喵: /ban-ip <IP/玩家名> <时间/auto> <原因>");
                MessageUtils.sendMessage(sender, "§c时间单位喵: s(秒), m(分), h(时), d(天), w(周), M(月), y(年)");
                MessageUtils.sendMessage(sender, "§c使用 auto 自动计算封禁时间喵");
                MessageUtils.sendMessage(sender, "§7在第一位加上 -s 可静默执行（不向全服广播）喵");
                MessageUtils.sendMessage(sender, "§7也可以直接写玩家名，取其当前或最近一次登录的 IP 喵");
                return false;
            }

            // 通配符（1.2.x.x）必须转成 CIDR 再入库：匹配逻辑只认精确 IP 或 CIDR，
            // 原样存进去的 "1.2.x.x" 永远不会命中，封禁等于没封。
            String ip = IpPatternMatcher.normalizeIpOrCidr(args[0]);
            if (ip == null) {
                if (looksLikeIpSyntax(args[0])) {
                    MessageUtils.sendMessage(sender, "§c无效的IP地址或不允许封禁此IP");
                    return false;
                }
                ip = resolveLogonIp(args[0]);
                if (ip == null) {
                    MessageUtils.sendMessage(sender, "§c" + args[0] + " 既不是可用的 IP，也没有查到该玩家的登录 IP。");
                    return false;
                }
                Set<String> shared = playersSharingIp(ip);
                if (shared.size() > 1) {
                    MessageUtils.sendMessage(sender, "§cIP " + ip + " 被 " + shared.size()
                            + " 名玩家共用，疑似 NAT 或代理转发地址，已拒绝按玩家名自动封禁。");
                    MessageUtils.sendMessage(sender, "§c确认要封禁该地址，请直接执行: /ban-ip " + ip + " <时间/auto> <原因>");
                    return false;
                }
            }

            if (!plugin.getPunishmentGate().canPunishIpTarget(plugin.getPunishmentGate().getStaffPriority(sender), ip)) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatImmunityDenied(ip));
                return false;
            }

            if (plugin.getBanManager().isIpBanned(ip)) {
                MessageUtils.sendMessage(sender, "§cIP " + ip + " 已经被封禁");
                return false;
            }

            boolean isAuto = args[1].equalsIgnoreCase("auto");
            long banDuration;
            DurationPolicyHook.Decision escalationResult = null;

            if (isAuto) {
                escalationResult = plugin.getDurationPolicy().autoIpBan(ip);
                banDuration = escalationResult.durationMillis();
            } else {
                banDuration = TimeFormats.parseDurationToMillis(args[1]);
                if (banDuration <= 0) {
                    CommandTextUtils.sendTimeFormatHint(sender, "", "封禁");
                    return false;
                }
            }

            long banEndTime = TimeFormats.calculateEndTime(banDuration);
            String rawReason = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
            String reason = CommandArguments.presetReason(plugin, rawReason);

            BanManager.BanMutationResult result = plugin.getBanManager().tryBanIp(
                    new BanIpEntry(ip, CommandTextUtils.getSenderName(sender), banEndTime, reason, isAuto),
                    silent
            );
            if (!result.isApplied()) {
                BanResultFeedback.sendFailure(sender, result, ip, true);
                return true;
            }

            if (escalationResult != null && escalationResult.offenseCount() > 0) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatEscalatedBan(
                        ip, escalationResult.offenseCount(), TimeFormats.formatDuration(banDuration, TimeFormats.isEnglishLocale())));
            }
            return true;
        }

        private String resolveLogonIp(String target) {
            Player online = plugin.getServer().getPlayerExact(target);
            if (online != null) {
                InetSocketAddress address = online.getAddress();
                if (address != null && address.getAddress() != null) {
                    return IpPatternMatcher.normalizeIpOrCidr(address.getAddress().getHostAddress());
                }
            }
            return IpPatternMatcher.normalizeIpOrCidr(plugin.getDatabaseManager().getPlayerIp(target));
        }

        /** 看起来像 IP、CIDR 或通配符写法，但没能通过归一化——属于格式错误而非玩家名。 */
        static boolean looksLikeIpSyntax(String value) {
            if (value == null || value.isEmpty()) return false;
            if (value.indexOf(':') >= 0 || value.indexOf('/') >= 0) return true;
            return value.matches("(?i)[0-9x]+(?:\\.[0-9x]+)+");
        }

        /** 连接地址或历史记录里共用同一个 IP 的玩家名；超过 1 个说明是 NAT 或代理出口，不能按玩家名自动封。 */
        private Set<String> playersSharingIp(String ip) {
            Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (Player online : plugin.getServer().getOnlinePlayers()) {
                InetSocketAddress address = online.getAddress();
                if (address != null && address.getAddress() != null
                        && IpPatternMatcher.sameIp(ip, address.getAddress().getHostAddress())) {
                    names.add(online.getName());
                }
            }
            List<String> recorded = plugin.getDatabaseManager().getPlayersByIp(ip);
            if (recorded != null) {
                for (String name : recorded) {
                    if (name != null && !name.trim().isEmpty()) names.add(name);
                }
            }
            return names;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            int offset = (args.length > 0 && args[0].equalsIgnoreCase("-s")) ? 1 : 0;
            if (args.length - offset == 1) {
                String prefix = args[offset].toLowerCase(Locale.ROOT);
                List<String> completions = new ArrayList<>();
                if (offset == 0 && "-s".startsWith(prefix)) completions.add("-s");
                for (Player online : plugin.getServer().getOnlinePlayers()) {
                    if (online.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        completions.add(online.getName());
                    }
                }
                return completions;
            }
            if (args.length - offset == 3) {
                String prefix = args[offset + 2].toLowerCase(Locale.ROOT);
                List<String> presets = new ArrayList<>();
                if (plugin.getConfig().isConfigurationSection("preset-reasons")) {
                    presets.addAll(plugin.getConfig().getConfigurationSection("preset-reasons").getKeys(false));
                }
                List<String> completions = new ArrayList<>();
                for (String key : presets) {
                    if (key.toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(key);
                }
                return completions;
            }
            return null;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            return execute(sender, label, args);
        }

    }

    public static final class Unban implements CommandExecutor {

        private final Lengbanlist plugin;

        public Unban(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        public boolean execute(CommandSender sender, String s, String[] args) {
            if (!plugin.isFeatureSwitchOn("unban")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }


            if (sender instanceof Player) {
                Player player = (Player) sender;
                if (!sender.isOp() && !(player.hasPermission("lengbanlist.unban"))) {
                    MessageUtils.sendMessage(sender, "§c你没有权限使用此命令。");
                    return false;
                }
            }


            CommandArguments.Args parsed = CommandArguments.parseSilent(args);
            boolean silent = parsed.silent();
            args = parsed.values();

            if (args.length < 1) {
                MessageUtils.sendMessage(sender, "§c用法错误喵: /unban [-s] <玩家名/IP>");
                return false;
            }

            if (IpPatternMatcher.looksLikeIp(args[0])) {
                String normalized = IpPatternMatcher.normalizeIpOrCidr(args[0]);
                if (normalized == null) {
                    MessageUtils.sendMessage(sender, "§c无效的IP地址");
                    return false;
                }
                BanManager.BanMutationResult result = plugin.getBanManager()
                        .tryUnbanIp(normalized, CommandTextUtils.getSenderName(sender), silent);
                if (!result.isApplied()) {
                    BanResultFeedback.sendFailure(sender, result, normalized, true);
                }
            } else {
                BanManager.BanMutationResult result = plugin.getBanManager()
                        .tryUnbanPlayer(args[0], CommandTextUtils.getSenderName(sender), silent);
                if (!result.isApplied()) {
                    BanResultFeedback.sendFailure(sender, result, args[0], false);
                }
            }
            return true;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            return execute(sender, label, args);
        }

    }

    public static final class SetBan implements CommandExecutor, TabCompleter {

        private final Lengbanlist plugin;

        public SetBan(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("setban")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }


            if (!(sender instanceof Player) || !sender.isOp()) {
                if (!sender.hasPermission("lengbanlist.setban")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                    return true;
                }
            }


            if (args.length < 3) {
                sendUsage(sender);
                return true;
            }


            String target = args[0];
            String timeArg = args[1];
            String reason = String.join(" ", Arrays.copyOfRange(args, 2, args.length));

            BanManager banManager = plugin.getBanManager();


            boolean isIp = IpPatternMatcher.looksLikeIp(target);
            if (isIp) {
                String normalizedIp = IpPatternMatcher.normalizeIpOrCidr(target);
                if (normalizedIp == null) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c无效的IP地址");
                    return true;
                }
                target = normalizedIp;
            }


            boolean allowed = isIp
                    ? plugin.getPunishmentGate().canPunishIpTarget(
                            plugin.getPunishmentGate().getStaffPriority(sender), target)
                    : plugin.getPunishmentGate().canPunish(sender, target);
            if (!allowed) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatImmunityDenied(target));
                return true;
            }

            if (!isIp) {
                boolean banned = banManager.isPlayerBanned(target) || banManager.isIpBanned(target);
                if (!banned) {
                    PlayerIdentity identity = plugin.getIdentityResolver().resolve(target);
                    banned = identity.hasUuid() && banManager.isPlayerBannedByUuid(identity.uuid());
                }
                if (!banned) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c目标 " + target + " 未被封禁，无法设置封禁时间。");
                    return true;
                }
            }


            long banDuration;
            boolean isAuto = false;
            DurationPolicyHook.Decision escalationResult = null;

            if (timeArg.equalsIgnoreCase("forever")) {
                banDuration = Long.MAX_VALUE;
            } else if (timeArg.equalsIgnoreCase("auto")) {
                isAuto = true;
                escalationResult = isIp ? plugin.getDurationPolicy().autoIpBan(target)
                        : plugin.getDurationPolicy().autoBan(target);
                banDuration = escalationResult.durationMillis();
            } else {
                banDuration = TimeFormats.parseDurationToMillis(timeArg);
                if (banDuration <= 0) {
                    CommandTextUtils.sendTimeFormatHint(sender, plugin.getMessagePrefix(), "封禁");
                    return true;
                }
            }


            BanManager.BanMutationResult result;
            if (isIp) {

                BanIpEntry existingBanIp = banManager.getBanIpEntry(target);
                if (existingBanIp == null) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§cIP " + target + " 未被封禁，无法设置封禁时间。");
                    return true;
                }
                BanIpEntry updatedIp = existingBanIp.withEndTime(TimeFormats.calculateEndTime(banDuration))
                        .withReason(reason)
                        .withAuto(isAuto);
                result = banManager.tryUpdateIpBan(updatedIp);
            } else {

                BanEntry existingBan = banManager.getBanEntry(target);
                if (existingBan == null) {
                    PlayerIdentity identity = plugin.getIdentityResolver().resolve(target);
                    if (identity.hasUuid()) {
                        existingBan = banManager.getBanEntryByUuid(identity.uuid());
                    }
                }
                if (existingBan == null) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c玩家 " + target + " 未被封禁，无法设置封禁时间。");
                    return true;
                }
                BanEntry updatedBan = existingBan.withEndTime(TimeFormats.calculateEndTime(banDuration))
                        .withReason(reason)
                        .withAuto(isAuto);
                result = banManager.tryUpdateBan(updatedBan);
            }

            if (!result.isApplied()) {
                BanResultFeedback.sendFailure(sender, result, target, isIp);
                return true;
            }


            String durationStr;
            if (banDuration == Long.MAX_VALUE) {
                durationStr = "永久";
            } else {
                durationStr = TimeFormats.formatDuration(banDuration);
            }

            if (escalationResult != null && escalationResult.offenseCount() > 0) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatEscalatedBan(
                        target, escalationResult.offenseCount(), TimeFormats.formatDuration(banDuration)));
            }
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a成功更新目标 " + target + " 的封禁时间，新的封禁时长为: §e" + durationStr + "§a，理由: §e" + reason);
            plugin.getAuditManager().log("设置封禁时间", CommandTextUtils.getSenderName(sender), target, durationStr + " - " + reason);

            return true;
        }

        private void sendUsage(CommandSender sender) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法错误喵: /setban <玩家名/IP> <时间/forever/auto> <理由>");
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c时间单位喵: s(秒), m(分钟), h(小时), d(天), w(周), M(月), y(年)");
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c使用 'forever' 表示永久封禁，使用 'auto' 自动计算封禁时间喵（基于警告次数）");
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            List<String> completions = new ArrayList<>();
            if (args.length == 1) {
                String prefix = args[0].toLowerCase(Locale.ROOT);
                for (BanEntry e : plugin.getBanManager().getBanList()) {
                    if (e.getTarget().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(e.getTarget());
                }
                for (BanIpEntry e : plugin.getBanManager().getBanIpList()) {
                    if (e.getIp().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(e.getIp());
                }
            }
            return completions;
        }

    }

    public static final class Kick implements CommandExecutor, TabCompleter {

        private static final java.util.concurrent.ConcurrentHashMap<String, Long> LAST_KICK = new java.util.concurrent.ConcurrentHashMap<>();
        private static final long KICK_COOLD_MS = 1500L;

        private final Lengbanlist plugin;

        public Kick(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("kick")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }

            if (!sender.hasPermission("lengbanlist.kick")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }

            String senderKey = CommandTextUtils.getSenderName(sender);
            long now = System.currentTimeMillis();
            Long last = LAST_KICK.get(senderKey);
            if (last != null && now - last < KICK_COOLD_MS) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e操作过于频繁,请稍候再试");
                return true;
            }
            LAST_KICK.put(senderKey, now);

            CommandArguments.Args parsed = CommandArguments.parseSilent(args);
            boolean silent = parsed.silent();
            args = parsed.values();

            if (args.length < 1) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法喵: /kick [-s] <玩家> [原因]");
                return true;
            }

            Player target = Bukkit.getPlayer(args[0]);
            if (target == null) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c玩家 " + args[0] + " 不在线或不存在。");
                return true;
            }

            if (!plugin.getPunishmentGate().canPunish(sender, target.getName())) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatImmunityDenied(target.getName()));
                return true;
            }

            String reason = args.length > 1 ? String.join(" ", Arrays.copyOfRange(args, 1, args.length)) : "§c你已被管理员踢出服务器";
            Model model = plugin.getModelManager().getCurrentModel();

            String kickScreen = model.formatKickScreen(target.getName(),
                    org.leng.service.BanScreenMessage.modelLabel(), senderKey, reason);
            ServerScheduler.runTask(plugin, target, () -> target.kickPlayer(kickScreen));
            plugin.getAuditManager().log("踢出", CommandTextUtils.getSenderName(sender), target.getName(), reason);
            if (!silent) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + model.formatKickSuccess(target.getName(), reason));
            }

            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            List<String> completions = new ArrayList<>();
            if (args.length == 1) {
                String prefix = args[0].toLowerCase(Locale.ROOT);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(p.getName());
                }
            }
            return completions;
        }
    }
}
