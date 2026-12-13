package org.leng.util;

import org.bukkit.entity.Player;
import org.leng.Lengbanlist;

/** 权限与功能开关的组合判断。 */
public final class PermissionUtils {

    private PermissionUtils() {
    }

    /** 玩家是否同时具备权限且对应功能处于可用状态。 */
    public static boolean hasPermissionAndFeature(Lengbanlist plugin, Player player,
                                                  String permission, String feature) {
        if (plugin == null || player == null) {
            return false;
        }
        if (feature != null && !plugin.isFeatureAvailable(feature)) {
            return false;
        }
        return permission == null || player.hasPermission(permission);
    }
}
