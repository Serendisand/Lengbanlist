package org.leng.gui;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.leng.Lengbanlist;
import org.leng.gui.GuiSessionStore;
import org.leng.integration.ModelManager;
import org.leng.object.BanEntry;
import org.leng.object.BanIpEntry;
import org.leng.object.FreezeEntry;
import org.leng.object.MuteEntry;
import org.leng.util.CommandTextUtils;
import org.leng.util.MessageUtils;
import org.leng.util.PermissionUtils;
import org.leng.util.TimeFormats;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.leng.service.IpAssociationManager.AltAccount;
import org.leng.models.Model;

public final class GuiCommands {

    private GuiCommands() {}

    public static final class Gui implements Listener {

        private static final String TITLE = "§bLengbanlist";
        private static final int GUI_PAGE_SIZE = 28;
        private static final int[] GUI_CONTENT_SLOTS = {
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34,
                37, 38, 39, 40, 41, 42, 43
        };

        private static final int SLOT_PREV = 45;
        private static final int SLOT_BACK = 48;
        private static final int SLOT_INFO = 49;
        private static final int SLOT_NEXT = 53;

        private static final String PREFIX_COMMAND = "/";
        private static final String ACTION_SPONSOR = "ACTION_SPONSOR";

        private final Lengbanlist plugin;

