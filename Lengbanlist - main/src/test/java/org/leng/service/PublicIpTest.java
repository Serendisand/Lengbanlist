package org.leng.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicIpTest {

    @Test
    void publicAddressesAccepted() {
        assertTrue(PlayerIpHistoryService.isPublicIp("8.8.8.8"));
        assertTrue(PlayerIpHistoryService.isPublicIp("1.1.1.1"));
        assertTrue(PlayerIpHistoryService.isPublicIp("2001:4860:4860::8888"));
    }

    @Test
    void privateAndReservedAddressesRejected() {
        assertFalse(PlayerIpHistoryService.isPublicIp("10.0.0.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("172.16.0.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("192.168.1.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("127.0.0.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("169.254.1.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("100.64.0.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("192.0.2.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("224.0.0.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("240.0.0.1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("::1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("fe80::1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("fd00::1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("ff02::1"));
        assertFalse(PlayerIpHistoryService.isPublicIp("::ffff:192.168.1.1"));
    }

    @Test
    void invalidInputRejected() {
        assertFalse(PlayerIpHistoryService.isPublicIp(null));
        assertFalse(PlayerIpHistoryService.isPublicIp(""));
        assertFalse(PlayerIpHistoryService.isPublicIp("not-an-ip"));
        assertFalse(PlayerIpHistoryService.isPublicIp("8.8.8.0/24"));
    }
}
