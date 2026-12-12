package studio.airwave;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AirwaveModel {

  private static final Pattern MODEL = Pattern.compile(
    "^(?:noise)?airwavemax(\\d+|xr)?"
  );

  private AirwaveModel() {}

  static String fromBluetoothName(String name) {
    if (name == null) return null;
    String compact = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    Matcher match = MODEL.matcher(compact);
    if (
      !match.find() ||
      compact.startsWith("airwavemaximum") ||
      compact.startsWith("noiseairwavemaximum")
    ) return null;
    String suffix = match.group(1);
    if (suffix == null) return "Airwave Max";
    if ("xr".equals(suffix)) return "Airwave Max XR";
    if (
      suffix.length() == 1 && suffix.charAt(0) >= '2' && suffix.charAt(0) <= '6'
    ) {
      return "Airwave Max " + suffix;
    }
    return null;
  }
}
