package studio.airwave;

import static org.junit.Assert.*;

import org.junit.Test;

public class EffectRetryTest {

  @Test
  public void transientFailuresBackOffAndStop() {
    EffectRetry retry = new EffectRetry();
    retry.failed(1, 0);
    assertFalse(retry.ready(1, 999));
    assertTrue(retry.ready(1, 1000));
    retry.failed(1, 1000);
    assertEquals(3000, retry.nextDelay(1000));
    retry.failed(1, 4000);
    assertEquals(10000, retry.nextDelay(4000));
    retry.failed(1, 14000);
    assertEquals(-1, retry.nextDelay(14000));
    assertFalse(retry.ready(1, Long.MAX_VALUE));
  }

  @Test
  public void unsupportedEffectsWaitForExplicitReset() {
    EffectRetry retry = new EffectRetry();
    retry.unsupported(1);
    assertTrue(retry.attempted(1));
    assertEquals(-1, retry.nextDelay(0));
    retry.reset(1);
    assertFalse(retry.attempted(1));
  }

  @Test
  public void sessionsHaveIndependentRetrySchedules() {
    EffectRetry retry = new EffectRetry();
    retry.failed(1, 100);
    retry.failed(2, 200);
    retry.reset(1);
    assertEquals(200, retry.nextDelay(1000));
    assertTrue(retry.ready(2, 1200));
    retry.clear();
    assertEquals(-1, retry.nextDelay(1200));
  }
}
