package org.leng.command;

import org.leng.Lengbanlist;

import java.util.Arrays;
import java.util.Locale;

/** 命令参数的统一解析：静默标记与预设理由。 */
final class CommandArguments {

    private CommandArguments() {
    }

    record Args(boolean silent, String[] values) {
    }

    static Args parseSilent(String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("-s")) {
            return new Args(true, Arrays.copyOfRange(args, 1, args.length));
        }
        return new Args(false, args);
    }

    static String presetReason(Lengbanlist plugin, String input) {
        if (input == null || !plugin.getConfig().isConfigurationSection("preset-reasons")) {
            return input;
        }
        String value = plugin.getConfig().getString("preset-reasons." + input.toLowerCase(Locale.ROOT));
        return value != null ? value : input;
    }
}
