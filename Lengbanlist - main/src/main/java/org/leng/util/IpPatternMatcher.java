package org.leng.util;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

public class IpPatternMatcher {

    private static final String[] PRIVATE_OR_RESERVED_CIDRS = {
            "0.0.0.0/8",
            "10.0.0.0/8",
            "127.0.0.0/8",
            "169.254.0.0/16",
            "172.16.0.0/12",
            "192.168.0.0/16"
    };

    private static final byte[][] IPV6_RESERVED_BASES;
    private static final int[] IPV6_RESERVED_PREFIXES = {128, 128, 7, 10, 10};

    static {
        IPV6_RESERVED_BASES = new byte[][]{
                parseIpv6Bytes("::"),
                parseIpv6Bytes("::1"),
                parseIpv6Bytes("fc00::"),
                parseIpv6Bytes("fe80::"),
                parseIpv6Bytes("fec0::")
        };
    }

    private IpPatternMatcher() {
    }

    public static boolean isIpv4(String ip) {
        return parseIpv4(ip) >= 0;
    }

    /**
     * 把点分十进制 IPv4 解析成无符号 32 位值，非法返回 {@code -1}。
     * 不走 split/substring，热路径上零分配。
     */
    public static long parseIpv4(String ip) {
        if (ip == null) return -1L;
        return parseIpv4(ip, 0, ip.length());
    }

    private static long parseIpv4(String ip, int start, int end) {
        int len = end - start;
        // 最短 0.0.0.0(7)，最长 255.255.255.255(15)
        if (len < 7 || len > 15) return -1L;
        // 只接受纯十进制、无符号的写法。Integer.parseInt 会放行 "+1"/"-0"，
        // 这类输入入库后与运行期 IP 的形态对不上；前导零保留，兼容旧数据。
        long result = 0L;
        int partLen = 0;
        int num = 0;
        int parts = 0;
        for (int i = start; i < end; i++) {
            char c = ip.charAt(i);
            if (c == '.') {
                if (partLen == 0 || parts == 3) return -1L;
                result = (result << 8) | num;
                parts++;
                partLen = 0;
                num = 0;
            } else {
                if (c < '0' || c > '9' || ++partLen > 3) return -1L;
                num = num * 10 + (c - '0');
                if (num > 255) return -1L;
            }
        }
        if (parts != 3 || partLen == 0) return -1L;
        return (result << 8) | num;
    }

    /** 无斜杠的 IPv6 地址（支持 {@code [::1]} 方括号与 {@code %scope} 后缀）。 */
    public static boolean isIpv6(String value) {
        return parseIpv6Bytes(value) != null;
    }

    public static boolean isIp(String value) {
        return isIpv4(value) || isIpv6(value);
    }

    /**
     * 是否是合法的 IP / CIDR / 通配符目标。
     *
     * <p>不能只看"含点或含冒号"：Floodgate/Geyser 的基岩版玩家名默认带 {@code .} 前缀
     * （如 {@code .Steve}），按字符判断会把玩家名误当成 IP。
     */
    public static boolean looksLikeIp(String value) {
        return isValidIpOrCidrOrWildcard(value);
    }

    public static boolean isCidr(String value) {
        if (value == null) return false;
        int slash = value.indexOf('/');
        if (slash <= 0 || slash == value.length() - 1) return false;
        if (parseIpv4(value, 0, slash) < 0) return false;
        int prefix = parsePrefix(value, slash + 1);
        return prefix >= 0 && prefix <= 32;
    }

