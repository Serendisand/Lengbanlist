package org.leng.object;

import java.time.Duration;
import java.util.Objects;

public record BanEntry(
        String target,
        String staff,
        long time,
        String reason,
        boolean isAuto,
        boolean active
) {

    public BanEntry {
        Objects.requireNonNull(target, "Target cannot be null");
        Objects.requireNonNull(staff, "Staff cannot be null");
        Objects.requireNonNull(reason, "Reason cannot be null");
    }

    public BanEntry(String target, String staff, long time, String reason, boolean isAuto) {
        this(target, staff, time, reason, isAuto, true);
    }

    public BanEntry withEndTime(long newTime) {
        return new BanEntry(target, staff, newTime, reason, isAuto, active);
    }

    public BanEntry withReason(String newReason) {
        return new BanEntry(target, staff, time, newReason, isAuto, active);
    }

    public BanEntry withAuto(boolean newAuto) {
        return new BanEntry(target, staff, time, reason, newAuto, active);
    }

    public BanEntry withActive(boolean newActive) {
        return new BanEntry(target, staff, time, reason, isAuto, newActive);
    }

    public BanEntry withStaff(String newStaff) {
        return new BanEntry(target, newStaff, time, reason, isAuto, active);
    }

    public BanEntry withTarget(String newTarget) {
        return new BanEntry(newTarget, staff, time, reason, isAuto, active);
    }

    public long getRemainingTime() {
        return Math.max(0, time - System.currentTimeMillis());
    }

    public boolean isExpired() {
        return System.currentTimeMillis() > time;
    }

    /** 是否为永久封禁。 */
    public boolean isPermanent() {
        return time == Long.MAX_VALUE;
    }

    /** 剩余时长；永久封禁返回一个极大值，已过期返回 {@link Duration#ZERO}。 */
    public Duration remainingDuration() {
        if (isPermanent()) {
            return Duration.ofMillis(Long.MAX_VALUE);
        }
        return Duration.ofMillis(Math.max(0L, time - System.currentTimeMillis()));
    }

    @Override
    public String toString() {
        return String.join(":",
            target, staff, String.valueOf(time), reason,
            String.valueOf(isAuto), String.valueOf(active));
    }

    public static BanEntry fromString(String entry) {
        String[] parts = entry.split(":", -1);
        if (parts.length < 5) {
            throw new IllegalArgumentException("Invalid ban entry format");
        }
        if (parts.length == 5) {
            return new BanEntry(parts[0], parts[1], Long.parseLong(parts[2]), parts[3],
                    Boolean.parseBoolean(parts[4]), true);
        }
        StringBuilder reason = new StringBuilder();
        for (int i = 3; i < parts.length - 2; i++) {
            if (i > 3) reason.append(':');
            reason.append(parts[i]);
        }
        return new BanEntry(parts[0], parts[1], Long.parseLong(parts[2]), reason.toString(),
                Boolean.parseBoolean(parts[parts.length - 2]),
                Boolean.parseBoolean(parts[parts.length - 1]));
    }

    public String getTarget() { return target; }

    public String getStaff() { return staff; }

    /** 封禁到期时间（毫秒时间戳）；永久封禁为 {@link Long#MAX_VALUE}。 */
    public long getExpiresAtMillis() { return time; }

    @Deprecated
    public long getTime() { return time; }

    @Deprecated
    public long getEndTime() { return time; }

    public String getReason() { return reason; }

    public boolean isAuto() { return isAuto; }

    public boolean isActive() { return active; }
}
