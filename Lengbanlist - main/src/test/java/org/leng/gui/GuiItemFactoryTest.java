package org.leng.gui;

import org.junit.jupiter.api.Test;
import org.leng.object.ReportEntry;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuiItemFactoryTest {

    @Test
    void shortIdKeepsFirstEightCharacters() {
        assertEquals("12345678", GuiItemFactory.shortenId("12345678-aaaa-bbbb"));
        assertEquals("abc", GuiItemFactory.shortenId("abc"));
        assertEquals("?", GuiItemFactory.shortenId(null));
    }

    @Test
    void statusTextAddsColours() {
        assertTrue(GuiItemFactory.formatStatusText(ReportEntry.STATUS_PENDING).startsWith("§e"));
        assertTrue(GuiItemFactory.formatStatusText(ReportEntry.STATUS_ACCEPTED).startsWith("§b"));
        assertTrue(GuiItemFactory.formatStatusText(ReportEntry.STATUS_CLOSED).startsWith("§7"));
        assertTrue(GuiItemFactory.formatStatusText(null).contains(ReportEntry.STATUS_PENDING));
    }

    @Test
    void wrapsLongTextByWidth() {
        assertEquals(List.of("abcd", "efgh", "ij"), GuiItemFactory.wrapText("abcdefghij", 4));
    }

    @Test
    void wrapStripsColourCodesAndNewlines() {
        assertEquals(List.of("你好 世界"), GuiItemFactory.wrapText("§c你好\n世界", 10));
    }

    @Test
    void wrapEmptyTextReturnsOneLine() {
        assertEquals(List.of(""), GuiItemFactory.wrapText(null, 10));
    }
}
