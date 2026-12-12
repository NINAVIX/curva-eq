package studio.airwave;

/** A requested EQ curve retains its source frequencies when device bands change. */
final class EqCurve {

  private final double[] frequencies, gains;

  EqCurve(double[] frequencies, double[] gains) {
    if (
      frequencies == null ||
      gains == null ||
      frequencies.length != gains.length ||
      gains.length < 1 ||
      gains.length > 64
    ) throw new IllegalArgumentException("Invalid band count");
    this.frequencies = frequencies.clone();
    this.gains = gains.clone();
    for (int i = 0; i < gains.length; i++) {
      if (
        !Double.isFinite(frequencies[i]) ||
        frequencies[i] <= 0 ||
        (i > 0 && frequencies[i] <= frequencies[i - 1]) ||
        !Double.isFinite(gains[i])
      ) throw new IllegalArgumentException("Invalid EQ data");
      this.gains[i] = Math.max(-15, Math.min(15, gains[i]));
    }
  }

  double gainAt(double frequency) {
    if (
      !Double.isFinite(frequency) || frequency <= 0
    ) throw new IllegalArgumentException("Invalid target frequency");
    if (frequency <= frequencies[0]) return gains[0];
    int last = gains.length - 1;
    if (frequency >= frequencies[last]) return gains[last];
    int left = 0;
    while (left < last - 1 && frequencies[left + 1] < frequency) left++;
    double t =
      Math.log(frequency / frequencies[left]) /
      Math.log(frequencies[left + 1] / frequencies[left]);
    return gains[left] + (gains[left + 1] - gains[left]) * t;
  }

  short millibelsAt(double frequency, short minimum, short maximum) {
    return (short) Math.max(
      minimum,
      Math.min(maximum, Math.round(gainAt(frequency) * 100))
    );
  }
}
