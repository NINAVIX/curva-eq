package studio.airwave;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class AirwaveModelTest {

  @Test
  public void recognizesSeriesNamesAndRetailSuffixes() {
    for (String model : new String[] { "2", "3", "4", "5", "6", "XR" }) {
      assertEquals(
        "Airwave Max " + model,
        AirwaveModel.fromBluetoothName(
          "Noise AirWave Max-" + model + " Wireless Headphone"
        )
      );
    }
    assertEquals(
      "Airwave Max",
      AirwaveModel.fromBluetoothName("Noise Airwave Max")
    );
    assertEquals(
      "Airwave Max 5",
      AirwaveModel.fromBluetoothName("AirwaveMax5 Calm White")
    );
  }

  @Test
  public void ignoresUnrelatedDevices() {
    assertNull(AirwaveModel.fromBluetoothName(null));
    assertNull(AirwaveModel.fromBluetoothName("Noise Master Buds Max"));
    assertNull(AirwaveModel.fromBluetoothName("Noise Airwave Max 50"));
    assertNull(AirwaveModel.fromBluetoothName("Noise Airwave Maximum"));
  }
}