        public Gui(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        public void openChestUI(Player player) {
            Inventory chest = Bukkit.createInventory(null, 54, TITLE);
            player.openInventory(chest);
            GuiSessionStore gui = plugin.getGuiSessionStore();
            gui.setView(player.getUniqueId(), "menu");
            gui.setPage(player.getUniqueId(), "menu", 0);
            renderGuiMenu(player, chest);
        }

        private void renderGuiMenu(Player player, Inventory chest) {
            ItemStack glass = createGuiItem(Material.BLUE_STAINED_GLASS_PANE, "§7我只是个装饰物");
            for (int i = 0; i < 54; i++) {
                chest.setItem(i, glass);
            }

            put(chest, player, 10, "lengbanlist.ban", "ban",
                    createGuiItem(Material.REDSTONE_BLOCK, "§a添加封禁", "§7/lban add", "§7聊天栏向导：玩家/IP → 时间 → 原因"));
            put(chest, player, 12, "lengbanlist.banip", "ban-ip",
                    createGuiItem(Material.LAVA_BUCKET, "§c封禁IP", "§7/lban add <IP>", "§7聊天栏向导：IP → 时间 → 原因"));
            put(chest, player, 14, "lengbanlist.mute", "mute",
                    createGuiItem(Material.BARRIER, "§a禁言玩家", "§7/lban mute", "§7聊天栏向导：玩家 → 时间 → 原因"));
            put(chest, player, 16, "lengbanlist.warn", "warn",
                    createGuiItem(Material.PAPER, "§a警告玩家", "§7/lban warn", "§7聊天栏向导：玩家 → 原因"));

            put(chest, player, 19, "lengbanlist.unban", "unban",
                    createGuiItem(Material.EMERALD_BLOCK, "§a解除封禁", "§7/lban remove", "§7聊天栏向导：输入玩家名或 IP"));
            put(chest, player, 21, "lengbanlist.mute", "mute",
                    createGuiItem(Material.MILK_BUCKET, "§a解除禁言", "§7/lban unmute", "§7聊天栏向导：输入玩家名"));
            put(chest, player, 23, "lengbanlist.list", "ban",
                    createGuiItem(Material.RED_WOOL, "§c封禁列表", "VIEW_BANS", "§7查看封禁玩家/IP列表"));
            put(chest, player, 25, "lengbanlist.listmute", "mute",
                    createGuiItem(Material.GRAY_WOOL, "§c禁言列表", "VIEW_MUTES", "§7查看禁言玩家列表"));

            put(chest, player, 28, "lengbanlist.admin", "admin",
                    createGuiItem(Material.PAPER, "§e举报管理", "VIEW_REPORTS", "§7查看并处理待处理举报"));
            put(chest, player, 30, "lengbanlist.freeze", "freeze",
                    createGuiItem(Material.PACKED_ICE, "§b冻结列表", "VIEW_FREEZES", "§7查看当前被冻结的玩家"));
            put(chest, player, 32, "lengbanlist.freeze", "freeze",
                    createGuiItem(Material.BLUE_ICE, "§b冻结玩家", "§7/lban freeze", "§7聊天栏向导：玩家 → 理由"));
            put(chest, player, 34, "lengbanlist.freeze", "freeze",
                    createGuiItem(Material.ICE, "§b解除冻结", "§7/lban unfreeze", "§7聊天栏向导：输入玩家名或 all"));

            org.leng.api.VanishService vanish = plugin.getVanishService();
            if (vanish != null) {
                put(chest, player, 37, "lengbanlist.vanish", "vanish",
                        createGuiItem(Material.FEATHER, "§d隐身/现身 (" + (vanish.isVanished(player) ? "隐身中" : "可见") + ")",
                                "§7/lban vanish", "§7其他玩家完全看不见你（含手持物品与盔甲）"));
            }
            put(chest, player, 39, "lengbanlist.model", "model",
                    createGuiItem(Material.NAME_TAG, "§a切换模型 (" + ModelManager.getInstance().getCurrentModelName() + ")",
                            "§7/lban model", "§7当前模型: " + ModelManager.getInstance().getCurrentModelName()));
            put(chest, player, 41, "lengbanlist.list", "ban",
                    createGuiItem(Material.WRITABLE_BOOK, "§a查看封禁名单", "§7/lban list", "§7在聊天栏输出封禁名单"));
            chest.setItem(43, createGuiItem(Material.BOOK, "§a帮助信息", "§7/lban help", "§7显示帮助信息"));

            org.leng.api.BroadcastService broadcast = plugin.getBroadcastService();
            if (broadcast != null) {
                put(chest, player, 46, "lengbanlist.toggle", "broadcast",
                        createGuiItem(Material.LEVER, "§a切换自动广播 (" + (broadcast.isEnabled() ? "开启" : "关闭") + ")",
                                "§7/lban toggle", "§7开启或关闭自动广播"));
                put(chest, player, 48, "lengbanlist.broadcast", "broadcast",
                        createGuiItem(Material.NOTE_BLOCK, "§a广播封禁人数", "§7/lban a", "§7广播当前封禁人数"));
            }
            put(chest, player, 50, "lengbanlist.reload", "reload",
                    createGuiItem(Material.COMPARATOR, "§a重新加载配置", "§7/lban reload", "§7重新加载插件配置"));
            chest.setItem(52, createGuiItem(Material.GOLD_INGOT, "§6赞助作者", ACTION_SPONSOR,
                    "§7点击获取赞助链接：https://afdian.com/a/lengmc"));
        }

        private void put(Inventory chest, Player player, int slot, String permission, String feature, ItemStack item) {
            if (!PermissionUtils.hasPermissionAndFeature(plugin, player, permission, feature)) {
                return;
            }
            chest.setItem(slot, item);
        }

        private void renderGuiList(Player player, Inventory inventory, String view) {
            GuiSessionStore gui = plugin.getGuiSessionStore();
            int page = gui.getPage(player.getUniqueId(), view);

            ItemStack glass = createGuiItem(Material.GRAY_STAINED_GLASS_PANE, "§7 ");
            for (int i = 0; i < 54; i++) {
                inventory.setItem(i, glass);
            }

            int start = page * GUI_PAGE_SIZE;

            if ("bans".equals(view)) {
                List<Object> list = new ArrayList<>();
                list.addAll(plugin.getBanManager().getBanList());
                list.addAll(plugin.getBanManager().getBanIpList());
                java.util.Map<String, Long> banStarts = plugin.getDatabaseManager().getActiveStartTimes("bans");
                java.util.Map<String, Long> ipBanStarts = plugin.getDatabaseManager().getActiveStartTimes("ip_bans");
                for (int s = 0; s < GUI_CONTENT_SLOTS.length; s++) {
                    int index = start + s;
                    if (index >= list.size()) {
                        break;
                    }
                    Object entry = list.get(index);
                    if (entry instanceof BanEntry) {
                        BanEntry ban = (BanEntry) entry;
                        Long banStart = banStarts.get(ban.getTarget().toLowerCase(java.util.Locale.ROOT));
                        inventory.setItem(GUI_CONTENT_SLOTS[s], createGuiItem(Material.RED_WOOL,
                                "§c" + ban.getTarget(),
                                "§7处理人：" + ban.getStaff(),
                                "§7原因：" + ban.getReason(),
                                "§7封禁时长：§e" + TimeFormats.formatDurationBetween(banStart == null ? 0L : banStart, ban.getExpiresAtMillis()),
                                "§7解封时间：" + TimeFormats.formatTimestamp(ban.getExpiresAtMillis())));
                    } else if (entry instanceof BanIpEntry) {
                        BanIpEntry banIp = (BanIpEntry) entry;
                        Long ipStart = ipBanStarts.get(banIp.getIp().toLowerCase(java.util.Locale.ROOT));
                        inventory.setItem(GUI_CONTENT_SLOTS[s], createGuiItem(Material.BLACK_WOOL,
                                "§c" + banIp.getIp(),
                                "§7处理人：" + banIp.getStaff(),
                                "§7原因：" + banIp.getReason(),
                                "§7封禁时长：§e" + TimeFormats.formatDurationBetween(ipStart == null ? 0L : ipStart, banIp.getExpiresAtMillis()),
                                "§7解封时间：" + TimeFormats.formatTimestamp(banIp.getExpiresAtMillis())));
                    }
                }
            } else if ("mutes".equals(view)) {
                List<MuteEntry> list = plugin.getMuteManager().getMuteList();
                java.util.Map<String, Long> muteStarts = plugin.getDatabaseManager().getActiveStartTimes("mutes");
                for (int s = 0; s < GUI_CONTENT_SLOTS.length; s++) {
                    int index = start + s;
                    if (index >= list.size()) {
                        break;
                    }
                    MuteEntry mute = list.get(index);
                    Long muteStart = muteStarts.get(mute.getTarget().toLowerCase(java.util.Locale.ROOT));
                    inventory.setItem(GUI_CONTENT_SLOTS[s], createGuiItem(Material.GRAY_WOOL,
                            "§c" + mute.getTarget(),
                            "§7处理人：" + mute.getStaff(),
                            "§7原因：" + mute.getReason(),
                            "§7禁言时长：§e" + TimeFormats.formatDurationBetween(muteStart == null ? 0L : muteStart, mute.getExpiresAtMillis()),
                            "§7解禁时间：" + TimeFormats.formatTimestamp(mute.getExpiresAtMillis())));
                }
            } else if ("freezes".equals(view)) {
                List<FreezeEntry> list = new ArrayList<>(plugin.getFreezeManager().all());
                for (int s = 0; s < GUI_CONTENT_SLOTS.length; s++) {
                    int index = start + s;
                    if (index >= list.size()) {
                        break;
                    }
                    FreezeEntry freeze = list.get(index);
                    inventory.setItem(GUI_CONTENT_SLOTS[s], createGuiItem(Material.PACKED_ICE,
                            "§c" + freeze.player(),
                            "§7处理人：" + freeze.staff(),
                            "§7理由：" + freeze.reason(),
                            "§7冻结时间：" + TimeFormats.formatTimestamp(freeze.time())));
                }
            }

            int totalPages = guiTotalPages(view);
            inventory.setItem(SLOT_PREV, createGuiItem(Material.ARROW, "§e上一页", "PAGE_PREV", "§7第 " + (page + 1) + " / " + totalPages + " 页"));
            inventory.setItem(SLOT_BACK, createGuiItem(Material.BARRIER, "§c返回主菜单", "VIEW_MENU", "§7点击返回主菜单"));
            inventory.setItem(SLOT_INFO, createGuiItem(Material.PAPER, "§b" + (page + 1) + " / " + totalPages, "§7页码", "§7使用上一页/下一页按钮翻页"));
            inventory.setItem(SLOT_NEXT, createGuiItem(Material.ARROW, "§e下一页", "PAGE_NEXT", "§7第 " + (page + 1) + " / " + totalPages + " 页"));
        }

        private int guiTotalPages(String view) {
            int size;
            if ("bans".equals(view)) {
                size = plugin.getBanManager().getBanList().size() + plugin.getBanManager().getBanIpList().size();
            } else if ("mutes".equals(view)) {
                size = plugin.getMuteManager().getMuteList().size();
            } else if ("freezes".equals(view)) {
                size = plugin.getFreezeManager().count();
            } else {
                size = 0;
            }
            return Math.max(1, (size + GUI_PAGE_SIZE - 1) / GUI_PAGE_SIZE);
        }

        private ItemStack createGuiItem(Material material, String displayName, String... lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(displayName);
                List<String> loreList = new ArrayList<>();
                for (String line : lore) {
                    loreList.add(line);
                }
                meta.setLore(loreList);
                item.setItemMeta(meta);
            }
            return item;
        }

