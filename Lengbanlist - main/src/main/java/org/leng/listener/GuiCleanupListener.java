package org.leng.listener;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.leng.Lengbanlist;

public class GuiCleanupListener implements Listener {
    private final Lengbanlist plugin;

    public GuiCleanupListener(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getGuiSessionStore().clearSession(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        String title = event.getView().getTitle();
        if (title.startsWith("§bLengbanlist") || title.equals(org.leng.integration.ModelManager.MODEL_UI_TITLE)) {
            plugin.getGuiSessionStore().clearSession(event.getPlayer().getUniqueId());
        }
    }
}
