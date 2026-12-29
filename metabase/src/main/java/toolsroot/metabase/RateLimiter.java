package toolsroot.metabase;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Simple in-memory sliding-window rate limiter: at most {@code maxPerMinute} calls
 * are allowed in any trailing 60-second window.
 */
class RateLimiter {

    private final int maxPerMinute;
    private final Deque<Long> callTimestampsMillis = new ArrayDeque<>();

    RateLimiter(int maxPerMinute) {
        this.maxPerMinute = maxPerMinute;
    }

    synchronized void checkAndRecord() {
        long now = System.currentTimeMillis();
        long windowStart = now - 60_000L;
        while (!callTimestampsMillis.isEmpty() && callTimestampsMillis.peekFirst() < windowStart) {
            callTimestampsMillis.pollFirst();
        }
        if (callTimestampsMillis.size() >= maxPerMinute) {
            throw new IllegalStateException("Rate limit exceeded: max " + maxPerMinute
                    + " query executions per minute per environment");
        }
        callTimestampsMillis.addLast(now);
    }
}
