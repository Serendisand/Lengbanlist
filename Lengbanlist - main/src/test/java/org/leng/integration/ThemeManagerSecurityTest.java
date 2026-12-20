package org.leng.integration;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.leng.Lengbanlist;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.file.Path;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class ThemeManagerSecurityTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    @Mock Lengbanlist plugin;
    @TempDir Path tempDir;

    private ThemeManager theme;

    @BeforeEach
    void setUp() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("web.background.bing-enabled", false);
        lenient().when(plugin.getConfig()).thenReturn(config);
        lenient().when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        lenient().when(plugin.getLogger()).thenReturn(Logger.getLogger("LengbanlistTest"));
        theme = new ThemeManager(plugin);
    }

    @Test
    void rejectsNonHttpBackgroundUrls() {
        assertFalse(theme.setBackgroundUrl("javascript:alert(1)"));
        assertFalse(theme.setBackgroundUrl("data:image/svg+xml,<svg/>"));
        assertFalse(theme.setBackgroundUrl("//evil.example/x.png"));
        assertFalse(theme.setBackgroundUrl("https://example.com/a.jpg'), url('https://evil/x"));
        assertEquals("default", theme.getBackgroundType());
        assertEquals("", theme.getBackgroundUrl());
    }

    @Test
    void acceptsHttpBackgroundUrls() {
        assertTrue(theme.setBackgroundUrl("https://example.com/a.jpg"));
        assertEquals("url", theme.getBackgroundType());
        assertEquals("https://example.com/a.jpg", theme.getBackgroundUrl());
        assertTrue(theme.setBackgroundUrl(""));
        assertEquals("default", theme.getBackgroundType());
    }

    @Test
    void uploadMustBeRealImage() {
        assertThrows(IOException.class,
                () -> theme.saveBackgroundUpload("<html>x</html>".getBytes(), "evil.png"));
        assertThrows(IOException.class,
                () -> theme.saveBackgroundUpload(new byte[]{1, 2, 3, 4}, "evil.png"));
    }

    @Test
    void uploadUsesContentDetectedExtension() throws IOException {
        String saved = theme.saveBackgroundUpload(PNG, "photo.jpg");
        assertTrue(saved.endsWith(".png"), "扩展名应以文件头探测结果为准，实际: " + saved);
    }
}
