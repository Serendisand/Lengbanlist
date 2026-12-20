package org.leng.gui;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.leng.Lengbanlist;
import org.leng.object.BanEntry;
import org.leng.object.ReportBanEntry;
import org.leng.object.ReportEntry;
import org.leng.service.BanManager;
import org.leng.service.BanResultFeedback;
import org.leng.service.ReportManager;
import org.leng.util.ErrorReporter;
import org.leng.util.IpPatternMatcher;
import org.leng.util.MessageUtils;
import org.leng.util.PermissionUtils;
import org.leng.util.TimeFormats;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 管理侧举报界面：列表 → 详情 → 受理 / 关闭 / 封禁 / 警告 / 传送。
 */
public final class ReportManageGui implements Listener {

    private static final String LIST_TITLE = "§bLengbanlist §8| §c举报管理";
    private static final String DETAIL_TITLE = "§bLengbanlist §8| §c举报详情";
    private static final String DURATION_TITLE = "§bLengbanlist §8| §c封禁时长";
    private static final String CONFIRM_BAN_TITLE = "§bLengbanlist §8| §c确认封禁";
    private static final String CONFIRM_CLOSE_TITLE = "§bLengbanlist §8| §c确认关闭";
    private static final String WARN_REASON_TITLE = "§bLengbanlist §8| §e警告原因";
    private static final String REPORTER_TITLE = "§bLengbanlist §8| §c处罚举报人";
    private static final String REPORTER_DISABLE_TITLE = "§bLengbanlist §8| §c禁用举报时长";
    private static final String REPORTER_BAN_TITLE = "§bLengbanlist §8| §c封禁举报人时长";
    private static final String REPORTER_BAN_CONFIRM_TITLE = "§bLengbanlist §8| §c确认封禁举报人";
    private static final Set<String> TITLES = Set.of(
            LIST_TITLE, DETAIL_TITLE, DURATION_TITLE, CONFIRM_BAN_TITLE,
            CONFIRM_CLOSE_TITLE, WARN_REASON_TITLE, REPORTER_TITLE,
            REPORTER_DISABLE_TITLE, REPORTER_BAN_TITLE, REPORTER_BAN_CONFIRM_TITLE);

    private static final String VIEW_LIST = "report-manage";
    private static final Set<String> BAN_DURATIONS = Set.of("1d", "7d", "30d", "90d", "forever", "auto");
    private static final List<String> REPORT_DISABLE_DURATIONS = List.of("1h", "1d", "7d", "30d");
    private static final List<String> REPORTER_BAN_DURATIONS = List.of("1d", "7d", "30d", "90d", "forever");

    private static final String ACTION_DETAIL = "MANAGE_DETAIL";
    private static final String ACTION_ACCEPT = "MANAGE_ACCEPT";
    private static final String ACTION_CLOSE_CONFIRM = "MANAGE_CLOSE_CONFIRM";
    private static final String ACTION_CLOSE_EXECUTE = "MANAGE_CLOSE_EXECUTE";
    private static final String ACTION_BAN = "MANAGE_BAN";
    private static final String ACTION_BAN_CONFIRM = "MANAGE_BAN_CONFIRM";
    private static final String ACTION_BAN_EXECUTE = "MANAGE_BAN_EXECUTE";
    private static final String ACTION_WARN = "MANAGE_WARN";
    private static final String ACTION_WARN_REASON = "MANAGE_WARN_REASON";
    private static final String ACTION_WARN_CUSTOM = "MANAGE_WARN_CUSTOM";
    private static final String ACTION_REPORTER = "MANAGE_REPORTER";
    private static final String ACTION_REPORTER_DISABLE = "MANAGE_REPORTER_DISABLE";
    private static final String ACTION_REPORTER_DISABLE_EXECUTE = "MANAGE_REPORTER_DISABLE_EXECUTE";
    private static final String ACTION_REPORTER_BAN_DURATION = "MANAGE_REPORTER_BAN_DURATION";
    private static final String ACTION_REPORTER_BAN_CONFIRM = "MANAGE_REPORTER_BAN_CONFIRM";
    private static final String ACTION_REPORTER_BAN_EXECUTE = "MANAGE_REPORTER_BAN_EXECUTE";
    private static final String ACTION_REPORTER_ENABLE = "MANAGE_REPORTER_ENABLE";
    private static final String ACTION_TELEPORT = "MANAGE_TELEPORT";
    private static final String ACTION_REFRESH_LIST = "MANAGE_REFRESH_LIST";
    private static final String ACTION_BACK_LIST = "MANAGE_BACK_LIST";
    private static final String ACTION_PREV = "MANAGE_PREV";
    private static final String ACTION_NEXT = "MANAGE_NEXT";
    private static final String ACTION_CLOSE = "GUI_CLOSE";

