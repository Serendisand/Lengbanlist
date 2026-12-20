package org.leng.extension.lua;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Java 值 ↔ Lua 值的翻译，以及脚本侧的参数取用约定。
 *
 * <p>暴露给脚本的 Bukkit 对象一律是<b>代理表</b>而不是 Java 对象本身：
 * 脚本拿到的是一张带字段与函数的 Lua 表，Java 引用关在闭包里。
 * 这样脚本无法顺着对象图摸到别的东西，也不会因为玩家下线而拿到悬空引用。
 */
final class LuaValueConverter {

    private LuaValueConverter() {
    }

    /**
     * 取倒数第 n 个参数。
     *
     * <p>方法既能写成 {@code player:teleport(...)} 也能写成 {@code player.teleport(...)}——
     * 冒号调用时 self 只是挤在最前面，从后往前数就两种写法通吃。脚本作者少写一个冒号
     * 是很常见的事，为此报错不值得。
     */
    static LuaValue arg(Varargs args, int fromEnd) {
        int index = args.narg() - fromEnd + 1;
        return index < 1 ? LuaValue.NIL : args.arg(index);
    }

    /**
     * 取倒数第 n 个参数并转成字符串，缺失时用 {@code fallback}。
     *
     * <p>不能用 {@code arg(...).tojstring()} 代替：Lua 的 {@code nil} 转字符串是字面量
     * {@code "nil"}，会把"没传这个参数"悄悄变成"传了一个叫 nil 的字符串"——
     * 查配置会查一个不存在的键，按前缀筛玩家会筛出空表，且全程无声。
     */
    static String optString(Varargs args, int fromEnd, String fallback) {
        LuaValue value = arg(args, fromEnd);
        return value.isnil() ? fallback : value.tojstring();
    }

    static LuaValue of(Object raw) {
        if (raw == null) {
            return LuaValue.NIL;
        }
        if (raw instanceof Boolean bool) {
            return LuaValue.valueOf(bool);
        }
        if (raw instanceof Integer number) {
            return LuaValue.valueOf(number);
        }
        if (raw instanceof Number number) {
            return LuaValue.valueOf(number.doubleValue());
        }
        // 列表与嵌套配置段要翻成表，不能落到 toString：那会把 {a, b} 变成字符串
        // "[a, b]" 交给脚本，脚本拿到的是个看着像表、其实是字符串的东西，全程无声。
        if (raw instanceof List<?> list) {
            LuaTable table = new LuaTable();
            int index = 1;
            for (Object element : list) {
                table.set(index++, of(element));
            }
            return table;
        }
        if (raw instanceof ConfigurationSection section) {
            LuaTable table = new LuaTable();
            for (String key : section.getKeys(false)) {
                table.set(key, of(section.get(key)));
            }
            return table;
        }
        if (raw instanceof Map<?, ?> map) {
            LuaTable table = new LuaTable();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                table.set(String.valueOf(entry.getKey()), of(entry.getValue()));
            }
            return table;
        }
        return LuaValue.valueOf(String.valueOf(raw));
    }

    /** 按名精确匹配，退而求其次按前缀匹配；同名玩家同时在线时取先命中的那个。 */
    static Player onlinePlayer(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        Player prefixHit = null;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getName().equalsIgnoreCase(name)) {
                return player;
            }
            if (prefixHit == null && player.getName().toLowerCase(Locale.ROOT)
                    .startsWith(name.toLowerCase(Locale.ROOT))) {
                prefixHit = player;
            }
        }
        return prefixHit;
    }

    static LuaValue playerProxy(Player player) {
        LuaTable table = new LuaTable();
        Location location = player.getLocation();
        table.set("name", LuaValue.valueOf(player.getName()));
        table.set("uuid", LuaValue.valueOf(player.getUniqueId().toString()));
        table.set("world", LuaValue.valueOf(player.getWorld().getName()));
        table.set("x", LuaValue.valueOf(location.getX()));
        table.set("y", LuaValue.valueOf(location.getY()));
        table.set("z", LuaValue.valueOf(location.getZ()));
        table.set("is_online", LuaValue.valueOf(player.isOnline()));

        table.set("has_permission", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return valueOf(player.hasPermission(LuaValueConverter.arg(args, 1).tojstring()));
            }
        });

        table.set("send", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                org.leng.util.MessageUtils.sendMessage(player, LuaValueConverter.arg(args, 1).tojstring());
                return NONE;
            }
        });

        table.set("teleport", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                World target = Bukkit.getWorld(optString(args, 1, ""));
                if (target == null) {
                    return FALSE;
                }
                return valueOf(player.teleport(new Location(target,
                        LuaValueConverter.arg(args, 4).todouble(), LuaValueConverter.arg(args, 3).todouble(), LuaValueConverter.arg(args, 2).todouble())));
            }
        });

        // 传到另一个玩家身边是最常见的需求，独立成一个函数：写坐标要自己拼 world/x/y/z，
        // 参数顺序错一位就把人送进虚空，而这在脚本里不报错、只表现为"传歪了"。
        table.set("teleport_to", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                LuaValue target = LuaValueConverter.arg(args, 1);
                if (!target.istable()) {
                    return FALSE;
                }
                World world = Bukkit.getWorld(target.get("world").tojstring());
                if (world == null) {
                    return FALSE;
                }
                return valueOf(player.teleport(new Location(world,
                        target.get("x").todouble(), target.get("y").todouble(), target.get("z").todouble())));
            }
        });

        table.set("give", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                Material material = Material.matchMaterial(optString(args, 2, ""));
                if (material == null || !material.isItem()) {
                    return FALSE;
                }
                // 数量夹在 1~64：Lua 传个 1e9 或负数都不该把背包/客户端撑爆
                int amount = Math.max(1, Math.min(64, LuaValueConverter.arg(args, 1).optint(1)));
                player.getInventory().addItem(new ItemStack(material, amount));
                return TRUE;
            }
        });
        return table;
    }

    static LuaValue senderProxy(CommandSender sender) {
        LuaTable table = new LuaTable();
        table.set("name", LuaValue.valueOf(sender.getName()));
        table.set("is_player", LuaValue.valueOf(sender instanceof Player));
        table.set("player", sender instanceof Player player ? playerProxy(player) : LuaValue.NIL);
        table.set("has_permission", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return valueOf(sender.hasPermission(LuaValueConverter.arg(args, 1).tojstring()));
            }
        });
        return table;
    }
}
