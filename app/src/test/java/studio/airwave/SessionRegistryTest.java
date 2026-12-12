package studio.airwave;

import static org.junit.Assert.*;

import org.junit.Test;

public class SessionRegistryTest {

  @Test
  public void rejectsInvalidSessionAndOwner() {
    SessionRegistry registry = new SessionRegistry();
    assertFalse(registry.open(0, "com.player", 100));
    assertFalse(registry.open(-1, "com.player", 100));
    assertFalse(registry.open(12, null, 100));
    assertFalse(registry.open(12, "", 100));
    assertFalse(registry.open(12, "invalid package", 100));
    assertTrue(registry.snapshot().isEmpty());
  }

  @Test
  public void closeRequiresMatchingDeclaredOwner() {
    SessionRegistry registry = new SessionRegistry();
    assertTrue(registry.open(12, "com.player", -1));
    assertFalse(registry.close(12, "com.other", -1));
    assertEquals(1, registry.snapshot().size());
    assertTrue(registry.close(12, "com.player", -1));
    assertTrue(registry.snapshot().isEmpty());
  }

  @Test
  public void knownSenderCannotReplaceOrCloseAnotherSession() {
    SessionRegistry registry = new SessionRegistry();
    assertTrue(registry.open(12, "com.player", 100));
    assertFalse(registry.open(12, "com.other", 100));
    assertFalse(registry.open(12, "com.player", 200));
    assertFalse(registry.close(12, "com.player", 200));
    assertTrue(registry.close(12, "com.player", 100));
  }

  @Test
  public void capacityIsBoundedAndCloseReclaimsSlot() {
    SessionRegistry registry = new SessionRegistry();
    for (int id = 1; id <= 16; id++) assertTrue(
      registry.open(id, "com.player", 100)
    );
    assertFalse(registry.open(17, "com.player", 100));
    assertTrue(registry.close(1, "com.player", 100));
    assertTrue(registry.open(17, "com.player", 100));
  }
}
