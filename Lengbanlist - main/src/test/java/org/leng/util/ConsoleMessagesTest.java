package org.leng.util;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleMessagesTest {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)}");

    private static final List<String> MODEL_KEYS = List.of(
            // 启动横幅与收尾
            "ready", "loading", "tip", "placeholder-hook", "auto-update", "shutdown", "farewell",
            // 启动期提示与诊断。这些原先硬编码在 ConsoleMessages 枚举里、且被直接以
            // ConsoleMessages.X.text() 调用，绕过了模型覆写路径，所以在语言文件里找不到。
            // 列进来是为了让"枚举与语言文件必须一致"这条约束把它们一起管住。
            "eula-required", "eula-hint", "db-init-failed", "model-detected",
            "model-detect-save-failed", "preset-base", "preset-builtin",
            "storage-migrated", "storage-migrate-failed");

    private static Set<String> placeholders(String template) {
        Set<String> found = new TreeSet<>();
        Matcher matcher = PLACEHOLDER.matcher(template);
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        return found;
    }

    private static YamlConfiguration resource(String path) {
        try (InputStream in = ConsoleMessagesTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path + " 不在测试类路径上");
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new AssertionError("读取 " + path + " 失败: " + e.getMessage(), e);
        }
    }

    @Test
    void everyEntryHasBothLanguages() {
        for (ConsoleMessages entry : ConsoleMessages.values()) {
            assertFalse(entry.chinese().isEmpty(), entry.name() + " 缺中文");
            assertFalse(entry.english().isEmpty(), entry.name() + " 缺英文");
            assertFalse(entry.chinese().equals(entry.english()), entry.name() + " 的中英文是同一串，八成漏翻了");
        }
    }

    @Test
    void bothLanguagesUseTheSamePlaceholders() {
        for (ConsoleMessages entry : ConsoleMessages.values()) {
            assertEquals(placeholders(entry.chinese()), placeholders(entry.english()),
                    entry.name() + " 两种语言的占位符不一致");
        }
    }

    @Test
    void placeholdersAreFilled() {
        assertEquals("模型 Default", ConsoleMessages.fill("模型 {model}", "model", "Default"));
        assertEquals("版本 2.1.2 | 模型 Default",
                ConsoleMessages.fill("版本 {version} | 模型 {model}", "version", "2.1.2", "model", "Default"));
        assertEquals("原样 {unknown}", ConsoleMessages.fill("原样 {unknown}", "model", "Default"));
        assertEquals("空值", ConsoleMessages.fill("空值{tail}", "tail", null));
        assertEquals("", ConsoleMessages.fill(null));
    }

    @Test
    void lookupIsCaseInsensitiveAndTolerantOfDashes() {
        assertEquals(ConsoleMessages.LOADING, ConsoleMessages.of("loading"));
        assertEquals(ConsoleMessages.PLACEHOLDER_HOOK, ConsoleMessages.of("placeholder-hook"));
        assertEquals(ConsoleMessages.AUTO_UPDATE, ConsoleMessages.of("AUTO_UPDATE"));
        assertNull(ConsoleMessages.of("nope"));
        assertNull(ConsoleMessages.of(null));
        assertEquals("", ConsoleMessages.builtIn("nope"));
    }

    @Test
    void modelFilesOnlyUseKnownConsoleKeys() {
        for (String path : new String[]{"/models/_base.yml", "/models/english.yml"}) {
            ConfigurationSection console = resource(path).getConfigurationSection("console");
            assertNotNull(console, path + " 缺少 console 段");
            for (String key : console.getKeys(false)) {
                assertNotNull(ConsoleMessages.of(key), path + " 里的 console." + key + " 在内置表里没有对应项");
                assertFalse(console.getString(key, "").isEmpty(), path + " 的 console." + key + " 是空的");
            }
            assertTrue(console.getKeys(false).containsAll(MODEL_KEYS),
                    path + " 缺少这些控制台键: " + MODEL_KEYS);
        }
    }

    @Test
    void modelFilesMatchTheBuiltInDefaults() {
        for (String path : new String[]{"/models/_base.yml", "/models/english.yml"}) {
            ConfigurationSection console = resource(path).getConfigurationSection("console");
            boolean chinese = path.contains("_base");
            for (String key : MODEL_KEYS) {
                ConsoleMessages entry = ConsoleMessages.of(key);
                assertEquals(chinese ? entry.chinese() : entry.english(), console.getString(key),
                        "console." + key + " 与 ConsoleMessages 里的默认值不一致；改文案要两处一起改（" + path + "）");
            }
        }
    }
}
