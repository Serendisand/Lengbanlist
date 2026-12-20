package org.leng.web;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Web 登录失败锁定：同一 IP 在窗口内连续失败达到上限后锁定一段时间。
 *
 * <p>方法都加锁：登录本身频率很低，换来实现简单、计数可靠。
 */
final class LoginAttemptGuard {

    private static final int MAX_TRACKED_IPS = 1024;

    private static final class State {
        int failures;
        long windowStart;
        long lockedUntil;
    }

    private final boolean enabled;
    private final int maxFailures;
    private final long windowMillis;
    private final long lockoutMillis;
    private final Map<String, State> states = new HashMap<>();

    LoginAttemptGuard(boolean enabled, int maxFailures, long windowMillis, long lockoutMillis) {
        this.enabled = enabled;
        this.maxFailures = Math.max(1, maxFailures);
        this.windowMillis = Math.max(1000L, windowMillis);
        this.lockoutMillis = Math.max(1000L, lockoutMillis);
    }

    /** 剩余锁定毫秒数；未锁定返回 0。 */
    synchronized long lockedForMillis(String ip, long now) {
        if (!enabled || ip == null) {
            return 0L;
        }
        State state = states.get(ip);
        if (state == null) {
            return 0L;
        }
        if (state.lockedUntil > now) {
            return state.lockedUntil - now;
        }
        if (state.lockedUntil > 0L) {
            states.remove(ip);
        }
        return 0L;
    }

    synchronized void recordFailure(String ip, long now) {
        if (!enabled || ip == null) {
            return;
        }
        if (states.size() >= MAX_TRACKED_IPS) {
            prune(now);
        }
        State state = states.computeIfAbsent(ip, key -> new State());
        if (isOpenWindow(state, now)) {
            state.failures = 0;
            state.windowStart = now;
        }
        state.failures++;
        if (state.failures >= maxFailures) {
            state.lockedUntil = now + lockoutMillis;
            state.failures = 0;
            state.windowStart = now;
        }
    }

    synchronized void recordSuccess(String ip) {
        if (ip != null) {
            states.remove(ip);
        }
    }

    private boolean isOpenWindow(State state, long now) {
        return state.windowStart == 0L || now - state.windowStart >= windowMillis;
    }

    private void prune(long now) {
        Iterator<Map.Entry<String, State>> it = states.entrySet().iterator();
        while (it.hasNext()) {
            State state = it.next().getValue();
            // 只清过期的或已清零的；正在窗口内累计的失败次数和生效中的锁定都要保留
            if (state.lockedUntil > now) {
                continue;
            }
            if (isOpenWindow(state, now) || state.failures == 0) {
                it.remove();
            }
        }
        if (states.size() >= MAX_TRACKED_IPS) {
            // 极端情况下仍超上限：优先淘汰最早的普通计数，锁定中的条目最后再动
            Iterator<Map.Entry<String, State>> second = states.entrySet().iterator();
            while (second.hasNext() && states.size() >= MAX_TRACKED_IPS) {
                State state = second.next().getValue();
                if (state.lockedUntil <= now) {
                    second.remove();
                }
            }
        }
    }
}