    public static boolean isIpv6Cidr(String value) {
        if (value == null) return false;
        int slash = value.indexOf('/');
        if (slash <= 0 || slash == value.length() - 1) return false;
        if (!isIpv6(value.substring(0, slash))) return false;
        try {
            int prefix = Integer.parseInt(value.substring(slash + 1));
            return prefix >= 0 && prefix <= 128;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** IPv4 / IPv6 的 CIDR。 */
    public static boolean isCidrLike(String value) {
        return isCidr(value) || isIpv6Cidr(value);
    }

    public static boolean isWildcardIp(String value) {
        if (value == null || value.isEmpty()) return false;
        // 没有 x 一定是普通地址；先拦掉能省掉下面每次 split 的数组分配
        if (value.indexOf('x') < 0 && value.indexOf('X') < 0) return false;
        String[] parts = value.split("\\.");
        if (parts.length != 4) return false;
        boolean inWildcard = false;
        boolean hasWildcard = false;
        for (String part : parts) {
            if (part.equalsIgnoreCase("x")) {
                inWildcard = true;
                hasWildcard = true;
            } else {
                if (inWildcard) return false;
                try {
                    int num = Integer.parseInt(part);
                    if (num < 0 || num > 255) return false;
                } catch (NumberFormatException e) {
                    return false;
                }
            }
        }
        return hasWildcard;
    }

    public static String wildcardToCidr(String value) {
        if (!isWildcardIp(value)) return null;
        String[] parts = value.split("\\.");
        int firstX = -1;
        for (int i = 0; i < 4; i++) {
            if (parts[i].equalsIgnoreCase("x")) {
                firstX = i;
                break;
            }
        }
        if (firstX == 0) return null;
        int prefix = (firstX == 3) ? 24 : (firstX == 2) ? 16 : (firstX == 1) ? 8 : 0;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (i < firstX) {
                sb.append(parts[i]);
            } else {
                sb.append("0");
            }
            if (i < 3) sb.append(".");
        }
        sb.append("/").append(prefix);
        return sb.toString();
    }

    /**
     * 统一成可直接存库、可直接比较的形态：
     * 通配符转 CIDR，IPv6 转 Java 的完整 8 段小写形式（与
     * {@code InetAddress#getHostAddress()} 的输出一致，运行期玩家 IP 也走同一形态）。
     */
    public static String normalizeIpOrCidr(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return null;
        // 不含冒号就只可能是 IPv4 / IPv4 CIDR / 通配符，避免每次都去试 IPv6 解析
        if (trimmed.indexOf(':') < 0) {
            if (isWildcardIp(trimmed)) {
                return wildcardToCidr(trimmed);
            }
            return parseIpv4(trimmed) >= 0 || isCidr(trimmed) ? trimmed : null;
        }
        if (isIpv6Cidr(trimmed)) {
            int slash = trimmed.indexOf('/');
            byte[] bytes = parseIpv6Bytes(trimmed.substring(0, slash));
            if (bytes == null) return null;
            int prefix = Integer.parseInt(trimmed.substring(slash + 1));
            String mapped = ipv4MappedAddress(bytes);
            // 只有 /96 及更长的前缀才落在 IPv4 映射段内，才能安全改写成 IPv4 CIDR。
            // prefix < 96 时保留 IPv6 语义，否则 ::ffff:8.8.8.8/90 会被错误缩成 8.8.8.8/0。
            if (mapped != null && prefix >= 96) {
                return mapped + "/" + (prefix - 96);
            }
            try {
                // 强制按 IPv6 文本输出：InetAddress 对映射地址会折叠成 IPv4，
                // 这里的 /prefix 仍是 IPv6 语义，必须保留 8 段形式。
                return Inet6Address.getByAddress(null, bytes, -1).getHostAddress() + "/" + prefix;
            } catch (UnknownHostException e) {
                return null;
            }
        }
        if (isIpv6(trimmed)) {
            return normalizeIpv6(trimmed);
        }
        return null;
    }

    public static String normalizeIpv6(String value) {
        byte[] bytes = parseIpv6Bytes(value);
        if (bytes == null) return null;
        String mapped = ipv4MappedAddress(bytes);
        if (mapped != null) {
            return mapped;
        }
        try {
            return InetAddress.getByAddress(bytes).getHostAddress();
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** 两个地址是否相同（IPv4/IPv6 均按规范化形态比较）。 */
    public static boolean sameIp(String first, String second) {
        long firstV4 = parseIpv4(first);
        if (firstV4 >= 0) {
            long secondV4 = parseIpv4(second);
            if (secondV4 >= 0) {
                return firstV4 == secondV4;
            }
        }
        String left = normalizeIpOrCidr(first);
        String right = normalizeIpOrCidr(second);
        return left != null && left.equalsIgnoreCase(right);
    }

    public static boolean isValidIpOrCidrOrWildcard(String value) {
        if (isWildcardIp(value)) {
            return wildcardToCidr(value) != null;
        }
        return isIpv4(value) || isCidr(value) || isIpv6(value) || isIpv6Cidr(value);
    }

    public static boolean isValidIpOrCidr(String value) {
        return isIpv4(value) || isCidr(value) || isIpv6(value) || isIpv6Cidr(value);
    }

    public static boolean isLoopback(String value) {
        String normalized = normalizeIpOrCidr(value);
        if (normalized == null) return false;
        boolean cidr = isCidrLike(normalized);
        String base = cidr ? normalized.substring(0, normalized.indexOf('/')) : normalized;
        if (isIpv4(base)) {
            return base.startsWith("127.") || base.equals("0.0.0.0");
        }
        byte[] bytes = parseIpv6Bytes(base);
        if (bytes == null) return false;
        boolean allZero = true;
        for (int i = 0; i < bytes.length; i++) {
            boolean lastIsOne = i == bytes.length - 1 && bytes[i] == 1;
            if (bytes[i] != 0 && !lastIsOne) {
                allZero = false;
                break;
            }
        }
        return allZero;
    }

    public static boolean isPrivateOrReserved(String value) {
        String normalized = normalizeIpOrCidr(value);
        if (normalized == null) return false;

        boolean cidr = isCidrLike(normalized);
        String base = cidr ? normalized.substring(0, normalized.indexOf('/')) : normalized;

        if (isIpv4(base)) {
            int v4Prefix = cidr ? Integer.parseInt(normalized.substring(normalized.indexOf('/') + 1)) : 32;
            return isPrivateOrReservedIpv4(base, v4Prefix);
        }

        byte[] bytes = parseIpv6Bytes(base);
        if (bytes == null) return false;

        int prefix = cidr ? Integer.parseInt(normalized.substring(normalized.indexOf('/') + 1)) : 128;

        String mappedIpv4 = ipv4MappedAddress(bytes);
        if (mappedIpv4 != null) {
            // ::ffff:0:0/96 映射到 IPv4，前缀要减去 96 位再按 IPv4 保留段判断
            return isPrivateOrReservedIpv4(mappedIpv4, Math.max(0, prefix - 96));
        }

        for (int i = 0; i < IPV6_RESERVED_BASES.length; i++) {
            if (ipv6Overlaps(bytes, prefix, IPV6_RESERVED_BASES[i], IPV6_RESERVED_PREFIXES[i])) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPrivateOrReservedIpv4(String base, int prefix) {
        String candidateCidr = base + "/" + prefix;
        for (String restrictedCidr : PRIVATE_OR_RESERVED_CIDRS) {
            if (cidrOverlaps(candidateCidr, restrictedCidr)) return true;
        }
        return false;
    }

    private static boolean cidrOverlaps(String first, String second) {
        String firstBase = first.substring(0, first.indexOf('/'));
        String secondBase = second.substring(0, second.indexOf('/'));
        return cidrMatches(firstBase, second) || cidrMatches(secondBase, first);
    }

    public static long ipToLong(String ip) {
        long parsed = parseIpv4(ip);
        if (parsed < 0) {
            throw new NumberFormatException("Invalid IPv4 address: " + ip);
        }
        return parsed;
    }

    public static boolean cidrMatches(String ip, String cidr) {
        if (ip == null || cidr == null) return false;
        int slash = cidr.indexOf('/');
        if (slash <= 0 || slash == cidr.length() - 1) return false;
        int prefix = parsePrefix(cidr, slash + 1);
        if (prefix < 0) return false;

        long ipLong = parseIpv4(ip);
        long baseLong = parseIpv4(cidr, 0, slash);
        if (ipLong >= 0 && baseLong >= 0) {
            if (prefix > 32) return false;
            long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
            return (ipLong & mask) == (baseLong & mask);
        }

        byte[] ipBytes = parseIpv6Bytes(ip);
        byte[] baseBytes = parseIpv6Bytes(cidr.substring(0, slash));
        if (ipBytes == null || baseBytes == null) return false;
        if (prefix > 128) return false;
        return prefixMatches(ipBytes, baseBytes, prefix);
    }

    /** 解析 CIDR 斜杠后的前缀数字；非法或溢出返回 {@code -1}。 */
    private static int parsePrefix(String value, int start) {
        int end = value.length();
        if (start >= end) return -1;
        int i = start;
        boolean negative = false;
        char first = value.charAt(i);
        if (first == '-') {
            negative = true;
            i++;
        } else if (first == '+') {
            i++;
        }
        if (i >= end) return -1;
        int parsed = 0;
        for (; i < end; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return -1;
            parsed = parsed * 10 + (c - '0');
            // 前缀最多 128，超过这里就不可能合法；截断防溢出
            if (parsed > 1000) return -1;
        }
        return negative ? -parsed : parsed;
    }

    public static boolean prefixMatches(byte[] first, byte[] second, int prefix) {
        int fullBytes = prefix / 8;
        for (int i = 0; i < fullBytes; i++) {
            if (first[i] != second[i]) return false;
        }
        int remainder = prefix % 8;
        if (remainder == 0) return true;
        int mask = (0xFF << (8 - remainder)) & 0xFF;
        return (first[fullBytes] & mask) == (second[fullBytes] & mask);
    }

    private static boolean ipv6Overlaps(byte[] first, int firstPrefix, byte[] second, int secondPrefix) {
        return prefixMatches(first, second, Math.min(firstPrefix, secondPrefix));
    }

    /** {@code ::ffff:a.b.c.d} 形式的 IPv4 映射地址，返回点分十进制；否则 null。 */
    private static String ipv4MappedAddress(byte[] bytes) {
        if (bytes == null || bytes.length != 16) return null;
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) return null;
        }
        if ((bytes[10] & 0xFF) != 0xFF || (bytes[11] & 0xFF) != 0xFF) return null;
        return (bytes[12] & 0xFF) + "." + (bytes[13] & 0xFF) + "."
                + (bytes[14] & 0xFF) + "." + (bytes[15] & 0xFF);
    }

    /**
     * 手写 IPv6 解析，避免 {@link InetAddress#getByName(String)} 在异常输入上做 DNS。
     *
     * @return 16 字节地址；非法输入返回 {@code null}
     */
    public static byte[] parseIpv6Bytes(String value) {
        if (value == null) return null;
        String text = value.trim();
        if (text.length() >= 2 && text.charAt(0) == '[' && text.charAt(text.length() - 1) == ']') {
            text = text.substring(1, text.length() - 1);
        }
        if (text.isEmpty() || text.indexOf(':') < 0) return null;

        int zone = text.indexOf('%');
        if (zone >= 0) {
            if (zone == text.length() - 1) return null;
            text = text.substring(0, zone);
        }

        int doubleColon = text.indexOf("::");
        if (doubleColon >= 0 && text.indexOf("::", doubleColon + 1) >= 0) return null;

        int headEnd = doubleColon >= 0 ? doubleColon : text.length();
        // 点分 IPv4 只能出现在整个地址的末尾，不能出现在 "::" 前面
        if (doubleColon >= 0 && indexOfDot(text, headEnd) >= 0) return null;

        int[] head = new int[8];
        int[] tail = new int[8];
        int headCount = parseIpv6Groups(text, 0, headEnd, head);
        if (headCount < 0) return null;
        int tailCount = 0;
        if (doubleColon >= 0) {
            tailCount = parseIpv6Groups(text, doubleColon + 2, text.length(), tail);
            if (tailCount < 0) return null;
        }

        int total = headCount + tailCount;
        if (doubleColon >= 0) {
            if (total >= 8) return null;
        } else if (total != 8) {
            return null;
        }

        byte[] bytes = new byte[16];
        int index = 0;
        for (int i = 0; i < headCount; i++) {
            putGroup(bytes, index++, head[i]);
        }
        index += 8 - total;
        for (int i = 0; i < tailCount; i++) {
            putGroup(bytes, index++, tail[i]);
        }
        return bytes;
    }

    private static void putGroup(byte[] bytes, int index, int group) {
        bytes[index * 2] = (byte) (group >> 8);
        bytes[index * 2 + 1] = (byte) group;
    }

    private static int indexOfDot(String text, int limit) {
        for (int i = 0; i < limit; i++) {
            if (text.charAt(i) == '.') return i;
        }
        return -1;
    }

    /**
     * 解析 [start, end) 区间内的冒号分隔分组，写入 out。
     *
     * @return 写入的分组数；非法输入返回 {@code -1}
     */
    private static int parseIpv6Groups(String text, int start, int end, int[] out) {
        if (start == end) return 0;
        int count = 0;
        int i = start;
        while (true) {
            int tokenEnd = i;
            while (tokenEnd < end && text.charAt(tokenEnd) != ':') {
                tokenEnd++;
            }
            if (tokenEnd == i) return -1;
            if (count >= 8) return -1;
            boolean dotted = false;
            for (int j = i; j < tokenEnd; j++) {
                if (text.charAt(j) == '.') {
                    dotted = true;
                    break;
                }
            }
            if (dotted) {
                // 点分 IPv4 只能作为整个地址的最后一段
                if (tokenEnd != end) return -1;
                long parsed = parseDottedIpv4(text, i, tokenEnd);
                if (parsed < 0) return -1;
                if (count > 6) return -1;
                out[count++] = (int) (parsed >>> 16);
                out[count++] = (int) (parsed & 0xFFFF);
            } else {
                if (tokenEnd - i > 4) return -1;
                int group = 0;
                for (int j = i; j < tokenEnd; j++) {
                    int digit = Character.digit(text.charAt(j), 16);
                    if (digit < 0) return -1;
                    group = (group << 4) | digit;
                }
                out[count++] = group;
            }
            if (tokenEnd >= end) break;
            i = tokenEnd + 1;
        }
        return count;
    }

    /** 解析区间内的点分十进制 IPv4 为 32 位无符号值，非法返回 {@code -1}。 */
    private static long parseDottedIpv4(String text, int start, int end) {
        long value = 0L;
        int parts = 0;
        int i = start;
        while (true) {
            int partEnd = i;
            while (partEnd < end && text.charAt(partEnd) != '.') {
                partEnd++;
            }
            int part = parseDecimalPart(text, i, partEnd);
            if (part < 0) return -1;
            value = (value << 8) | part;
            parts++;
            if (partEnd >= end) break;
            if (parts == 4) return -1;
            i = partEnd + 1;
        }
        return parts == 4 ? value : -1;
    }

    /** 与 {@link Integer#parseInt(String)} 对齐的十进制段解析，要求结果落在 0~255。 */
    private static int parseDecimalPart(String text, int start, int end) {
        if (start >= end) return -1;
        int i = start;
        boolean negative = false;
        char first = text.charAt(i);
        if (first == '-' || first == '+') {
            negative = first == '-';
            i++;
            if (i >= end) return -1;
        }
        long value = 0L;
        for (; i < end; i++) {
            int digit = Character.digit(text.charAt(i), 10);
            if (digit < 0) return -1;
            // 原实现用 Integer.parseInt，溢出即非法；这里超过 int 上限同样拒绝
            value = value * 10 + digit;
            if (value > Integer.MAX_VALUE) return -1;
        }
        if (negative) value = -value;
        return value >= 0 && value <= 255 ? (int) value : -1;
    }
}