    private final Lengbanlist plugin;
    private final GuiItemFactory kit;

    public ReportManageGui(Lengbanlist plugin) {
        this.plugin = plugin;
        this.kit = new GuiItemFactory(plugin);
    }

    public void openList(Player player) {
        if (!requireAdmin(player)) {
            return;
        }
        if (!plugin.isFeatureAvailable("chest-ui")) {
            plugin.sendFeatureDisabledMessage(player);
            return;
        }
        Inventory inventory = Bukkit.createInventory(null, 54, LIST_TITLE);
        renderList(inventory, player, 0);
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), VIEW_LIST);
    }

    public void openDetail(Player player, String reportId) {
        if (!requireAdmin(player)) {
            return;
        }
        ReportEntry report = plugin.getReportManager().getReport(reportId);
        if (report == null) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c未找到举报编号: " + reportId);
            openList(player);
            return;
        }
        Inventory inventory = Bukkit.createInventory(null, 54, DETAIL_TITLE);
        renderDetail(inventory, player, report);
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-detail:" + reportId);
    }

    private void renderList(Inventory inventory, Player player, int page) {
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        List<ReportEntry> reports = plugin.getReportManager().getPendingReports();
        int totalPages = Math.max(1, (reports.size() + GuiItemFactory.PAGE_SIZE - 1) / GuiItemFactory.PAGE_SIZE);
        int safePage = Math.max(0, Math.min(page, totalPages - 1));
        plugin.getGuiSessionStore().setPage(player.getUniqueId(), VIEW_LIST, safePage);

        int start = safePage * GuiItemFactory.PAGE_SIZE;
        for (int slot = 0; slot < GuiItemFactory.CONTENT_SLOTS.length; slot++) {
            int index = start + slot;
            if (index >= reports.size()) {
                break;
            }
            ReportEntry report = reports.get(index);
            List<String> lore = new ArrayList<>();
            lore.add("§7状态：" + GuiItemFactory.formatStatusText(report.getStatus()));
            lore.add("§7举报人：§f" + safe(report.getReporter()));
            lore.add("§7时间：§f" + TimeFormats.formatTimestamp(report.getTimestamp()));
            lore.add("§7原因：");
            for (String line : GuiItemFactory.wrapText(report.getReason(), 24)) {
                lore.add("§f  " + line);
            }
            lore.add("§a左键查看并处理");
            inventory.setItem(GuiItemFactory.CONTENT_SLOTS[slot], kit.createItem(Material.PAPER,
                    "§e#" + GuiItemFactory.shortenId(report.getId()) + " §f" + safe(report.getTarget()),
                    lore, ACTION_DETAIL, report.getId()));
        }

        if (reports.isEmpty()) {
            inventory.setItem(22, kit.createItem(Material.LIME_DYE, "§a暂无待处理举报",
                    List.of("§7有新举报时会出现在这里"), null, null));
        }
        if (safePage > 0) {
            inventory.setItem(GuiItemFactory.SLOT_PREV, kit.createItem(Material.ARROW, "§e上一页",
                    List.of("§7第 " + (safePage + 1) + " / " + totalPages + " 页"), ACTION_PREV, null));
        }
        inventory.setItem(GuiItemFactory.SLOT_BACK, kit.createItem(Material.COMPASS, "§b刷新列表",
                List.of("§7重新读取待处理举报"), ACTION_REFRESH_LIST, null));
        inventory.setItem(GuiItemFactory.SLOT_INFO, kit.createItem(Material.PAPER,
                "§b第 " + (safePage + 1) + " / " + totalPages + " 页",
                List.of("§7共 " + reports.size() + " 条待处理举报"), null, null));
        if (safePage + 1 < totalPages) {
            inventory.setItem(GuiItemFactory.SLOT_NEXT, kit.createItem(Material.ARROW, "§e下一页",
                    List.of("§7第 " + (safePage + 1) + " / " + totalPages + " 页"), ACTION_NEXT, null));
        }
        inventory.setItem(50, kit.createItem(Material.BARRIER, "§c关闭",
                List.of("§7关闭界面"), ACTION_CLOSE, null));
    }

    private void renderDetail(Inventory inventory, Player player, ReportEntry report) {
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        boolean finalized = ReportEntry.isFinalized(report.getStatus());
        boolean accepted = ReportEntry.STATUS_ACCEPTED.equals(report.getStatus());

        List<String> info = new ArrayList<>();
        info.add("§7状态：" + GuiItemFactory.formatStatusText(report.getStatus()));
        info.add("§7被举报人：§f" + safe(report.getTarget()));
        info.add("§7举报人：§f" + safe(report.getReporter()));
        info.add("§7时间：§f" + TimeFormats.formatTimestamp(report.getTimestamp()));
        info.add("§7原因：");
        for (String line : GuiItemFactory.wrapText(report.getReason(), 28)) {
            info.add("§f  " + line);
        }
        info.add("§8完整编号: " + report.getId());
        inventory.setItem(4, kit.createItem(Material.WRITTEN_BOOK,
                "§e举报 #" + GuiItemFactory.shortenId(report.getId()), info, null, null));

        if (finalized) {
            inventory.setItem(19, kit.createItem(Material.GRAY_DYE, "§7举报已结束",
                    List.of("§7不能再受理或关闭"), null, null));
        } else if (accepted) {
            inventory.setItem(19, kit.createItem(Material.GRAY_DYE, "§7已受理",
                    List.of("§7该举报正在处理中"), null, null));
        } else {
            inventory.setItem(19, kit.createItem(Material.LIME_DYE, "§a受理举报",
                    List.of("§7将状态改为「受理中」并通知举报人"), ACTION_ACCEPT, report.getId()));
        }

        if (finalized) {
            inventory.setItem(21, kit.createItem(Material.GRAY_DYE, "§7举报已结束",
                    List.of("§7不能再关闭"), null, null));
        } else {
            inventory.setItem(21, kit.createItem(Material.RED_DYE, "§c关闭举报",
                    List.of("§7关闭前需要再次确认"), ACTION_CLOSE_CONFIRM, report.getId()));
        }

        if (finalized) {
            inventory.setItem(23, kit.createItem(Material.GRAY_DYE, "§7举报已结束",
                    List.of("§7不能再封禁"), null, null));
        } else if (isIpTarget(report.getTarget())) {
            inventory.setItem(23, kit.createItem(Material.GRAY_DYE, "§7暂不支持 IP 举报封禁",
                    List.of("§7请使用 /lban add <IP> 手动封禁"), null, null));
        } else {
            inventory.setItem(23, kit.createItem(Material.IRON_AXE, "§c封禁并处理举报",
                    List.of("§7先选择封禁时长", "§7封禁后举报状态变为「已处理」"),
                    ACTION_BAN, report.getId()));
        }

        if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.warn", "warn")) {
            inventory.setItem(25, kit.createItem(Material.GRAY_DYE, "§7无权警告",
                    List.of("§7需要 lengbanlist.warn 权限"), null, null));
        } else {
            inventory.setItem(25, kit.createItem(Material.PAPER, "§e警告被举报人",
                    List.of("§7选择原因并记录一次警告"), ACTION_WARN, report.getId()));
        }

        ReportBanEntry reporterBan = plugin.getReportManager().getActiveReportBan(report.getReporter());
        List<String> reporterLore = new ArrayList<>();
        reporterLore.add("§7举报人：§f" + safe(report.getReporter()));
        reporterLore.add(reporterBan == null
                ? "§7可暂时禁用其举报功能或封禁"
                : "§c举报功能已禁用（剩余 " + TimeFormats.formatRemainingTime(reporterBan.endTime()) + "）");
        reporterLore.add("§e点击选择处罚方式");
        inventory.setItem(32, kit.createItem(Material.NAME_TAG, "§c处罚举报人",
                reporterLore, ACTION_REPORTER, report.getId()));

        Player target = Bukkit.getPlayer(report.getTarget());
        if (target != null && !target.getUniqueId().equals(player.getUniqueId())) {
            inventory.setItem(30, kit.createItem(Material.ENDER_PEARL, "§b传送到被举报人",
                    List.of("§7点击传送到 " + target.getName()), ACTION_TELEPORT, report.getId()));
        } else {
            inventory.setItem(30, kit.createItem(Material.GRAY_DYE, "§7被举报人不在线",
                    List.of("§7无法传送"), null, null));
        }

        inventory.setItem(45, kit.createItem(Material.ARROW, "§e返回举报列表",
                List.of("§7回到待处理列表"), ACTION_BACK_LIST, null));
        inventory.setItem(49, kit.createItem(Material.COMPASS, "§b刷新",
                List.of("§7重新读取该举报的状态"), ACTION_DETAIL, report.getId()));
        inventory.setItem(53, kit.createItem(Material.BARRIER, "§c关闭",
                List.of("§7关闭界面"), ACTION_CLOSE, null));
    }

    private void openDuration(Player player, String reportId) {
        if (!requireAdmin(player)) {
            return;
        }
        ReportEntry report = plugin.getReportManager().getReport(reportId);
        if (report == null) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c未找到举报编号: " + reportId);
            openList(player);
            return;
        }
        if (ReportEntry.isFinalized(report.getStatus())) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c该举报已处理，无法再次操作。");
            openList(player);
            return;
        }
        if (isIpTarget(report.getTarget())) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c暂不支持从举报界面封禁 IP，请使用 /lban add <IP>。");
            openDetail(player, reportId);
            return;
        }

        Inventory inventory = Bukkit.createInventory(null, 54, DURATION_TITLE);
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        inventory.setItem(10, durationItem(Material.CLOCK, "1 天", "1d", reportId));
        inventory.setItem(12, durationItem(Material.CLOCK, "7 天", "7d", reportId));
        inventory.setItem(14, durationItem(Material.CLOCK, "30 天", "30d", reportId));
        inventory.setItem(16, durationItem(Material.CLOCK, "90 天", "90d", reportId));
        inventory.setItem(28, durationItem(Material.BEDROCK, "永久", "forever", reportId));
        inventory.setItem(30, durationItem(Material.COMPARATOR, "自动（按处罚策略）", "auto", reportId));
        inventory.setItem(45, kit.createItem(Material.ARROW, "§e返回举报详情",
                List.of("§7不封禁，返回详情"), ACTION_DETAIL, reportId));
        inventory.setItem(53, kit.createItem(Material.BARRIER, "§c关闭",
                List.of("§7关闭界面"), ACTION_CLOSE, null));
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-ban:" + reportId);
    }

    private ItemStack durationItem(Material material, String label, String spec, String reportId) {
        return kit.createItem(material, "§e封禁 " + label,
                List.of("§7时长：§f" + label, "§7点击后进入确认界面"),
                ACTION_BAN_CONFIRM, reportId, spec);
    }

    private void openConfirmBan(Player player, String reportId, String durationSpec) {
        if (!requireAdmin(player)) {
            return;
        }
        if (durationSpec == null || !BAN_DURATIONS.contains(durationSpec)) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c无效的封禁时长。");
            return;
        }
        ReportEntry report = plugin.getReportManager().getReport(reportId);
        if (report == null) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c未找到举报编号: " + reportId);
            openList(player);
            return;
        }
        if (ReportEntry.isFinalized(report.getStatus())) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c该举报已处理，无法再次操作。");
            openList(player);
            return;
        }

        Inventory inventory = Bukkit.createInventory(null, 54, CONFIRM_BAN_TITLE);
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        inventory.setItem(20, kit.createItem(Material.LIME_WOOL, "§a确认封禁",
                List.of("§7被举报人：§f" + safe(report.getTarget()),
                        "§7时长：§f" + durationLabel(durationSpec),
                        "§c封禁后举报状态变为「已处理」"),
                ACTION_BAN_EXECUTE, reportId, durationSpec));
        inventory.setItem(24, kit.createItem(Material.RED_WOOL, "§c取消",
                List.of("§7返回举报详情"), ACTION_DETAIL, reportId));
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-ban-confirm:" + reportId);
    }

    private void openConfirmClose(Player player, String reportId) {
        if (!requireAdmin(player)) {
            return;
        }
        ReportEntry report = plugin.getReportManager().getReport(reportId);
        if (report == null) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c未找到举报编号: " + reportId);
            openList(player);
            return;
        }
        if (ReportEntry.isFinalized(report.getStatus())) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c该举报已处理，无法再次操作。");
            openList(player);
            return;
        }
        Inventory inventory = Bukkit.createInventory(null, 54, CONFIRM_CLOSE_TITLE);
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        inventory.setItem(20, kit.createItem(Material.LIME_WOOL, "§a确认关闭举报",
                List.of("§7举报人会收到关闭通知", "§c关闭后不能撤销"), ACTION_CLOSE_EXECUTE, reportId));
        inventory.setItem(24, kit.createItem(Material.RED_WOOL, "§c取消",
                List.of("§7返回举报详情"), ACTION_DETAIL, reportId));
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-close:" + reportId);
    }

    private void openWarnReason(Player player, String reportId) {
        if (!requireAdmin(player)) {
            return;
        }
        if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.warn", "warn")) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你没有权限警告玩家。");
            return;
        }
        ReportEntry report = plugin.getReportManager().getReport(reportId);
        if (report == null) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c未找到举报编号: " + reportId);
            openList(player);
            return;
        }

        Inventory inventory = Bukkit.createInventory(null, 54, WARN_REASON_TITLE);
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        List<String> reasons = presetReasons();
        int slot = 0;
        for (String reason : reasons) {
            if (slot >= GuiItemFactory.CONTENT_SLOTS.length) {
                plugin.getLogger().warning("preset-reasons 超过 " + GuiItemFactory.PAGE_SIZE
                        + " 个，警告 GUI 只显示前 " + GuiItemFactory.PAGE_SIZE + " 个");
                break;
            }
            inventory.setItem(GuiItemFactory.CONTENT_SLOTS[slot++], kit.createItem(Material.PAPER, "§e" + reason,
                    List.of("§7警告 " + report.getTarget() + " 的原因"),
                    ACTION_WARN_REASON, reportId, reason));
        }
        inventory.setItem(GuiItemFactory.SLOT_BACK, kit.createItem(Material.ARROW, "§e返回举报详情",
                List.of("§7不警告，返回详情"), ACTION_DETAIL, reportId));
        inventory.setItem(GuiItemFactory.SLOT_INFO, kit.createItem(Material.WRITABLE_BOOK, "§a自定义原因",
                List.of("§7在聊天栏输入警告原因"), ACTION_WARN_CUSTOM, reportId));
        inventory.setItem(50, kit.createItem(Material.BARRIER, "§c关闭",
                List.of("§7关闭界面"), ACTION_CLOSE, null));
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-warn:" + reportId);
    }

    private List<String> presetReasons() {
        List<String> reasons = new ArrayList<>();
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("preset-reasons");
        if (section == null) {
            return reasons;
        }
        for (String key : section.getKeys(false)) {
            String value = section.getString(key);
            if (value != null && !value.isBlank()) {
                reasons.add(value);
            }
        }
        return reasons;
    }

    private void openReporterMenu(Player player, String reportId) {
        if (!requireAdmin(player)) {
            return;
        }
        ReportEntry report = requireReport(player, reportId);
        if (report == null) {
            return;
        }
        String reporter = safe(report.getReporter());
        ReportBanEntry activeBan = plugin.getReportManager().getActiveReportBan(reporter);

        Inventory inventory = Bukkit.createInventory(null, 54, REPORTER_TITLE);
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        inventory.setItem(11, kit.createItem(Material.BARRIER, "§c暂时禁用举报功能",
                List.of("§7对象：§f" + reporter,
                        activeBan == null
                                ? "§7禁止其在指定时间内提交举报"
                                : "§c当前已禁用（剩余 " + TimeFormats.formatRemainingTime(activeBan.endTime()) + "）",
                        "§e点击选择禁用时长"),
                ACTION_REPORTER_DISABLE, reportId));
        inventory.setItem(15, kit.createItem(Material.IRON_AXE, "§c封禁举报人",
                List.of("§7对象：§f" + reporter,
                        "§7原因：§f滥用举报",
                        "§e点击选择封禁时长"),
                ACTION_REPORTER_BAN_DURATION, reportId));
        if (activeBan != null) {
            inventory.setItem(22, kit.createItem(Material.LIME_DYE, "§a解除举报禁用",
                    List.of("§7对象：§f" + reporter,
                            "§7解除后可以立即再次举报"),
                    ACTION_REPORTER_ENABLE, reportId));
        }
        inventory.setItem(45, kit.createItem(Material.ARROW, "§e返回举报详情",
                List.of("§7回到举报详情"), ACTION_DETAIL, reportId));
        inventory.setItem(53, kit.createItem(Material.BARRIER, "§c关闭",
                List.of("§7关闭界面"), ACTION_CLOSE, null));
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-reporter:" + reportId);
    }

    private void openReporterDisableDuration(Player player, String reportId) {
        if (!requireAdmin(player)) {
            return;
        }
        if (requireReport(player, reportId) == null) {
            return;
        }
        Inventory inventory = Bukkit.createInventory(null, 54, REPORTER_DISABLE_TITLE);
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        int[] slots = {10, 12, 14, 16};
        for (int i = 0; i < REPORT_DISABLE_DURATIONS.size() && i < slots.length; i++) {
            String spec = REPORT_DISABLE_DURATIONS.get(i);
            inventory.setItem(slots[i], reporterDurationItem(Material.CLOCK, durationLabel(spec), spec,
                    reportId, ACTION_REPORTER_DISABLE_EXECUTE));
        }
        inventory.setItem(45, kit.createItem(Material.ARROW, "§e返回处罚菜单",
                List.of("§7不修改举报禁用"), ACTION_REPORTER, reportId));
        inventory.setItem(53, kit.createItem(Material.BARRIER, "§c关闭",
                List.of("§7关闭界面"), ACTION_CLOSE, null));
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-reporter-disable:" + reportId);
    }

    private void openReporterBanDuration(Player player, String reportId) {
        if (!requireAdmin(player)) {
            return;
        }
        if (requireReport(player, reportId) == null) {
            return;
        }
        Inventory inventory = Bukkit.createInventory(null, 54, REPORTER_BAN_TITLE);
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        int[] slots = {10, 12, 14, 16, 28};
        for (int i = 0; i < REPORTER_BAN_DURATIONS.size() && i < slots.length; i++) {
            String spec = REPORTER_BAN_DURATIONS.get(i);
            Material material = "forever".equals(spec) ? Material.BEDROCK : Material.CLOCK;
            inventory.setItem(slots[i], reporterDurationItem(material, durationLabel(spec), spec,
                    reportId, ACTION_REPORTER_BAN_CONFIRM));
        }
        inventory.setItem(45, kit.createItem(Material.ARROW, "§e返回处罚菜单",
                List.of("§7不封禁举报人"), ACTION_REPORTER, reportId));
        inventory.setItem(53, kit.createItem(Material.BARRIER, "§c关闭",
                List.of("§7关闭界面"), ACTION_CLOSE, null));
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-reporter-ban:" + reportId);
    }

    private void openConfirmReporterBan(Player player, String reportId, String durationSpec) {
        if (!requireAdmin(player)) {
            return;
        }
        if (!REPORTER_BAN_DURATIONS.contains(durationSpec)) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c无效的封禁时长。");
            return;
        }
        ReportEntry report = requireReport(player, reportId);
        if (report == null) {
            return;
        }
        Inventory inventory = Bukkit.createInventory(null, 54, REPORTER_BAN_CONFIRM_TITLE);
        GuiItemFactory.fillEmptySlots(inventory, Material.GRAY_STAINED_GLASS_PANE, "§7 ");
        inventory.setItem(20, kit.createItem(Material.LIME_WOOL, "§a确认封禁举报人",
                List.of("§7举报人：§f" + safe(report.getReporter()),
                        "§7时长：§f" + durationLabel(durationSpec),
                        "§7原因：§f滥用举报",
                        "§c不会改变这条举报的状态"),
                ACTION_REPORTER_BAN_EXECUTE, reportId, durationSpec));
        inventory.setItem(24, kit.createItem(Material.RED_WOOL, "§c取消",
                List.of("§7返回处罚菜单"), ACTION_REPORTER, reportId));
        player.openInventory(inventory);
        plugin.getGuiSessionStore().setView(player.getUniqueId(), "report-reporter-ban-confirm:" + reportId);
    }

    private void executeReporterDisable(Player player, String reportId, String durationSpec) {
        if (!REPORT_DISABLE_DURATIONS.contains(durationSpec)) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c无效的禁用时长。");
            return;
        }
        ReportEntry report = requireReport(player, reportId);
        if (report == null) {
            return;
        }
        String reporter = report.getReporter();
        if (!plugin.getPunishmentGate().canPunish(player, reporter)) {
            MessageUtils.sendMessage(player, plugin.getModelManager().getCurrentModel().formatImmunityDenied(reporter));
            return;
        }
        long duration = TimeFormats.parseDurationToMillis(durationSpec);
        if (duration <= 0) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c无效的禁用时长。");
            return;
        }
        long endTime = TimeFormats.calculateEndTime(duration);
        if (plugin.getReportManager().disableReporting(reporter, player.getName(), endTime, "滥用举报")) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a已禁用举报人 " + reporter
                    + " 的举报功能（" + durationLabel(durationSpec) + "）。");
        } else {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c操作失败，请稍后再试。");
        }
        openReporterMenu(player, reportId);
    }

    private void executeReporterBan(Player player, String reportId, String durationSpec) {
        if (!REPORTER_BAN_DURATIONS.contains(durationSpec)) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c无效的封禁时长。");
            return;
        }
        if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.ban", "ban")) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c封禁功能已被禁用或你没有权限。");
            return;
        }
        ReportEntry report = requireReport(player, reportId);
        if (report == null) {
            return;
        }
        String reporter = report.getReporter();
        if (!plugin.getPunishmentGate().canPunish(player, reporter)) {
            MessageUtils.sendMessage(player, plugin.getModelManager().getCurrentModel().formatImmunityDenied(reporter));
            return;
        }
        long endTime;
        if ("forever".equals(durationSpec)) {
            endTime = Long.MAX_VALUE;
        } else {
            long duration = TimeFormats.parseDurationToMillis(durationSpec);
            if (duration <= 0) {
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c无效的封禁时长。");
                return;
            }
            endTime = TimeFormats.calculateEndTime(duration);
        }
        BanEntry entry = new BanEntry(reporter, player.getName(), endTime, "滥用举报", false);
        BanManager.BanMutationResult result = plugin.getBanManager().tryBanPlayer(entry, false);
        if (!result.isApplied()) {
            BanResultFeedback.sendFailure(player, result, reporter, false);
            return;
        }
        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a已封禁举报人 " + reporter
                + "（" + durationLabel(durationSpec) + "），原因：滥用举报。");
        openDetail(player, reportId);
    }

    private void executeReporterEnable(Player player, String reportId) {
        ReportEntry report = requireReport(player, reportId);
        if (report == null) {
            return;
        }
        if (plugin.getReportManager().enableReporting(report.getReporter(), player.getName())) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a已解除 " + report.getReporter() + " 的举报禁用。");
        } else {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e该举报人当前没有生效的举报禁用。");
        }
        openReporterMenu(player, reportId);
    }

    private ReportEntry requireReport(Player player, String reportId) {
        ReportEntry report = plugin.getReportManager().getReport(reportId);
        if (report == null) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c未找到举报编号: " + reportId);
            openList(player);
        }
        return report;
    }

    private ItemStack reporterDurationItem(Material material, String label, String spec,
                                           String reportId, String action) {
        return kit.createItem(material, "§e" + label,
                List.of("§7时长：§f" + label, "§7点击确认"), action, reportId, spec);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!TITLES.contains(event.getView().getTitle())) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        ItemStack item = event.getCurrentItem();
        String action = kit.getActionId(item);
        if (action == null) {
            return;
        }
        try {
            handleClick(player, action, kit.getActionData(item), kit.getExtraData(item), event.getView().getTopInventory());
        } catch (Exception e) {
            ErrorReporter.record(plugin, "举报管理 GUI 点击处理失败", e);
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c处理失败，请查看控制台。");
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (TITLES.contains(event.getView().getTitle())) {
            event.setCancelled(true);
        }
    }

    private void handleClick(Player player, String action, String data, String extra, Inventory inventory) {
        if (!requireAdmin(player)) {
            player.closeInventory();
            return;
        }
        switch (action) {
            case ACTION_DETAIL -> openDetail(player, data);
            case ACTION_ACCEPT -> {
                ReportManager manager = plugin.getReportManager();
                ReportManager.ActionResult result = manager.acceptReport(data, player.getName());
                manager.sendAcceptFeedback(player, result, data);
                openDetail(player, data);
            }
            case ACTION_CLOSE_CONFIRM -> openConfirmClose(player, data);
            case ACTION_CLOSE_EXECUTE -> {
                ReportManager manager = plugin.getReportManager();
                ReportManager.ActionResult result = manager.closeReport(data, player.getName());
                manager.sendCloseFeedback(player, result, data);
                openList(player);
            }
            case ACTION_BAN -> openDuration(player, data);
            case ACTION_BAN_CONFIRM -> openConfirmBan(player, data, extra);
            case ACTION_BAN_EXECUTE -> {
                if (!BAN_DURATIONS.contains(extra)) {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c无效的封禁时长。");
                    return;
                }
                player.closeInventory();
                player.performCommand("lban handle " + data + " " + extra);
                openList(player);
            }
            case ACTION_WARN -> openWarnReason(player, data);
            case ACTION_WARN_REASON -> {
                if (extra == null || extra.isBlank()) {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c警告原因不能为空。");
                    return;
                }
                ReportEntry report = plugin.getReportManager().getReport(data);
                if (report == null) {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c未找到举报编号: " + data);
                    openList(player);
                    return;
                }
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.warn", "warn")) {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你没有权限警告玩家。");
                    return;
                }
                if (!plugin.getPunishmentGate().canPunishIpTarget(
                        plugin.getPunishmentGate().getStaffPriority(player), report.getTarget())) {
                    MessageUtils.sendMessage(player, plugin.getModelManager().getCurrentModel().formatImmunityDenied(report.getTarget()));
                    return;
                }
                if (!plugin.getWarnManager().warnPlayer(report.getTarget(), player.getName(), extra)) {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c警告写入失败，请稍后再试。");
                    return;
                }
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a已警告玩家 " + report.getTarget() + "。");
                openDetail(player, data);
            }
            case ACTION_WARN_CUSTOM -> {
                ReportEntry report = plugin.getReportManager().getReport(data);
                if (report == null) {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c未找到举报编号: " + data);
                    openList(player);
                    return;
                }
                player.closeInventory();
                plugin.getChatWizardManager().startWarnTarget(player, report.getTarget(), data);
            }
            case ACTION_REPORTER -> openReporterMenu(player, data);
            case ACTION_REPORTER_DISABLE -> openReporterDisableDuration(player, data);
            case ACTION_REPORTER_DISABLE_EXECUTE -> executeReporterDisable(player, data, extra);
            case ACTION_REPORTER_BAN_DURATION -> openReporterBanDuration(player, data);
            case ACTION_REPORTER_BAN_CONFIRM -> openConfirmReporterBan(player, data, extra);
            case ACTION_REPORTER_BAN_EXECUTE -> executeReporterBan(player, data, extra);
            case ACTION_REPORTER_ENABLE -> executeReporterEnable(player, data);
            case ACTION_TELEPORT -> {
                ReportEntry report = plugin.getReportManager().getReport(data);
                Player target = report == null ? null : Bukkit.getPlayer(report.getTarget());
                if (target == null) {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c被举报人不在线。");
                    return;
                }
                player.closeInventory();
                player.teleport(target);
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a已传送到玩家 " + target.getName());
            }
            case ACTION_PREV -> {
                int page = plugin.getGuiSessionStore().getPage(player.getUniqueId(), VIEW_LIST);
                GuiItemFactory.playClickSound(player);
                renderList(inventory, player, page - 1);
            }
            case ACTION_NEXT -> {
                int page = plugin.getGuiSessionStore().getPage(player.getUniqueId(), VIEW_LIST);
                GuiItemFactory.playClickSound(player);
                renderList(inventory, player, page + 1);
            }
            case ACTION_REFRESH_LIST, ACTION_BACK_LIST -> openList(player);
            case ACTION_CLOSE -> player.closeInventory();
            default -> {
            }
        }
    }

    private boolean requireAdmin(Player player) {
        if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.admin", "admin")) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
            return false;
        }
        return true;
    }

    private boolean isIpTarget(String target) {
        return target != null && IpPatternMatcher.isValidIpOrCidrOrWildcard(target);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String durationLabel(String spec) {
        return switch (spec) {
            case "1h" -> "1 小时";
            case "1d" -> "1 天";
            case "7d" -> "7 天";
            case "30d" -> "30 天";
            case "90d" -> "90 天";
            case "forever" -> "永久";
            case "auto" -> "自动（按处罚策略）";
            default -> spec;
        };
    }
}
