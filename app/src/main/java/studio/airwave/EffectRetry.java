package studio.airwave;

import java.util.HashMap;
import java.util.Map;

/** Three bounded retries after an initial transient attachment failure. */
final class EffectRetry {

  private static final long[] DELAYS = { 1000, 3000, 10000 };
  private final Map<Integer, Integer> failures = new HashMap<>();
  private final Map<Integer, Long> due = new HashMap<>();

  void failed(int session, long now) {
    int count = failures.getOrDefault(session, 0);
    failures.put(session, count + 1);
    if (count < DELAYS.length) due.put(session, now + DELAYS[count]);
    else due.remove(session);
  }

  boolean ready(int session, long now) {
    Long when = due.get(session);
    return when != null && when <= now;
  }

  boolean attempted(int session) {
    return failures.containsKey(session);
  }

  void unsupported(int session) {
    failures.put(session, DELAYS.length + 1);
    due.remove(session);
  }

  void reset(int session) {
    failures.remove(session);
    due.remove(session);
  }

  void clear() {
    failures.clear();
    due.clear();
  }

  long nextDelay(long now) {
    long earliest = Long.MAX_VALUE;
    for (long when : due.values()) earliest = Math.min(earliest, when);
    return earliest == Long.MAX_VALUE ? -1 : Math.max(1, earliest - now);
  }
}