        @EventHandler
        public void onInventoryClick(InventoryClickEvent event) {
            if (!event.getView().getTitle().equals(TITLE)) {
                return;
            }
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player)) {
                return;
            }
            if (event.getClickedInventory() != event.getView().getTopInventory()) {
                return;
            }
            Player player = (Player) event.getWhoClicked();

            GuiSessionStore gui = plugin.getGuiSessionStore();
            String view = gui.getView(player.getUniqueId());
            if (view != null && view.startsWith("alts:")) {
                return;
            }

            if (!plugin.isFeatureSwitchOn("chest-ui")) {
                plugin.sendFeatureDisabledMessage(player);
                player.closeInventory();
                return;
            }

            ItemStack clickedItem = event.getCurrentItem();
            if (clickedItem == null || !clickedItem.hasItemMeta()) {
                return;
            }
            ItemMeta clickMeta = clickedItem.getItemMeta();
            if (clickMeta.getLore() == null || clickMeta.getLore().isEmpty()) {
                return;
            }

            String command = clickMeta.getLore().get(0).replace("§7", "");
            if (command.isEmpty()) {
                return;
            }

            switch (command) {
                case "VIEW_BANS":
                    if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.list", "ban")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                        return;
                    }
                    gui.setView(player.getUniqueId(), "bans");
                    gui.setPage(player.getUniqueId(), "bans", 0);
                    renderGuiList(player, event.getView().getTopInventory(), "bans");
                    return;
                case "VIEW_MUTES":
                    if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.listmute", "mute")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                        return;
                    }
                    gui.setView(player.getUniqueId(), "mutes");
                    gui.setPage(player.getUniqueId(), "mutes", 0);
                    renderGuiList(player, event.getView().getTopInventory(), "mutes");
                    return;
                case "VIEW_FREEZES":
                    if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.freeze", "freeze")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                        return;
                    }
                    gui.setView(player.getUniqueId(), "freezes");
                    gui.setPage(player.getUniqueId(), "freezes", 0);
                    renderGuiList(player, event.getView().getTopInventory(), "freezes");
                    return;
                case "VIEW_REPORTS":
                    if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.admin", "admin")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                        return;
                    }
                    player.closeInventory();
                    plugin.getReportManageGui().openList(player);
                    return;
                case "VIEW_MENU":
                    gui.setView(player.getUniqueId(), "menu");
                    gui.setPage(player.getUniqueId(), "menu", 0);
                    renderGuiMenu(player, event.getView().getTopInventory());
                    return;
                case "PAGE_PREV":
                    if (view == null) {
                        return;
                    }
                    int prevPage = gui.getPage(player.getUniqueId(), view) - 1;
                    if (prevPage < 0) {
                        return;
                    }
                    playClick(player);
                    gui.setPage(player.getUniqueId(), view, prevPage);
                    renderGuiList(player, event.getView().getTopInventory(), view);
                    return;
                case "PAGE_NEXT":
                    if (view == null) {
                        return;
                    }
                    int nextPage = gui.getPage(player.getUniqueId(), view) + 1;
                    if (nextPage >= guiTotalPages(view)) {
                        return;
                    }
                    playClick(player);
                    gui.setPage(player.getUniqueId(), view, nextPage);
                    renderGuiList(player, event.getView().getTopInventory(), view);
                    return;
                default:
                    handleMenuAction(player, command);
                    return;
            }
        }

        /** 点击被取消还不够：拖拽事件是另一条路径，不拦就能把物品塞进按钮槽位。 */
        @EventHandler
        public void onInventoryDrag(InventoryDragEvent event) {
            if (event.getView().getTitle().equals(TITLE)) {
                event.setCancelled(true);
            }
        }

        private void handleMenuAction(Player player, String command) {
            if (!command.startsWith(PREFIX_COMMAND)) {
                if (ACTION_SPONSOR.equals(command)) {
                    player.closeInventory();
                    player.spigot().sendMessage(
                            new net.md_5.bungee.api.chat.TextComponent(plugin.getMessagePrefix() + "§6赞助作者："),
                            CommandTextUtils.createUrlButton("§e【点击打开爱发电】", "https://afdian.com/a/lengmc")
                    );
                }
                return;
            }

            playClick(player);
            player.closeInventory();
            switch (command) {
                case "/lban add":
                    startWizard(player, "ban");
                    break;
                case "/lban add <IP>":
                    startWizard(player, "ipban");
                    break;
                case "/lban remove":
                    startWizard(player, "unban");
                    break;
                case "/lban mute":
                    startWizard(player, "mute");
                    break;
                case "/lban unmute":
                    startWizard(player, "unmute");
                    break;
                case "/lban warn":
                    startWizard(player, "warn");
                    break;
                case "/lban freeze":
                    startWizard(player, "freeze");
                    break;
                case "/lban unfreeze":
                    startWizard(player, "unfreeze");
                    break;
                case "/lban model":
                    if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.model", "model")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                        return;
                    }
                    ModelManager.getInstance().openModelSelectionUI(player);
                    break;
                default:
                    player.performCommand(command.substring(1));
                    break;
            }
        }

        private void playClick(Player player) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, 1.0f);
        }

        private void startWizard(Player player, String action) {
            plugin.getChatWizardManager().startWizard(player, action);
        }
    }

    public static final class Alts implements CommandExecutor, Listener {
        private static final int PAGE_SIZE = 28;
        private static final int[] CONTENT_SLOTS = {
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34,
                37, 38, 39, 40, 41, 42, 43
        };

        private final Lengbanlist plugin;

        public Alts(Lengbanlist plugin) {
            this.plugin = plugin;
            Bukkit.getPluginManager().registerEvents(this, plugin);
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("alts")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }
            if (!sender.hasPermission("lengbanlist.alts")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }
            if (args.length < 1 || args[0].isEmpty()) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l命令格式不对喵，正确格式：/alts <玩家名>");
                return true;
            }
            String target = args[0];
            if (org.leng.util.IpPatternMatcher.looksLikeIp(target)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c§l参数应为玩家名，不能是 IP：/alts <玩家名>");
                return true;
            }
            execute(sender, target);
            return true;
        }

        public void execute(CommandSender sender, String target) {
            List<AltAccount> list = plugin.getIpAssociationManager().getAlts(target);
            if (!(sender instanceof Player)) {
                Model model = plugin.getModelManager().getCurrentModel();
                if (list.isEmpty()) {
                    MessageUtils.sendMessage(sender, model.getNoAlts(target));
                } else {
                    MessageUtils.sendMessage(sender, model.getAltsResult(target, list.size()));
                    for (AltAccount alt : list) {
                        String status = alt.banned ? " §c[封禁中]" : (alt.currentIp ? " §a[当前同IP]" : " §7[历史IP]");
                        MessageUtils.sendMessage(sender, " §f" + alt.name + status);
                    }
                }
                return;
            }

            Player player = (Player) sender;
            GuiSessionStore gui = plugin.getGuiSessionStore();
            String view = "alts:" + target;
            Inventory inventory = Bukkit.createInventory(null, 54, "§bLengbanlist");
            renderPage(inventory, cappedList(list), view, 0);
            player.openInventory(inventory);
            gui.setView(player.getUniqueId(), view);
            gui.setPage(player.getUniqueId(), view, 0);
        }

        @EventHandler
        public void onInventoryClick(InventoryClickEvent event) {
            if (!event.getView().getTitle().equals("§bLengbanlist")) {
                return;
            }
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player)) {
                return;
            }
            if (event.getClickedInventory() != event.getView().getTopInventory()) {
                return;
            }
            Player player = (Player) event.getWhoClicked();
            GuiSessionStore gui = plugin.getGuiSessionStore();
            String view = gui.getView(player.getUniqueId());
            if (view == null || !view.startsWith("alts:")) {
                return;
            }
            handleClick(player, event.getSlot(), event.getView().getTopInventory(), view);
        }

        @EventHandler
        public void onInventoryDrag(InventoryDragEvent event) {
            if (event.getView().getTitle().equals("§bLengbanlist")) {
                event.setCancelled(true);
            }
        }

        public void handleClick(Player player, int slot, Inventory inventory, String view) {
            GuiSessionStore gui = plugin.getGuiSessionStore();
            if (slot == 45) {
                int page = gui.getPage(player.getUniqueId(), view);
                if (page > 0) {
                    gui.setPage(player.getUniqueId(), view, page - 1);
                    renderPage(inventory, cappedList(plugin.getIpAssociationManager().getAlts(targetOf(view))), view, page - 1);
                }
            } else if (slot == 53) {
                int page = gui.getPage(player.getUniqueId(), view);
                List<AltAccount> list = cappedList(plugin.getIpAssociationManager().getAlts(targetOf(view)));
                int totalPages = Math.max(1, (list.size() + PAGE_SIZE - 1) / PAGE_SIZE);
                if (page < totalPages - 1) {
                    gui.setPage(player.getUniqueId(), view, page + 1);
                    renderPage(inventory, list, view, page + 1);
                }
            } else if (slot == 48) {
                gui.setView(player.getUniqueId(), "menu");
                player.performCommand("lban open");
            }
        }

        private String targetOf(String view) {
            return view.startsWith("alts:") ? view.substring("alts:".length()) : "";
        }

        private List<AltAccount> cappedList(List<AltAccount> list) {
            int maxScan = Math.max(1, plugin.getConfig().getInt("alts.max-scan", 45));
            if (list.size() > maxScan) {
                return new ArrayList<>(list.subList(0, maxScan));
            }
            return list;
        }

        private void renderPage(Inventory inventory, List<AltAccount> list, String view, int page) {
            ItemStack glass = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
            ItemMeta glassMeta = glass.getItemMeta();
            glassMeta.setDisplayName("§7 ");
            glass.setItemMeta(glassMeta);
            for (int i = 0; i < 54; i++) {
                inventory.setItem(i, glass);
            }
            int totalPages = Math.max(1, (list.size() + PAGE_SIZE - 1) / PAGE_SIZE);
            int start = page * PAGE_SIZE;
            for (int s = 0; s < CONTENT_SLOTS.length; s++) {
                int index = start + s;
                if (index >= list.size()) {
                    break;
                }
                inventory.setItem(CONTENT_SLOTS[s], createAltItem(list.get(index)));
            }
            inventory.setItem(45, createControlItem(Material.ARROW, "§e上一页", "§7第 " + (page + 1) + " / " + totalPages + " 页"));
            inventory.setItem(49, createControlItem(Material.PAPER, "§b" + (page + 1) + " / " + totalPages, "§7共 " + list.size() + " 个账号"));
            inventory.setItem(53, createControlItem(Material.ARROW, "§e下一页", "§7第 " + (page + 1) + " / " + totalPages + " 页"));
            inventory.setItem(48, createControlItem(Material.BARRIER, "§c返回主菜单", "§7点击返回主菜单"));
        }

        private ItemStack createAltItem(AltAccount alt) {
            Material material = alt.banned ? Material.RED_WOOL : (alt.currentIp ? Material.GREEN_WOOL : Material.GRAY_WOOL);
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            meta.setDisplayName("§f" + alt.name);
            List<String> lore = new ArrayList<>();
            if (alt.banned) {
                lore.add("§c封禁中");
            } else if (alt.currentIp) {
                lore.add("§a当前同 IP");
            } else {
                lore.add("§7历史 IP");
            }
            meta.setLore(lore);
            item.setItemMeta(meta);
            return item;
        }

        private ItemStack createControlItem(Material material, String name, String lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            meta.setDisplayName(name);
            List<String> loreList = new ArrayList<>();
            loreList.add(lore);
            meta.setLore(loreList);
            item.setItemMeta(meta);
            return item;
        }
    }
}
