package org.leng.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IpPatternMatcherTest {

    @Test
    void isIpv4_acceptsValidAddresses() {
        assertTrue(IpPatternMatcher.isIpv4("0.0.0.0"));
        assertTrue(IpPatternMatcher.isIpv4("255.255.255.255"));
        assertTrue(IpPatternMatcher.isIpv4("192.168.1.1"));
        assertTrue(IpPatternMatcher.isIpv4("127.0.0.1"));
    }

    @Test
    void isIpv4_rejectsInvalid() {
        assertFalse(IpPatternMatcher.isIpv4(null));
        assertFalse(IpPatternMatcher.isIpv4(""));
        assertFalse(IpPatternMatcher.isIpv4("256.0.0.1"));
        assertFalse(IpPatternMatcher.isIpv4("1.2.3"));
        assertFalse(IpPatternMatcher.isIpv4("1.2.3.4.5"));
        assertFalse(IpPatternMatcher.isIpv4("abc.def.ghi.jkl"));
        assertFalse(IpPatternMatcher.isIpv4("-1.2.3.4"));
        assertFalse(IpPatternMatcher.isIpv4("+1.2.3.4"));
        assertFalse(IpPatternMatcher.isIpv4("1.2.3."));
        // 前导零按十进制解析，兼容旧数据里的写法
        assertTrue(IpPatternMatcher.isIpv4("192.168.001.1"));
    }

    @Test
    void isCidr_acceptsValid() {
        assertTrue(IpPatternMatcher.isCidr("10.0.0.0/8"));
        assertTrue(IpPatternMatcher.isCidr("192.168.1.0/24"));
        assertTrue(IpPatternMatcher.isCidr("172.16.0.0/12"));
        assertTrue(IpPatternMatcher.isCidr("0.0.0.0/0"));
        assertTrue(IpPatternMatcher.isCidr("1.2.3.4/32"));
    }

    @Test
    void isCidr_rejectsInvalid() {
        assertFalse(IpPatternMatcher.isCidr(null));
        assertFalse(IpPatternMatcher.isCidr(""));
        assertFalse(IpPatternMatcher.isCidr("10.0.0.0"));
        assertFalse(IpPatternMatcher.isCidr("10.0.0.0/"));
        assertFalse(IpPatternMatcher.isCidr("10.0.0.0/33"));
        assertFalse(IpPatternMatcher.isCidr("10.0.0.0/-1"));
        assertFalse(IpPatternMatcher.isCidr("256.0.0.0/24"));
        assertFalse(IpPatternMatcher.isCidr("/24"));
    }

    @Test
    void isWildcardIp_acceptsValid() {
        assertTrue(IpPatternMatcher.isWildcardIp("172.198.2.x"));
        assertTrue(IpPatternMatcher.isWildcardIp("192.168.x.x"));
        assertTrue(IpPatternMatcher.isWildcardIp("10.0.x.x"));
        assertTrue(IpPatternMatcher.isWildcardIp("x.x.x.x"));
        assertTrue(IpPatternMatcher.isWildcardIp("172.198.2.x")); 
    }

    @Test
    void isWildcardIp_rejectsInvalid() {
        assertFalse(IpPatternMatcher.isWildcardIp(null));
        assertFalse(IpPatternMatcher.isWildcardIp(""));
        assertFalse(IpPatternMatcher.isWildcardIp("192.168.1.1"));

        assertFalse(IpPatternMatcher.isWildcardIp("172.x.2.1"));
        assertFalse(IpPatternMatcher.isWildcardIp("x.168.1.1"));
    }

    @Test
    void wildcardToCidr_convertsCorrectly() {
        assertEquals("172.198.2.0/24", IpPatternMatcher.wildcardToCidr("172.198.2.x"));
        assertEquals("192.168.0.0/16", IpPatternMatcher.wildcardToCidr("192.168.x.x"));
        assertEquals("10.0.0.0/8", IpPatternMatcher.wildcardToCidr("10.x.x.x"));
    }

    @Test
    void wildcardToCidr_rejectsLeadingWildcard() {
        assertNull(IpPatternMatcher.wildcardToCidr("x.198.2.1"));
    }

    @Test
    void normalizeIpOrCidr_passesThroughIpAndCidr() {
        assertEquals("192.168.1.1", IpPatternMatcher.normalizeIpOrCidr("192.168.1.1"));
        assertEquals("10.0.0.0/8", IpPatternMatcher.normalizeIpOrCidr("10.0.0.0/8"));
    }

    @Test
    void normalizeIpOrCidr_convertsWildcard() {
        assertEquals("172.198.2.0/24", IpPatternMatcher.normalizeIpOrCidr("172.198.2.x"));
    }

    @Test
    void normalizeIpOrCidr_returnsNullForInvalid() {
        assertNull(IpPatternMatcher.normalizeIpOrCidr(null));
        assertNull(IpPatternMatcher.normalizeIpOrCidr("not-an-ip"));
        assertNull(IpPatternMatcher.normalizeIpOrCidr(""));
    }

    @Test
    void isPrivateOrReserved_blocksRfc1918() {
        assertTrue(IpPatternMatcher.isPrivateOrReserved("10.0.0.1"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("172.16.5.5"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("192.168.1.1"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("127.0.0.1"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("0.0.0.0"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("169.254.1.1"));
    }

    @Test
    void isPrivateOrReserved_blocksCidrOverlap() {

        assertTrue(IpPatternMatcher.isPrivateOrReserved("10.255.255.255/16"));

        assertTrue(IpPatternMatcher.isPrivateOrReserved("172.20.0.0/16"));
    }

    @Test
    void isPrivateOrReserved_allowsPublicIps() {
        assertFalse(IpPatternMatcher.isPrivateOrReserved("8.8.8.8"));
        assertFalse(IpPatternMatcher.isPrivateOrReserved("1.1.1.1"));
        assertFalse(IpPatternMatcher.isPrivateOrReserved("172.32.0.1"));
    }

    @Test
    void isPrivateOrReserved_blocksIPv6Ula() {

        assertTrue(IpPatternMatcher.isPrivateOrReserved("fc00::1"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("fd12::1"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("fe80::1"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("::1"));
        assertTrue(IpPatternMatcher.isPrivateOrReserved("::ffff:192.168.1.1"));
        assertFalse(IpPatternMatcher.isPrivateOrReserved("2001:db8::1"));
    }

    @Test
    void cidrMatches_basicSubnetMatching() {
        assertTrue(IpPatternMatcher.cidrMatches("10.0.0.5", "10.0.0.0/24"));
        assertTrue(IpPatternMatcher.cidrMatches("10.0.0.255", "10.0.0.0/24"));
        assertFalse(IpPatternMatcher.cidrMatches("10.0.1.0", "10.0.0.0/24"));
    }

    @Test
    void cidrMatches_slash8() {
        assertTrue(IpPatternMatcher.cidrMatches("172.198.5.5", "172.0.0.0/8"));
        assertFalse(IpPatternMatcher.cidrMatches("173.0.0.0", "172.0.0.0/8"));
    }

    @Test
    void cidrMatches_slash32() {
        assertTrue(IpPatternMatcher.cidrMatches("1.2.3.4", "1.2.3.4/32"));
        assertFalse(IpPatternMatcher.cidrMatches("1.2.3.5", "1.2.3.4/32"));
    }

    @Test
    void cidrMatches_rejectsInvalid() {
        assertFalse(IpPatternMatcher.cidrMatches(null, "10.0.0.0/8"));
        assertFalse(IpPatternMatcher.cidrMatches("10.0.0.1", null));
        assertFalse(IpPatternMatcher.cidrMatches("not-ip", "10.0.0.0/8"));
        assertFalse(IpPatternMatcher.cidrMatches("10.0.0.1", "10.0.0.0"));
    }

    @Test
    void isLoopback_detectsLocalhost() {
        assertTrue(IpPatternMatcher.isLoopback("127.0.0.1"));
        assertTrue(IpPatternMatcher.isLoopback("127.0.0.1/32"));
        assertTrue(IpPatternMatcher.isLoopback("0.0.0.0"));
    }

    @Test
    void isLoopback_rejectsPublic() {
        assertFalse(IpPatternMatcher.isLoopback("8.8.8.8"));
        assertFalse(IpPatternMatcher.isLoopback(null));
    }

    @Test
    void isIpv6_acceptsValidAddresses() {
        assertTrue(IpPatternMatcher.isIpv6("::1"));
        assertTrue(IpPatternMatcher.isIpv6("2001:db8::1"));
        assertTrue(IpPatternMatcher.isIpv6("2001:0db8:0000:0000:0000:0000:0000:0001"));
        assertTrue(IpPatternMatcher.isIpv6("[::1]"));
        assertTrue(IpPatternMatcher.isIpv6("::ffff:192.168.1.1"));
        assertTrue(IpPatternMatcher.isIpv6("fe80::1%eth0"));
    }

    @Test
    void isIpv6_rejectsInvalid() {
        assertFalse(IpPatternMatcher.isIpv6(null));
        assertFalse(IpPatternMatcher.isIpv6(""));
        assertFalse(IpPatternMatcher.isIpv6("1.2.3.4"));
        assertFalse(IpPatternMatcher.isIpv6("abc:def"));
        assertFalse(IpPatternMatcher.isIpv6("1:2:3:4:5:6:7:8:9"));
        assertFalse(IpPatternMatcher.isIpv6("1:2:3:4:5:6:7"));
        assertFalse(IpPatternMatcher.isIpv6("1:::2"));
        assertFalse(IpPatternMatcher.isIpv6("gggg::1"));
    }

    @Test
    void isIpv6Cidr_acceptsValid() {
        assertTrue(IpPatternMatcher.isIpv6Cidr("2001:db8::/32"));
        assertTrue(IpPatternMatcher.isIpv6Cidr("::1/128"));
        assertFalse(IpPatternMatcher.isIpv6Cidr("2001:db8::/129"));
        assertFalse(IpPatternMatcher.isIpv6Cidr("1.2.3.4/24"));
    }

    @Test
    void normalizeIpOrCidr_canonicalizesIpv6() {
        assertEquals("2001:db8:0:0:0:0:0:1", IpPatternMatcher.normalizeIpOrCidr("2001:DB8::1"));
        assertEquals("0:0:0:0:0:0:0:1", IpPatternMatcher.normalizeIpOrCidr("::1"));
        assertEquals("2001:db8:0:0:0:0:0:0/32", IpPatternMatcher.normalizeIpOrCidr("2001:db8::/32"));
    }

    @Test
    void normalizeIpOrCidr_keepsIpv4MappedIpv6CidrSemantics() {
        // prefix < 96 时不能折叠成 IPv4，否则 /90 会被错误缩成 /0 覆盖整个 IPv4 空间
        assertEquals("0:0:0:0:0:ffff:808:808/90", IpPatternMatcher.normalizeIpOrCidr("::ffff:8.8.8.8/90"));
        assertEquals("8.8.8.8/24", IpPatternMatcher.normalizeIpOrCidr("::ffff:8.8.8.8/120"));
    }

    @Test
    void looksLikeIp_rejectsFloodgateDotNames() {
        assertFalse(IpPatternMatcher.looksLikeIp(".Steve"));
        assertFalse(IpPatternMatcher.looksLikeIp("Steve."));
        assertTrue(IpPatternMatcher.looksLikeIp("192.168.1.1"));
        assertTrue(IpPatternMatcher.looksLikeIp("172.198.2.x"));
        assertTrue(IpPatternMatcher.looksLikeIp("2001:db8::1"));
        assertTrue(IpPatternMatcher.looksLikeIp("2001:db8::/32"));
    }

    @Test
    void cidrMatches_ipv6() {
        assertTrue(IpPatternMatcher.cidrMatches("2001:db8::1", "2001:db8::/32"));
        assertTrue(IpPatternMatcher.cidrMatches("::1", "::1/128"));
        assertFalse(IpPatternMatcher.cidrMatches("2001:db9::1", "2001:db8::/32"));
    }

    @Test
    void sameIp_handlesBothFamilies() {
        assertTrue(IpPatternMatcher.sameIp("192.168.1.1", "192.168.001.1"));
        assertTrue(IpPatternMatcher.sameIp("2001:db8::1", "2001:0db8:0:0:0:0:0:1"));
        assertFalse(IpPatternMatcher.sameIp("2001:db8::1", "2001:db8::2"));
    }

    @Test
    void isLoopback_detectsIpv6Loopback() {
        assertTrue(IpPatternMatcher.isLoopback("::1"));
        assertTrue(IpPatternMatcher.isLoopback("0:0:0:0:0:0:0:1"));
        assertFalse(IpPatternMatcher.isLoopback("2001:db8::1"));
    }
}
