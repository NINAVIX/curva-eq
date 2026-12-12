package studio.airwave;

import static org.junit.Assert.*;

import org.junit.Test;

public class EqCurveTest {

  @Test
  public void logMidpoint() {
    assertEquals(
      -3,
      new EqCurve(new double[] { 100, 10000 }, new double[] { -6, 0 }).gainAt(
        1000
      ),
      1e-9
    );
  }

  @Test
  public void retainsSourceAcrossDeviceBandLayouts() {
    EqCurve c = new EqCurve(
      new double[] { 60, 230, 910, 3600, 14000 },
      new double[] { 0, -2, -1, 0, -1 }
    );
    assertEquals(-2, c.gainAt(230), 1e-9);
    assertTrue(c.gainAt(100) > -2 && c.gainAt(100) < 0);
    assertTrue(c.gainAt(2000) > -1 && c.gainAt(2000) < 0);
  }

  @Test
  public void boundaries() {
    EqCurve c = new EqCurve(new double[] { 60, 14000 }, new double[] { -4, 2 });
    assertEquals(-4, c.gainAt(20), 0);
    assertEquals(2, c.gainAt(20000), 0);
  }

  @Test
  public void oneBand() {
    assertEquals(
      -2,
      new EqCurve(new double[] { 1000 }, new double[] { -2 }).gainAt(20),
      0
    );
  }

  @Test
  public void clampsToDeviceRange() {
    EqCurve c = new EqCurve(
      new double[] { 100, 10000 },
      new double[] { -15, 15 }
    );
    assertEquals(-1200, c.millibelsAt(100, (short) -1200, (short) 1200));
    assertEquals(1200, c.millibelsAt(10000, (short) -1200, (short) 1200));
  }

  @Test
  public void copiesInputs() {
    double[] f = { 100, 1000 },
      g = { -4, 0 };
    EqCurve c = new EqCurve(f, g);
    f[0] = 999;
    g[0] = 12;
    assertEquals(-4, c.gainAt(100), 0);
  }

  @Test(expected = IllegalArgumentException.class)
  public void rejectsNaN() {
    new EqCurve(new double[] { 100 }, new double[] { Double.NaN });
  }

  @Test(expected = IllegalArgumentException.class)
  public void rejectsUnsorted() {
    new EqCurve(new double[] { 1000, 100 }, new double[] { 0, 0 });
  }

  @Test(expected = IllegalArgumentException.class)
  public void rejectsDuplicate() {
    new EqCurve(new double[] { 100, 100 }, new double[] { 0, 0 });
  }

  @Test(expected = IllegalArgumentException.class)
  public void rejectsMismatched() {
    new EqCurve(new double[] { 100 }, new double[] { 0, 0 });
  }

  @Test(expected = IllegalArgumentException.class)
  public void rejectsNonpositiveTarget() {
    new EqCurve(new double[] { 100 }, new double[] { 0 }).gainAt(0);
  }

  @Test
  public void roundsMillibels() {
    assertEquals(
      -125,
      new EqCurve(new double[] { 100 }, new double[] { -1.25 }).millibelsAt(
        100,
        (short) -1500,
        (short) 1500
      )
    );
  }
}
