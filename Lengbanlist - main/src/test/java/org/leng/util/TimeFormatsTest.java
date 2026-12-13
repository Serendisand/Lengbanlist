package org.leng.util;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class TimeFormatsTest {

    @Test
    void unitConversions_areExact() {
        assertEquals(1000L, TimeFormats.secondsToMillis(1));
        assertEquals(60_000L, TimeFormats.minutesToMillis(1));
        assertEquals(3_600_000L, TimeFormats.hoursToMillis(1));
        assertEquals(86_400_000L, TimeFormats.daysToMillis(1));
        assertEquals(7L * 86_400_000L, TimeFormats.weeksToMillis(1));
        assertEquals(30L * 86_400_000L, TimeFormats.monthsToMillis(1));
        assertEquals(365L * 86_400_000L, TimeFormats.yearsToMillis(1));
    }

    @Test
    void parseDuration_acceptsAllUnits() {
        assertEquals(5_000L, TimeFormats.parseDurationToMillis("5s"));
        assertEquals(5 * 60_000L, TimeFormats.parseDurationToMillis("5m"));
        assertEquals(5 * 3_600_000L, TimeFormats.parseDurationToMillis("5h"));
        assertEquals(5L * 86_400_000L, TimeFormats.parseDurationToMillis("5d"));
        assertEquals(5L * 7 * 86_400_000L, TimeFormats.parseDurationToMillis("5w"));
        assertEquals(5L * 30 * 86_400_000L, TimeFormats.parseDurationToMillis("5M"));
        assertEquals(5L * 365 * 86_400_000L, TimeFormats.parseDurationToMillis("5y"));
    }

    @Test
    void parseDuration_acceptsCaseInsensitiveUnits() {
        assertEquals(5_000L, TimeFormats.parseDurationToMillis("5S"));
        assertEquals(5 * 3_600_000L, TimeFormats.parseDurationToMillis("5H"));
        assertEquals(5L * 86_400_000L, TimeFormats.parseDurationToMillis("5D"));
    }

    @Test
    void parseDuration_acceptsForeverKeywords() {
        assertEquals(Long.MAX_VALUE, TimeFormats.parseDurationToMillis("forever"));
        assertEquals(Long.MAX_VALUE, TimeFormats.parseDurationToMillis("perm"));
        assertEquals(Long.MAX_VALUE, TimeFormats.parseDurationToMillis("permanent"));
        assertEquals(Long.MAX_VALUE, TimeFormats.parseDurationToMillis("FOREVER"));
    }

    @Test
    void parseDuration_returnsNegativeForInvalid() {
        assertEquals(-1L, TimeFormats.parseDurationToMillis(null));
        assertEquals(-1L, TimeFormats.parseDurationToMillis(""));
        assertEquals(-1L, TimeFormats.parseDurationToMillis("abc"));
        assertEquals(-1L, TimeFormats.parseDurationToMillis("5")); 
        assertEquals(-1L, TimeFormats.parseDurationToMillis("5x")); 

        assertEquals(-432000000L, TimeFormats.parseDurationToMillis("-5d"));
    }

    @Test
    void isValidTimeFormat_acceptsValidFormats() {
        assertTrue(TimeFormats.isValidTimeFormat("30s"));
        assertTrue(TimeFormats.isValidTimeFormat("5m"));
        assertTrue(TimeFormats.isValidTimeFormat("7d"));
        assertTrue(TimeFormats.isValidTimeFormat("forever"));
        assertTrue(TimeFormats.isValidTimeFormat("auto"));
    }

    @Test
    void isValidTimeFormat_rejectsInvalid() {
        assertFalse(TimeFormats.isValidTimeFormat(null));
        assertFalse(TimeFormats.isValidTimeFormat(""));
        assertFalse(TimeFormats.isValidTimeFormat("5"));
        assertFalse(TimeFormats.isValidTimeFormat("5x"));
        assertFalse(TimeFormats.isValidTimeFormat("abc"));
        assertFalse(TimeFormats.isValidTimeFormat("-5d"));
    }

    @Test
    void calculateEndTime_handlesMaxValue() {
        assertEquals(Long.MAX_VALUE, TimeFormats.calculateEndTime(Long.MAX_VALUE));
    }

    @Test
    void calculateEndTime_handlesZeroOrNegative() {
        long now = TimeFormats.currentTime();
        assertTrue(TimeFormats.calculateEndTime(0) >= now - 100); 
        assertTrue(TimeFormats.calculateEndTime(-100) >= now - 200);
    }

    @Test
    void calculateEndTime_addsDuration() {
        long before = TimeFormats.currentTime();
        long end = TimeFormats.calculateEndTime(TimeUnit.HOURS.toMillis(1));
        long after = TimeFormats.currentTime();

        assertTrue(end >= before + TimeUnit.HOURS.toMillis(1) - 100);
        assertTrue(end <= after + TimeUnit.HOURS.toMillis(1) + 100);
    }

    @Test
    void calculateEndTime_saturatesOnOverflow() {
        long overflow = Long.MAX_VALUE - 1000L;
        assertEquals(Long.MAX_VALUE, TimeFormats.calculateEndTime(overflow));
    }

    @Test
    void formatDuration_formatsEachUnit() {
        assertEquals("永久", TimeFormats.formatDuration(Long.MAX_VALUE));
        assertEquals("0秒", TimeFormats.formatDuration(0));
        assertEquals("0秒", TimeFormats.formatDuration(-100));
        assertEquals("30秒", TimeFormats.formatDuration(30_000L));
        assertEquals("5分钟", TimeFormats.formatDuration(5 * 60_000L));
        assertEquals("3小时", TimeFormats.formatDuration(3 * 3_600_000L));
        assertEquals("2天", TimeFormats.formatDuration(2L * 86_400_000L));
        assertEquals("2周", TimeFormats.formatDuration(14L * 86_400_000L));
        assertEquals("3个月", TimeFormats.formatDuration(90L * 86_400_000L));
        assertEquals("2年", TimeFormats.formatDuration(2L * 365 * 86_400_000L));
    }

    @Test
    void formatDuration_doesNotDropBelowOneUnitAtBoundaries() {
        // 28~29 天曾因“周数满 4”落到 0 个月；360~364 天曾因“月数满 12”落到 0 年。
        assertEquals("4周", TimeFormats.formatDuration(TimeFormats.daysToMillis(28)));
        assertEquals("4周", TimeFormats.formatDuration(TimeFormats.daysToMillis(29)));
        assertEquals("12个月", TimeFormats.formatDuration(TimeFormats.daysToMillis(360)));
        assertEquals("12个月", TimeFormats.formatDuration(TimeFormats.daysToMillis(364)));
        assertEquals("1年", TimeFormats.formatDuration(TimeFormats.daysToMillis(365)));
        assertEquals("4 weeks", TimeFormats.formatDuration(TimeFormats.daysToMillis(28), true));
        assertEquals("12 months", TimeFormats.formatDuration(TimeFormats.daysToMillis(364), true));
    }

    @Test
    void formatDuration_englishSingularAndPlural() {
        assertEquals("0 seconds", TimeFormats.formatDuration(0, true));
        assertEquals("1 second", TimeFormats.formatDuration(1_000L, true));
        assertEquals("30 seconds", TimeFormats.formatDuration(30_000L, true));
        assertEquals("1 minute", TimeFormats.formatDuration(60_000L, true));
        assertEquals("5 minutes", TimeFormats.formatDuration(5 * 60_000L, true));
        assertEquals("1 hour", TimeFormats.formatDuration(3_600_000L, true));
        assertEquals("3 hours", TimeFormats.formatDuration(3 * 3_600_000L, true));
        assertEquals("1 day", TimeFormats.formatDuration(86_400_000L, true));
        assertEquals("2 days", TimeFormats.formatDuration(2L * 86_400_000L, true));
        assertEquals("1 week", TimeFormats.formatDuration(7L * 86_400_000L, true));
        assertEquals("2 weeks", TimeFormats.formatDuration(14L * 86_400_000L, true));
        assertEquals("1 month", TimeFormats.formatDuration(30L * 86_400_000L, true));
        assertEquals("3 months", TimeFormats.formatDuration(90L * 86_400_000L, true));
        assertEquals("1 year", TimeFormats.formatDuration(365L * 86_400_000L, true));
        assertEquals("2 years", TimeFormats.formatDuration(2L * 365 * 86_400_000L, true));
        assertEquals("permanently", TimeFormats.formatDuration(Long.MAX_VALUE, true));
    }

    @Test
    void getRemainingTime_handlesEdgeCases() {
        assertEquals("永久", TimeFormats.formatRemainingTime(Long.MAX_VALUE));
        long past = System.currentTimeMillis() - 1000;
        assertEquals("已过期", TimeFormats.formatRemainingTime(past));
    }

    @Test
    void ceilToSecond_roundsUpOnlyWhenNeeded() {
        assertEquals(60_000L, TimeFormats.ceilToSecond(60_000L));
        assertEquals(60_000L, TimeFormats.ceilToSecond(59_001L));
        assertEquals(60_000L, TimeFormats.ceilToSecond(59_999L));
        assertEquals(1_000L, TimeFormats.ceilToSecond(1L));
        assertEquals(0L, TimeFormats.ceilToSecond(0L));
        assertEquals(-5L, TimeFormats.ceilToSecond(-5L));
        assertEquals(Long.MAX_VALUE, TimeFormats.ceilToSecond(Long.MAX_VALUE));
    }

    @Test
    void formatDuration_keepsIssuedUnitAfterCeilToSecond() {
        assertEquals("1分钟", TimeFormats.formatDuration(TimeFormats.ceilToSecond(TimeFormats.minutesToMillis(1) - 7)));
        assertEquals("1天", TimeFormats.formatDuration(TimeFormats.ceilToSecond(TimeFormats.daysToMillis(1) - 7)));
        assertEquals("1周", TimeFormats.formatDuration(TimeFormats.ceilToSecond(TimeFormats.weeksToMillis(1) - 7)));
        assertEquals("1年", TimeFormats.formatDuration(TimeFormats.ceilToSecond(TimeFormats.yearsToMillis(1) - 7)));
    }
}
