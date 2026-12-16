package org.leng.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.leng.Lengbanlist;
import org.leng.object.BanIpEntry;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.leng.object.BanEntry;
import org.leng.storage.DatabaseManager;

import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class BanManagerTest {

    private static final String TEST_UUID = "00000000-0000-0000-0000-000000000001";

    @Mock Lengbanlist plugin;
    @Mock DatabaseManager db;
    BanManager manager;

    @BeforeEach
    void setUp() {
        when(plugin.getDatabaseManager()).thenReturn(db);
        org.mockito.Mockito.lenient().when(plugin.getLogger())
                .thenReturn(java.util.logging.Logger.getLogger("BanManagerTest"));
        manager = new BanManager(plugin);
    }

    @Test
    void isValidIp_validIpv4_returnsTrue() {
        assertTrue(manager.isValidIp("192.168.1.1"));
        assertTrue(manager.isValidIp("8.8.8.8"));
        assertTrue(manager.isValidIp("255.255.255.255"));
    }

    @Test
    void isValidIp_outOfRangeOctet_returnsFalse() {
        assertFalse(manager.isValidIp("256.0.0.1"));
        assertFalse(manager.isValidIp("1.2.3.999"));
    }

    @Test
    void isValidIp_wrongSegmentCount_returnsFalse() {
        assertFalse(manager.isValidIp("1.2.3"));
        assertFalse(manager.isValidIp("1.2.3.4.5"));
    }

    @Test
    void isValidIp_nonNumericSegment_returnsFalse() {
        assertFalse(manager.isValidIp("1.2.3.x"));
    }

    @Test
    void isValidIp_nullOrEmpty_returnsFalse() {
        assertFalse(manager.isValidIp(null));
        assertFalse(manager.isValidIp(""));
    }

    @Test
    void isValidIp_ipv6_returnsTrue() {
        assertTrue(manager.isValidIp("::1"));
        assertTrue(manager.isValidIp("2001:db8::1"));
        assertFalse(manager.isValidIp("abc:def"));
    }

    @Test
    void mapWriteResult_appliedReturnsApplied() {

        when(db.replaceActiveBan(org.mockito.ArgumentMatchers.any()))
                .thenReturn(DatabaseManager.WriteResult.APPLIED);

        org.mockito.Mockito.lenient()
                .when(plugin.getModelManager()).thenReturn(null);

        when(db.replaceActiveBan(org.mockito.ArgumentMatchers.any()))
                .thenReturn(DatabaseManager.WriteResult.NO_CHANGE);
        org.leng.object.BanEntry entry = new org.leng.object.BanEntry(
                "test", "staff", Long.MAX_VALUE, "reason", false);
        assertEquals(BanManager.BanMutationResult.NOT_ACTIVE, manager.tryBanPlayer(entry, true));
    }

    @Test
    void mapWriteResult_databaseErrorPropagates() {
        when(db.replaceActiveBan(org.mockito.ArgumentMatchers.any()))
                .thenReturn(DatabaseManager.WriteResult.DATABASE_ERROR);
        org.leng.object.BanEntry entry = new org.leng.object.BanEntry(
                "test", "staff", Long.MAX_VALUE, "reason", false);
        assertEquals(BanManager.BanMutationResult.DATABASE_ERROR, manager.tryBanPlayer(entry, true));
    }

    @Test
    void getMatchingIpBan_nullIp_returnsNull() {
        assertNull(manager.getMatchingIpBan(null));
    }

    @Test
    void getMatchingIpBan_exactMatch_returnsEntry() {
        BanIpEntry entry = new BanIpEntry("192.168.1.100", "staff", Long.MAX_VALUE, "reason", false);
        when(db.findMatchingIpBan("192.168.1.100")).thenReturn(entry);
        assertSame(entry, manager.getMatchingIpBan("192.168.1.100"));
    }

    @Test
    void getMatchingIpBan_noMatch_returnsNull() {
        assertNull(manager.getMatchingIpBan("8.8.8.8"));
    }

    @Test
    void getMatchingIpBan_cidrMatch_returnsEntry() {
        BanIpEntry entry = new BanIpEntry("192.168.1.0/24", "staff", Long.MAX_VALUE, "reason", false);
        when(db.findMatchingIpBan("192.168.1.42")).thenReturn(entry);
        assertSame(entry, manager.getMatchingIpBan("192.168.1.42"));
    }

    @Test
    void getMatchingIpBan_firstMatchWins() {
        BanIpEntry exact = new BanIpEntry("192.168.1.100", "staff1", Long.MAX_VALUE, "reason1", false);
        when(db.findMatchingIpBan("192.168.1.100")).thenReturn(exact);
        assertSame(exact, manager.getMatchingIpBan("192.168.1.100"));
    }

    @Test
    void equivalentIpTarget_onlyAcceptsSameAddressOrLegacyWildcard() {
        assertTrue(BanManager.isEquivalentIpTarget("192.168.1.4", "192.168.1.4"));
        assertTrue(BanManager.isEquivalentIpTarget("192.168.1.4", "192.168.1.4/32"));
        assertTrue(BanManager.isEquivalentIpTarget("2001:db8::1", "2001:0db8:0:0:0:0:0:1"));
        assertTrue(BanManager.isEquivalentIpTarget("192.168.1.4", "192.168.1.x"),
                "旧通配符数据要能解封");
        assertFalse(BanManager.isEquivalentIpTarget("192.168.1.4", "192.168.1.0/24"),
                "解封单 IP 不能顺手解掉整个网段");
    }

    private static long inMinutes(int minutes) {
        return System.currentTimeMillis() + minutes * 60_000L;
    }

    @Test
    void findPreLoginBan_activeNameBan_returnsDecision() {
        BanEntry ban = new BanEntry("TestPlayer", "TestStaff", inMinutes(60), "刷屏", false);
        when(db.getBan("TestPlayer")).thenReturn(ban);

        BanManager.PreLoginBan decision = manager.findPreLoginBan("TestPlayer", null, "1.2.3.4", true, true);

        assertNotNull(decision);
        assertEquals("TestStaff", decision.staff());
        assertEquals("刷屏", decision.reason());
        assertEquals("封禁", decision.type());
        assertNull(decision.matchedIp());
    }

    @Test
    void findPreLoginBan_uuidBanCaughtWhenNameLookupMisses() {
        BanEntry ban = new BanEntry("TestPlayer", "TestStaff", inMinutes(60), "开挂", false);
        UUID uuid = UUID.fromString(TEST_UUID);
        when(db.getBan("TestPlayer")).thenReturn(null);
        when(db.getBanByUuid(uuid.toString())).thenReturn(ban);

        BanManager.PreLoginBan decision = manager.findPreLoginBan("TestPlayer", uuid, "1.2.3.4", true, false);

        assertNotNull(decision);
        assertEquals("封禁", decision.type());
    }

    @Test
    void findPreLoginBan_ipCidrBan_reportsMatchedRange() {
        BanIpEntry banIp = new BanIpEntry("1.2.3.0/24", "TestStaff", inMinutes(30), "代理", false);
        when(db.findMatchingIpBan("1.2.3.4")).thenReturn(banIp);

        BanManager.PreLoginBan decision = manager.findPreLoginBan("TestPlayer", null, "1.2.3.4", true, true);

        assertNotNull(decision);
        assertEquals("封禁 IP", decision.type());
        assertEquals("1.2.3.0/24", decision.matchedIp());
    }

    @Test
    void findPreLoginBan_switchesOff_returnsNullWithoutTouchingDatabase() {
        assertNull(manager.findPreLoginBan("TestPlayer", null, "1.2.3.4", false, false));
        verifyNoInteractions(db);
    }

    @Test
    void findPreLoginBan_expiredBan_allowsLoginAndClearsRecord() {
        BanEntry expired = new BanEntry("TestPlayer", "TestStaff", System.currentTimeMillis() - 1_000L, "旧账", false);
        when(db.getBan("TestPlayer")).thenReturn(expired);
        when(db.deactivateBanForUnban(eq("TestPlayer"), anyLong()))
                .thenReturn(DatabaseManager.WriteResult.NO_CHANGE);

        assertNull(manager.findPreLoginBan("TestPlayer", null, "1.2.3.4", true, true));
        verify(db).deactivateBanForUnban(eq("TestPlayer"), anyLong());
    }

    @Test
    void findPreLoginBan_expiredIpBan_allowsLoginAndClearsRecord() {
        BanIpEntry expired = new BanIpEntry("1.2.3.0/24", "TestStaff",
                System.currentTimeMillis() - 1_000L, "旧账", false);
        when(db.findMatchingIpBan("1.2.3.4")).thenReturn(expired);
        when(db.deactivateIpBanForUnban(eq("1.2.3.0/24"), anyLong()))
                .thenReturn(DatabaseManager.WriteResult.NO_CHANGE);

        assertNull(manager.findPreLoginBan("TestPlayer", null, "1.2.3.4", true, true));
        verify(db).deactivateIpBanForUnban(eq("1.2.3.0/24"), anyLong());
    }

    @Test
    void findPreLoginBan_cleanupThrows_stillAllowsLogin() {
        BanEntry expired = new BanEntry("TestPlayer", "TestStaff", System.currentTimeMillis() - 1_000L, "旧账", false);
        when(db.getBan("TestPlayer")).thenReturn(expired);
        when(db.deactivateBanForUnban(eq("TestPlayer"), anyLong()))
                .thenThrow(new IllegalStateException("数据库不可用"));

        assertNull(manager.findPreLoginBan("TestPlayer", null, "1.2.3.4", true, true));
    }
}
