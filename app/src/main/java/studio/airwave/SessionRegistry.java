package studio.airwave;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Declared session ownership, with sender UID checks when Android supplies one. */
final class SessionRegistry {

  private static final int MAX_SESSIONS = 16;
  private static final Pattern PACKAGE = Pattern.compile(
    "[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"
  );
  private final Map<Integer, String> owners = new LinkedHashMap<>();
  private final Map<Integer, Integer> senders = new LinkedHashMap<>();

  boolean open(int session, String owner, int senderUid) {
    if (
      session <= 0 || owner == null || !PACKAGE.matcher(owner).matches()
    ) return false;
    if (owners.containsKey(session)) return matches(session, owner, senderUid);
    if (owners.size() >= MAX_SESSIONS) return false;
    owners.put(session, owner);
    senders.put(session, senderUid);
    return true;
  }

  boolean close(int session, String owner, int senderUid) {
    if (!matches(session, owner, senderUid)) return false;
    owners.remove(session);
    senders.remove(session);
    return true;
  }

  private boolean matches(int session, String owner, int senderUid) {
    if (owner == null || !owner.equals(owners.get(session))) return false;
    int previous = senders.get(session);
    return previous < 0 || senderUid < 0 || previous == senderUid;
  }

  Map<Integer, String> snapshot() {
    return new LinkedHashMap<>(owners);
  }
}
