package org.leng.listener;

import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.leng.Lengbanlist;
import org.leng.integration.ModelManager;
import org.leng.util.MessageUtils;

import java.util.List;
import java.util.Locale;

public class ModelChoiceListener implements Listener {

    private static final String PICK_PREFIX = "MODEL_PICK:";
    private static final String PAGE_PREV = "MODEL_PAGE_PREV";
    private static final String PAGE_NEXT = "MODEL_PAGE_NEXT";

    private final Lengbanlist plugin;

    public ModelChoiceListener(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!event.getView().getTitle().equals(ModelManager.MODEL_UI_TITLE)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getWhoClicked();

        ItemStack clickedItem = event.getCurrentItem();
        if (clickedItem == null || clickedItem.getType().isAir()) {
            return;
        }
        ItemMeta meta = clickedItem.getItemMeta();
        if (meta == null) {
            return;
        }
        List<String> lore = meta.getLore();
        if (lore == null || lore.isEmpty()) {
            return;
        }

        String action = lore.get(0).replace("§7", "");

        if (action.startsWith(PICK_PREFIX)) {
            pickModel(player, action.substring(PICK_PREFIX.length()));
            return;
        }

        int page = plugin.getGuiSessionStore().getPage(player.getUniqueId(), ModelManager.MODEL_VIEW);
        if (PAGE_PREV.equals(action)) {
            ModelManager.getInstance().openModelSelectionUI(player, page - 1);
        } else if (PAGE_NEXT.equals(action)) {
            ModelManager.getInstance().openModelSelectionUI(player, page + 1);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTitle().equals(ModelManager.MODEL_UI_TITLE)) {
            event.setCancelled(true);
        }
    }

    private void pickModel(Player player, String modelName) {
        if (!plugin.isFeatureSwitchOn("model")) {
            plugin.sendFeatureDisabledMessage(player);
            return;
        }
        if (!player.hasPermission("lengbanlist.model")) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不是你的工作喵！");
            return;
        }
        if (!ModelManager.getInstance().getModels().containsKey(modelName.toLowerCase(Locale.ROOT))) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不认识这个模型喵。");
            return;
        }
        ModelManager.getInstance().switchModel(modelName);
        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a已切换到模型: " + modelName);
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.0f);
        player.closeInventory();
    }
}
