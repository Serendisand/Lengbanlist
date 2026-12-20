package org.leng.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.gui.GuiCommands;
import org.leng.object.BanEntry;
import org.leng.object.BanIpEntry;
import org.leng.object.AuditEntry;
import org.leng.object.MuteEntry;
import org.leng.object.ReportEntry;
import org.leng.api.DurationPolicyHook;
import org.leng.service.BanManager;
import org.leng.service.BanResultFeedback;
import org.leng.integration.ModelManager;
import org.leng.integration.WebhookNotifier;
import org.leng.models.Model;
import org.leng.util.CommandTextUtils;
import org.leng.util.MessageUtils;
import org.leng.util.TimeFormats;
import org.leng.util.IpPatternMatcher;

import java.io.File;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;

public class LengbanlistCommand extends Command implements CommandExecutor, TabCompleter {

    private final Lengbanlist plugin;
    private final GuiCommands.Gui guiCommand;

    public LengbanlistCommand(String name, Lengbanlist plugin) {
        super(name);
        this.plugin = plugin;
        this.guiCommand = new GuiCommands.Gui(plugin);
    }

    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {
        Model currentModel = ModelManager.getInstance().getCurrentModel();
        if (args.length == 0) {
            if (!sender.hasPermission("lengbanlist.help")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                return true;
            }
            currentModel.showHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "toggle":
                if (!sender.hasPermission("lengbanlist.toggle")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (!plugin.isFeatureAvailable("broadcast")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                boolean enabled = !plugin.isAutoBroadcastEnabled();
                plugin.setAutoBroadcastEnabled(enabled);
                MessageUtils.sendMessage(sender, currentModel.formatBroadcastToggle(enabled));
                plugin.getAuditManager().log(enabled ? "开启广播" : "关闭广播", CommandTextUtils.getSenderName(sender), "", "");
                break;
            case "a":
                if (!sender.hasPermission("lengbanlist.broadcast")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (!plugin.isFeatureAvailable("broadcast")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                plugin.getBroadcastManager().broadcastNow(sender);
                break;
            case "list":
                if (!plugin.isFeatureSwitchOn("ban")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.list")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                showBanList(sender);
                break;
            case "reload":
                if (!sender.hasPermission("lengbanlist.reload")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (!plugin.isFeatureAvailable("reload")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                plugin.reloadConfig();
                if (plugin.getWarnManager() != null) {
                    plugin.getWarnManager().reloadPolicy();
                }
                if (plugin.getLuaExtensionLoader() != null) {
                    plugin.getLuaExtensionLoader().reload();
                }
                ModelManager.getInstance().reloadModel();

                File broadcastFile = new File(plugin.getDataFolder(), "broadcast.yml");
                if (broadcastFile.exists()) {
                    try {
                        plugin.reloadBroadcastConfig(broadcastFile);
                    } catch (Exception e) {
                        plugin.getLogger().warning("重载broadcast.yml失败: " + e.getMessage());
                    }
                }
                File chatConfigFile = new File(plugin.getDataFolder(), "chatconfig.yml");
                if (chatConfigFile.exists()) {
                    try {
                        plugin.reloadChatConfig(chatConfigFile);
                    } catch (Exception e) {
                        plugin.getLogger().warning("重载chatconfig.yml失败: " + e.getMessage());
                    }
                }
                plugin.refreshFeatureCommands();
                plugin.invalidateListenerConfigCaches();
                // 模型文件可能刚被重新加载，提示文案要取新的当前模型对象。
                MessageUtils.sendMessage(sender, ModelManager.getInstance().getCurrentModel().formatReloadSuccessMessage());
                plugin.reloadWebServer();

                if (plugin.getThemeManager() != null) {
                    plugin.getThemeManager().load();
                }
                org.leng.util.PlayerProfileResolver.clearCache();
                if (plugin.getMuteManager() != null) {
                    plugin.getMuteManager().reloadMuteCache();
                }

                if (plugin.getDatabaseManager() != null) {
                    plugin.reloadStorageConfig();
                    plugin.getDatabaseManager().applyCacheConfig();
                    plugin.getDatabaseManager().reloadBanCache();
                    plugin.getIdentityResolver().invalidateAll();
                }
                if (plugin.getChatListener() != null) {
                    plugin.getChatListener().invalidateFilterCache();
                }
                if (plugin.getModelMarketClient() != null) {
                    plugin.getModelMarketClient().getCachedIndex();
                }
                plugin.restartScheduledTasks();
                if (plugin.getWebServer() != null) {
                    plugin.getWebServer().reloadAuth();
                }
                break;
            case "add": {
                int probeOffset = (args.length >= 2 && args[1].equalsIgnoreCase("-s")) ? 2 : 1;
                if (args.length > probeOffset && IpPatternMatcher.looksLikeIp(args[probeOffset])) {
                    if (!plugin.isFeatureSwitchOn("ban-ip")) {
                        plugin.sendFeatureDisabledMessage(sender);
                        return true;
                    }
                } else {
                    if (!plugin.isFeatureSwitchOn("ban")) {
                        plugin.sendFeatureDisabledMessage(sender);
                        return true;
                    }
                }

                if (!sender.hasPermission("lengbanlist.ban") && !sender.hasPermission("lengbanlist.banip")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                String[] delegateArgs = Arrays.copyOfRange(args, 1, args.length);

                int ipOffset = 0;
                if (delegateArgs.length > 0 && delegateArgs[0].equalsIgnoreCase("-s")) {
                    ipOffset = 1;
                }
                boolean isIp = delegateArgs.length > ipOffset && (
                        IpPatternMatcher.isValidIpOrCidrOrWildcard(delegateArgs[ipOffset])
                                || delegateArgs[ipOffset].contains(":"));
                if (isIp) {
                    return new BanCommands.BanIp(plugin).onCommand(sender, null, label, delegateArgs);
                }
                return new BanCommands.Ban(plugin).onCommand(sender, null, label, delegateArgs);
            }
            case "remove":
                if (!plugin.isFeatureSwitchOn("unban")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.unban")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                return new BanCommands.Unban(plugin).onCommand(sender, null, label, Arrays.copyOfRange(args, 1, args.length));
            case "help":
                if (!sender.hasPermission("lengbanlist.help")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                currentModel.showHelp(sender);
                break;
            case "open":
                if (!plugin.isFeatureSwitchOn("chest-ui")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.open")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (sender instanceof Player) {
                    Player player = (Player) sender;
                    player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.0f);
                    guiCommand.openChestUI(player);
                } else {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c此命令只能由玩家执行。");
                }
                break;
            case "getip":
                if (!plugin.isFeatureSwitchOn("getip")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.getip")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                return new QueryCommands.GetIp(plugin).onCommand(sender, null, label, Arrays.copyOfRange(args, 1, args.length));
            case "model":
                if (!plugin.isFeatureSwitchOn("model")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.model")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (args.length < 2) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l命令格式不对喵，正确格式/lban model <模型名称>");
                    MessageUtils.sendMessage(sender, availableModelsText());
                    return true;
                }
                String modelName = args[1];
                Model selected = ModelManager.getInstance().getModels()
                        .get(modelName.toLowerCase(java.util.Locale.ROOT));
                if (selected != null) {
                    ModelManager.switchModel(modelName);
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a已切换到模型: " + selected.getName());
                } else {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不认识这个模型喵。");
                    MessageUtils.sendMessage(sender, availableModelsText());
                }
                break;
            case "models":
                if (!sender.hasPermission("lengbanlist.model")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (!plugin.isFeatureAvailable("model")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                return new ModelsCommand(plugin).onCommand(sender, null, label, Arrays.copyOfRange(args, 1, args.length));
            case "mute":
                if (!plugin.isFeatureSwitchOn("mute")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.mute")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                return new MuteCommands.Mute(plugin).onCommand(sender, null, label, Arrays.copyOfRange(args, 1, args.length));
            case "unmute":
                if (!plugin.isFeatureSwitchOn("mute")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.mute")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                return new MuteCommands.Unmute(plugin).onCommand(sender, null, label, Arrays.copyOfRange(args, 1, args.length));
            case "list-mute":
                if (!plugin.isFeatureSwitchOn("mute")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.listmute")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                showMuteList(sender);
                break;
            case "warn":
                if (!plugin.isFeatureSwitchOn("warn")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.warn")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                return new WarnCommands.Warn(plugin).onCommand(sender, null, label, Arrays.copyOfRange(args, 1, args.length));
            case "unwarn":
                if (!plugin.isFeatureSwitchOn("unwarn")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.unwarn")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                return new WarnCommands.Unwarn(plugin).onCommand(sender, null, label, Arrays.copyOfRange(args, 1, args.length));
            case "report":
                if (!(sender instanceof Player)) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c此命令只能由玩家执行。");
                    return true;
                }

                String[] reportArgs = Arrays.copyOfRange(args, 1, args.length);
                return new ReportCommands.Report(plugin).onCommand(sender, this, label, reportArgs);
            case "freeze":
                return new FreezeCommands.Freeze(plugin).onCommand(sender, this, label, Arrays.copyOfRange(args, 1, args.length));
            case "unfreeze":
                return new FreezeCommands.Unfreeze(plugin).onCommand(sender, this, label, Arrays.copyOfRange(args, 1, args.length));
            case "admin":
                if (!plugin.isFeatureSwitchOn("admin")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.admin")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                new ReportCommands.AdminReport(plugin).onCommand(sender, this, label, args);
                break;
            case "check":
                if (!plugin.isFeatureSwitchOn("check")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.check")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (args.length < 2) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l命令格式不对喵，正确格式：/lban check <玩家名/IP>");
                    return true;
                }
                String checkTarget = args[1];
                String normalizedCheck = IpPatternMatcher.normalizeIpOrCidr(checkTarget);
                if (normalizedCheck != null) checkTarget = normalizedCheck;
                QueryCommands.Check checkCommand = new QueryCommands.Check(plugin);
                checkCommand.execute(sender, "check", new String[]{checkTarget});
                break;
            case "info":
                if (!plugin.isFeatureSwitchOn("info")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.info")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                return new QueryCommands.Info(plugin).onCommand(sender, null, "info", new String[0]);
            case "history":
                if (!plugin.isFeatureSwitchOn("history")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.history")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (args.length < 2) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法喵: /lban history <玩家名>");
                    return true;
                }
                String[] histArgs = Arrays.copyOfRange(args, 1, args.length);
                if (histArgs.length > 0) {
                    String histTarget = histArgs[0];
                    String normalizedHist = IpPatternMatcher.normalizeIpOrCidr(histTarget);
                    if (normalizedHist != null) histArgs[0] = normalizedHist;
                }
                return new QueryCommands.History(plugin).onCommand(sender, this, "history", histArgs);
            case "audit":
                if (!plugin.isFeatureSwitchOn("audit")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.audit")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("export")) {
                    if (!plugin.isFeatureSwitchOn("export")) {
                        plugin.sendFeatureDisabledMessage(sender);
                        return true;
                    }
                    if (!sender.hasPermission("lengbanlist.export")) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                        return true;
                    }
                    int auditExportLimit = 0;
                    if (args.length >= 3) {
                        try {
                            auditExportLimit = Integer.parseInt(args[2]);
                        } catch (NumberFormatException e) {
                            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l导出数量格式不对喵，正确格式: /lban audit export [数量]");
                            return true;
                        }
                    }
                    plugin.getAuditManager().exportAudit(sender, auditExportLimit);
                    break;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("verify")) {
                    if (!sender.hasPermission("lengbanlist.export")) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                        return true;
                    }
                    if (!plugin.isFeatureAvailable("export")) {
                        plugin.sendFeatureDisabledMessage(sender);
                        return true;
                    }
                    plugin.getAuditManager().verifyAudit(sender);
                    break;
                }
                String auditFilter = args.length >= 2 ? args[1] : "";
                List<AuditEntry> auditLogs = plugin.getAuditManager().getLogsByActor(auditFilter, 20);
                if (auditLogs.isEmpty()) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c暂无审计记录" + (auditFilter.isEmpty() ? "" : " (操作人: " + auditFilter + ")"));
                    return true;
                }
                MessageUtils.sendMessage(sender, "§7--§bLengbanlist 审计日志" + (auditFilter.isEmpty() ? "" : " (操作人: §f" + auditFilter + "§b)") + "§7--");
                for (AuditEntry auditEntry : auditLogs) {
                    String mark = auditEntry.isSuccess() ? "§a[成功]" : "§c[失败]";
                    String serverTag = auditEntry.getServer().isEmpty() ? "" : "§8@" + auditEntry.getServer();
                    MessageUtils.sendMessage(sender, mark + " §7[" + TimeFormats.formatTimestamp(auditEntry.getTimestamp()) + "] §e" + auditEntry.getAction() + " §f" + auditEntry.getActor() + serverTag + " §7→ §f" + auditEntry.getTarget() + " §7" + auditEntry.getReason());
                }
                break;
            case "webhook":
                if (!sender.hasPermission("lengbanlist.webhook")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (!plugin.isFeatureSwitchOn("webhook-events")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("test")) {
                    if (plugin.getWebhookNotifier() == null) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§cWebhook 模块尚未初始化。");
                        break;
                    }
                    plugin.getWebhookNotifier().sendTest(sender);
                    break;
                }
                showWebhookStatus(sender);
                break;
            case "handle":
                if (!plugin.isFeatureSwitchOn("admin")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.admin")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (args.length < 3) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l命令格式不对喵，正确格式: /lban handle <举报ID> <时间/auto/forever> [原因]");
                    return true;
                }
                ReportEntry handleReport = plugin.getReportManager().getReport(args[1]);
                if (handleReport == null) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c未找到举报编号: " + args[1]);
                    return true;
                }
                String handleStatus = handleReport.getStatus();
                if (handleStatus == null || (!handleStatus.equals("未处理") && !handleStatus.equals("受理中") && !handleStatus.equals("已读"))) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c该举报已处理，无法再次操作。");
                    return true;
                }
                String handleTarget = handleReport.getTarget();
                boolean handleIpTarget = IpPatternMatcher.isValidIpOrCidrOrWildcard(handleTarget);
                // 处理举报也是一次封禁，必须服从与 /ban、/ban-ip 相同的功能开关、权限与免疫权重。
                if (!plugin.isFeatureAvailable(handleIpTarget ? "ban-ip" : "ban")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission(handleIpTarget ? "lengbanlist.banip" : "lengbanlist.ban")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (handleIpTarget
                        ? !plugin.getPunishmentGate().canPunishIpTarget(
                                plugin.getPunishmentGate().getStaffPriority(sender), handleTarget)
                        : !plugin.getPunishmentGate().canPunish(sender, handleTarget)) {
                    MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatImmunityDenied(handleTarget));
                    return true;
                }
                boolean handleAuto = args[2].equalsIgnoreCase("auto");
                try {
                    long handleEndTime;
                    DurationPolicyHook.Decision handleEscalationResult = null;
                    if (args[2].equalsIgnoreCase("forever")) {
                        handleEndTime = Long.MAX_VALUE;
                    } else if (handleAuto) {
                        handleEscalationResult = handleIpTarget
                                ? plugin.getDurationPolicy().autoIpBan(handleTarget)
                                : plugin.getDurationPolicy().autoBan(handleTarget);
                        handleEndTime = TimeFormats.calculateEndTime(handleEscalationResult.durationMillis());
                    } else {
                        long handleDuration = TimeFormats.parseDurationToMillis(args[2]);
                        if (handleDuration <= 0) {
                            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c时间格式无效喵，请使用：10s, 5m, 2h, 7d, 1w, 1M, 1y, forever, auto");
                            return true;
                        }
                        handleEndTime = TimeFormats.calculateEndTime(handleDuration);
                    }
                    String handleReason = args.length > 3 ? String.join(" ", Arrays.copyOfRange(args, 3, args.length)) : handleReport.getReason();
                    BanManager.BanMutationResult handleResult = plugin.getReportManager().tryBanFromReport(
                            handleReport, CommandTextUtils.getSenderName(sender), handleEndTime, handleReason, handleAuto);
                    if (!handleResult.isApplied()) {
                        BanResultFeedback.sendFailure(sender, handleResult, handleTarget, handleIpTarget);
                        break;
                    }
                    if (handleEscalationResult != null && handleEscalationResult.offenseCount() > 0) {
                        MessageUtils.sendMessage(sender, currentModel.formatEscalatedBan(handleTarget,
                                handleEscalationResult.offenseCount(),
                                TimeFormats.formatDuration(handleEscalationResult.durationMillis(), TimeFormats.isEnglishLocale())));
                    }
                    String handleDurationText = handleEndTime == Long.MAX_VALUE
                            ? (TimeFormats.isEnglishLocale() ? "permanently" : "永久")
                            : TimeFormats.formatDuration(handleEndTime - System.currentTimeMillis(), TimeFormats.isEnglishLocale());
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a已处理举报 " + handleReport.getId() + "，封禁玩家 " + handleTarget + "（" + handleDurationText + "）");
                } catch (IllegalArgumentException e) {

                    String detail = e.getMessage();
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c" + (detail == null ? "参数无效" : detail));
                }
                break;
            case "alts":
                if (!plugin.isFeatureSwitchOn("alts")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.alts")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                if (args.length < 2 || args[1].isEmpty()) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l命令格式不对喵，正确格式: /lban alts <玩家名>");
                    return true;
                }
                if (IpPatternMatcher.looksLikeIp(args[1])) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l参数应为玩家名，不能是 IP：/lban alts <玩家名>");
                    return true;
                }
                plugin.getAltsCommand().execute(sender, args[1]);
                break;
            case "sync":
                if (!plugin.isFeatureSwitchOn("sync")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.sync")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                plugin.getSyncManager().execute(sender);
                break;
            case "rollback":
                if (!plugin.isFeatureSwitchOn("rollback")) {
                    plugin.sendFeatureDisabledMessage(sender);
                    return true;
                }
                if (!sender.hasPermission("lengbanlist.rollback")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                String[] rollbackArgs = args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0];
                return new StaffCommands.Rollback(plugin).onCommand(sender, null, "lban rollback", rollbackArgs);
            case "ext":
                return new LuaExtensionCommand(plugin).onCommand(sender, this, label,
                        args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0]);
            case "status":
                if (!sender.hasPermission("lengbanlist.info")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                    return true;
                }
                showStatus(sender);
                break;
            default:
                // 扩展提供的子命令。放在所有内置分支之后：核心自己的子命令优先级更高，
                // 扩展无法顶替它们。详见 CommandSpec.parent。
                if (plugin.getCommandRegistry() != null
                        && plugin.getCommandRegistry().dispatchSubcommand(
                                CommandRegistry.SUBCOMMAND_PARENT, args[0], sender, label, args)) {
                    return true;
                }

                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c未知子命令喵: §f" + args[0] + "§c，输入 §f/lban help §c看看能用什么喵。");
                StringBuilder available = new StringBuilder("§6§l可用子命令： §b");
                for (String s : subcommandSuggestions()) {
                    available.append(s).append(" ");
                }
                MessageUtils.sendMessage(sender, available.toString());
                break;
        }
        return true;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return execute(sender, label, args);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            for (String s : subcommandSuggestions()) {
                if (s.startsWith(prefix)) completions.add(s);
            }
        } else if (args.length >= 2 && args[0].equalsIgnoreCase("ext")) {

            return new LuaExtensionCommand(plugin).onTabComplete(sender, null, "", Arrays.copyOfRange(args, 1, args.length));
        } else if (args.length >= 2 && args[0].equalsIgnoreCase("models")) {

            return new ModelsCommand(plugin).onTabComplete(sender, null, "", Arrays.copyOfRange(args, 1, args.length));
        } else if (args.length >= 2 && args[0].equalsIgnoreCase("freeze")) {

            return new FreezeCommands.Freeze(plugin).onTabComplete(sender, null, "", Arrays.copyOfRange(args, 1, args.length));
        } else if (args.length >= 2 && args[0].equalsIgnoreCase("unfreeze")) {

            return new FreezeCommands.Unfreeze(plugin).onTabComplete(sender, null, "", Arrays.copyOfRange(args, 1, args.length));
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "mute":
                case "warn":
                case "add":
                case "check":
                case "getip":
                case "history":
                case "alts":
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(p.getName());
                    }
                    break;
                case "audit":
                    for (String s : new String[]{"export", "verify"}) {
                        if (s.startsWith(prefix)) completions.add(s);
                    }
                    break;
                case "report":
                    for (String s : new String[]{"accept", "close", "ack"}) {
                        if (s.startsWith(prefix)) completions.add(s);
                    }
                    break;
                case "webhook":
                    for (String s : new String[]{"test", "status"}) {
                        if (s.startsWith(prefix)) completions.add(s);
                    }
                    break;
                case "handle":
                    for (ReportEntry r : plugin.getReportManager().getPendingReports()) {
                        if (r.getId().startsWith(prefix)) completions.add(r.getId());
                    }
                    break;
                case "unmute":
                    for (MuteEntry e : plugin.getMuteManager().getMuteList()) {
                        if (e.getTarget().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(e.getTarget());
                    }
                    break;
                case "unwarn":
                    for (String name : plugin.getWarnManager().getWarnedPlayers()) {
                        if (name.toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(name);
                    }
                    break;
                case "remove":
                    for (BanEntry e : plugin.getBanManager().getBanList()) {
                        if (e.getTarget().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(e.getTarget());
                    }
                    for (BanIpEntry e : plugin.getBanManager().getBanIpList()) {
                        if (e.getIp().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(e.getIp());
                    }
                    break;
                case "model":
                    for (String name : ModelManager.getInstance().getModels().keySet()) {
                        if (name.toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(name);
                    }
                    break;
            }
        } else if (args.length >= 2 && args[0].equalsIgnoreCase("report")) {
            if (args.length == 2) {
                String prefix = args[1].toLowerCase(Locale.ROOT);
                for (String s : new String[]{"accept", "close", "ack"}) {
                    if (s.startsWith(prefix)) completions.add(s);
                }
            } else if (args.length == 3 && (args[1].equalsIgnoreCase("accept") || args[1].equalsIgnoreCase("close"))) {
                String prefix = args[2].toLowerCase(Locale.ROOT);
                for (ReportEntry r : plugin.getReportManager().getPendingReports()) {
                    if (r.getId().startsWith(prefix)) completions.add(r.getId());
                }
            }
        }
        // 兜底：扩展提供的子命令。放在所有内置分支之后（与执行路径的分派顺序一致），
        // 核心分支没接住时才问注册表——扩展子命令不占独立命令名，Bukkit 不会替它调补全。
        if (completions.isEmpty() && args.length >= 2 && plugin.getCommandRegistry() != null) {
            List<String> fromExtensions = plugin.getCommandRegistry().completeSubcommand(
                    CommandRegistry.SUBCOMMAND_PARENT, args[0], sender, alias, args);
            if (fromExtensions != null) {
                return fromExtensions;
            }
        }
        return completions;
    }

    /** 内置子命令提示表：写死在 {@code /lban} 的 switch 里、不占独立命令名的那些。 */
    private static final List<String> BUILTIN_SUBCOMMANDS = List.of(
            "toggle", "a", "list", "reload", "ext", "add", "remove", "help", "open",
            "getip", "model", "models", "mute", "unmute", "list-mute", "warn", "unwarn",
            "report", "admin", "check", "info", "history", "audit", "webhook", "handle",
            "alts", "sync", "rollback", "freeze", "unfreeze", "status");

    /**
     * 提示与补全共用的子命令名：内置的 + 扩展提供的。
     *
     * <p>合一的原因很实在：两张表分开写时，功能搬进扩展后总会漏改一张，
     * 于是"提示里有、补全里没有"，或者更糟——提示里列着已经搬走的命令。
     */
    private List<String> subcommandSuggestions() {
        LinkedHashSet<String> names = new LinkedHashSet<>(BUILTIN_SUBCOMMANDS);
        if (plugin.getCommandRegistry() != null) {
            names.addAll(plugin.getCommandRegistry().subcommandNames());
        }
        return new ArrayList<>(names);
    }

    private static final int LIST_DISPLAY_LIMIT = 50;

    private void showBanList(CommandSender sender) {
        List<BanEntry> bans = plugin.getBanManager().getBanList();
        List<BanIpEntry> ipBans = plugin.getBanManager().getBanIpList();
        MessageUtils.sendMessage(sender, "§7--§bLengbanlist 封禁名单 §7(玩家 " + bans.size() + " / IP " + ipBans.size() + ")§7--");
        if (bans.isEmpty() && ipBans.isEmpty()) {
            MessageUtils.sendMessage(sender, "§7当前没有封禁记录。");
            return;
        }
        int shown = 0;
        Map<String, Long> banStarts = plugin.getDatabaseManager().getActiveStartTimes("bans");
        Map<String, Long> ipBanStarts = plugin.getDatabaseManager().getActiveStartTimes("ip_bans");
        for (BanEntry entry : bans) {
            if (shown++ >= LIST_DISPLAY_LIMIT) {
                break;
            }
            Long start = banStarts.get(entry.getTarget().toLowerCase(java.util.Locale.ROOT));
            MessageUtils.sendMessage(sender, "§c被封禁者：§f" + entry.getTarget() + " §e处理人：§f" + entry.getStaff() + " §e封禁原因：§f" + entry.getReason() + " §f封禁时长：§e" + TimeFormats.formatDurationBetween(start == null ? 0L : start, entry.getExpiresAtMillis()) + " §f解封时间：§b" + TimeFormats.formatTimestamp(entry.getExpiresAtMillis()));
        }
        for (BanIpEntry entry : ipBans) {
            if (shown++ >= LIST_DISPLAY_LIMIT) {
                break;
            }
            Long start = ipBanStarts.get(entry.getIp().toLowerCase(java.util.Locale.ROOT));
            MessageUtils.sendMessage(sender, "§c被封禁IP：§f" + entry.getIp() + " §e处理人：§f" + entry.getStaff() + " §e封禁原因：§f" + entry.getReason() + " §f封禁时长：§e" + TimeFormats.formatDurationBetween(start == null ? 0L : start, entry.getExpiresAtMillis()) + " §f解封时间：§b" + TimeFormats.formatTimestamp(entry.getExpiresAtMillis()));
        }
        int total = bans.size() + ipBans.size();
        if (total > LIST_DISPLAY_LIMIT) {
            MessageUtils.sendMessage(sender, "§7仅显示前 " + LIST_DISPLAY_LIMIT + " 条，共 " + total + " 条。完整列表：§f/lban open §7或 Web 面板。");
        }
    }

    private String availableModelsText() {
        return "§6§l可用模型： §b" + String.join(" ", ModelManager.getInstance().getModels().keySet());
    }

    private void showWebhookStatus(CommandSender sender) {
        WebhookNotifier notifier = plugin.getWebhookNotifier();
        if (notifier == null) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§cWebhook 模块尚未初始化。");
            return;
        }
        WebhookNotifier.Status status = notifier.status();
        MessageUtils.sendMessage(sender, "§7--§bLengbanlist Webhook 状态§7--");
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7配置：" + (status.isConfigured() ? "§a" : "§e") + status.configState());
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7投递线程：§f" + (status.isRunning() ? "运行中" : "未启动（暂无可投递事件）"));
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7队列深度：§f" + status.queueSize() + "§7/§f" + status.queueCapacity());
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7上次成功：" + (status.lastSuccessAt() > 0L ? "§f" + TimeFormats.formatTimestamp(status.lastSuccessAt()) : "§7无记录"));
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7上次失败：" + (status.lastError().isEmpty() ? "§7无记录"
                : "§c" + status.lastError() + " §7(" + TimeFormats.formatTimestamp(status.lastErrorAt()) + ")"));
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7统计：§a送达 " + status.delivered() + " §e重试 " + status.retried()
                + " §c失败 " + status.failed() + " §c丢弃 " + status.dropped());
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7发送测试消息：§f/lban webhook test");
    }

    private void showMuteList(CommandSender sender) {
        MessageUtils.sendMessage(sender, "§7--§bLengbanlist 禁言名单§7--");
        Map<String, Long> muteStarts = plugin.getDatabaseManager().getActiveStartTimes("mutes");
        for (MuteEntry entry : plugin.getMuteManager().getMuteList()) {
            Long start = muteStarts.get(entry.getTarget().toLowerCase(java.util.Locale.ROOT));
            MessageUtils.sendMessage(sender, "§c被禁言者：§f" + entry.getTarget() + " §e处理人：§f" + entry.getStaff() + " §e禁言原因：§f" + entry.getReason() + " §f禁言时长：§e" + TimeFormats.formatDurationBetween(start == null ? 0L : start, entry.getExpiresAtMillis()) + " §f解禁时间：§b" + TimeFormats.formatTimestamp(entry.getExpiresAtMillis()));
        }
    }

    /** `/lban status`：一眼看清数据库、缓存、Web、跨服同步和扩展的当前状态。 */
    private void showStatus(CommandSender sender) {
        org.leng.storage.DatabaseManager db = plugin.getDatabaseManager();
        MessageUtils.sendMessage(sender, "§7--§bLengbanlist 运行状态§7--");
        MessageUtils.sendMessage(sender, "§7版本：§f" + plugin.getPluginVersion()
                + " §7模型：§f" + ModelManager.getInstance().getCurrentModelName());
        if (db != null) {
            MessageUtils.sendMessage(sender, "§7数据库：§f" + db.getDatabaseProductName()
                    + " §7连接：§f" + (db.isHealthy() ? "§a正常" : "§c异常"));
            MessageUtils.sendMessage(sender, "§7当前生效：§c封禁 §f" + plugin.getBanManager().countActiveBans()
                    + " §cIP封禁 §f" + plugin.getBanManager().countActiveIpBans()
                    + " §c禁言 §f" + plugin.getMuteManager().countActiveMutes()
                    + " §c警告玩家 §f" + plugin.getWarnManager().countWarnedPlayers()
                    + " §c待处理举报 §f" + plugin.getReportManager().getPendingReportCount()
                    + " §c冻结 §f" + db.countFreezes());
        }
        org.leng.web.WebServer web = plugin.getWebServer();
        boolean webEnabled = plugin.getConfig().getBoolean("web.enabled", false);
        MessageUtils.sendMessage(sender, "§7Web 面板：§f" + (web != null && web.isRunning() ? "§a运行中"
                : webEnabled ? "§c已启用但未运行" : "§7未启用")
                + " §7地址：§f" + plugin.getConfig().getString("web.host", "127.0.0.1")
                + ":" + plugin.getConfig().getInt("web.port", 8080));
        org.leng.service.SyncManager sync = plugin.getSyncManager();
        if (sync == null || !sync.isAvailable()) {
            MessageUtils.sendMessage(sender, "§7跨服同步：§7未启用（当前为本地数据库）");
        } else {
            String lastPoll = sync.getLastPollAt() > 0L
                    ? TimeFormats.formatTimestamp(sync.getLastPollAt()) + "（耗时 " + sync.getLastPollMillis() + "ms）"
                    : "尚未轮询";
            MessageUtils.sendMessage(sender, "§7跨服同步：§f游标 §b" + sync.getCursor()
                    + " §7最后轮询：§f" + lastPoll
                    + " §7累计事件：§f" + sync.getAppliedEvents());
            if (!sync.getLastError().isEmpty()) {
                MessageUtils.sendMessage(sender, "§7同步异常：§c" + sync.getLastError());
            }
        }
        if (plugin.getLuaExtensionLoader() != null) {
            int total = plugin.getLuaExtensionLoader().getLoadedExtensions().size();
            long running = plugin.getLuaExtensionLoader().getLoadedExtensions().stream()
                    .filter(ext -> plugin.getLuaExtensionLoader().isRunning(ext.id())).count();
            MessageUtils.sendMessage(sender, "§7Lua 扩展：§f运行中 §a" + running + "§7/§f" + total
                    + (plugin.getLuaExtensionLoader().getLoadFailures().isEmpty() ? ""
                    : " §c加载失败 " + plugin.getLuaExtensionLoader().getLoadFailures().size()));
        }
        Runtime runtime = Runtime.getRuntime();
        long usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L);
        long maxMb = runtime.maxMemory() / (1024L * 1024L);
        MessageUtils.sendMessage(sender, "§7内存占用（JVM）：§f" + usedMb + "MB §7/ §f" + maxMb + "MB");
    }
}
