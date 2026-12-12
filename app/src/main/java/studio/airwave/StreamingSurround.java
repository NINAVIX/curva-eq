package studio.airwave;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.Virtualizer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

/** Session effects managed on the service's main thread. */
final class StreamingSurround {

  private static final int MAX_SESSIONS = 16;
  private final AudioManager audio;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final AudioAttributes media = new AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .build();
  private final Map<Integer, String> sessions = new HashMap<>();
  private final Map<Integer, Virtualizer> effects = new HashMap<>();
  private final EffectRetry retries = new EffectRetry();
  private final Runnable changed;
  private final Runnable routeCheck = this::refresh;
  private boolean enabled;
  private volatile String state;

  StreamingSurround(AudioManager audio, Runnable changed) {
    this.audio = audio;
    this.changed = changed;
    publish("Streaming surround is off.", 0);
  }

  String state() {
    return state;
  }

  void outputLost() {
    if (!enabled) return;
    releaseAll();
    publish("Waiting for Bluetooth headphone output.", 0);
  }

  void open(int id, String owner) {
    if (sessions.size() >= MAX_SESSIONS || sessions.containsKey(id)) return;
    sessions.put(id, owner);
    if (enabled) refresh();
  }

  void close(int id, String owner) {
    if (!owner.equals(sessions.get(id))) return;
    sessions.remove(id);
    retries.reset(id);
    release(effects.remove(id));
    if (enabled) refresh();
  }

  void setEnabled(boolean requested) {
    enabled = requested && supported();
    if (enabled) {
      refresh();
    } else {
      handler.removeCallbacks(routeCheck);
      releaseAll();
      publish("Streaming surround is off.", 0);
    }
  }

  private boolean supported() {
    return Build.VERSION.SDK_INT >= 33 && audio != null;
  }

  private boolean bluetoothMediaRoute() {
    if (Build.VERSION.SDK_INT < 33 || audio == null) return false;
    try {
      var devices = audio.getAudioDevicesForAttributes(media);
      return (
        !devices.isEmpty() &&
        devices
          .stream()
          .allMatch(
            device ->
              device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
              device.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET
          )
      );
    } catch (RuntimeException e) {
      return false;
    }
  }

  private void refresh() {
    handler.removeCallbacks(routeCheck);
    if (!enabled) return;
    if (bluetoothMediaRoute()) {
      for (int id : sessions.keySet()) {
        if (
          !effects.containsKey(id) &&
          (!retries.attempted(id) ||
            retries.ready(id, android.os.SystemClock.elapsedRealtime()))
        ) {
          attach(id);
        }
      }
      int active = 0;
      for (Virtualizer effect : effects.values()) {
        try {
          if (effect.hasControl() && effect.getEnabled()) active++;
        } catch (RuntimeException ignored) {}
      }
      String message = active > 0
        ? "Surround attached to " + active + " playback session(s)."
        : sessions.isEmpty()
          ? "Waiting for a compatible player. Restart playback to announce its session."
          : "The session did not accept surround. Try another player or restart playback.";
      publish(message, active);
    } else {
      releaseAll();
      publish("Waiting for Bluetooth headphone output.", 0);
    }
    if (!sessions.isEmpty()) handler.postDelayed(routeCheck, 1500);
  }

  void routeChanged() {
    if (enabled) refresh();
  }

  private void attach(int id) {
    Virtualizer effect = null;
    try {
      effect = new Virtualizer(0, id);
      if (!effect.hasControl()) throw new IllegalStateException(
        "Waiting for effect control"
      );
      if (
        effect.getEnabled() ||
        !effect.canVirtualize(
          AudioFormat.CHANNEL_OUT_STEREO,
          Virtualizer.VIRTUALIZATION_MODE_BINAURAL
        ) ||
        !effect.forceVirtualizationMode(
          Virtualizer.VIRTUALIZATION_MODE_BINAURAL
        )
      ) {
        retries.unsupported(id);
        return;
      }
      if (effect.setEnabled(true) != AudioEffect.SUCCESS) {
        throw new IllegalStateException("Effect enable failed");
      }
      final Virtualizer attached = effect;
      effect.setControlStatusListener((unused, controlled) ->
        handler.post(() -> {
          if (effects.get(id) != attached || !enabled) return;
          if (controlled) {
            try {
              attached.setEnabled(true);
            } catch (RuntimeException ignored) {
              effects.remove(id);
              release(attached);
              retries.failed(id, android.os.SystemClock.elapsedRealtime());
            }
          }
          refresh();
        })
      );
      effects.put(id, effect);
      retries.reset(id);
      effect = null;
    } catch (UnsupportedOperationException | IllegalArgumentException ignored) {
      retries.unsupported(id);
    } catch (RuntimeException ignored) {
      retries.failed(id, android.os.SystemClock.elapsedRealtime());
    } finally {
      if (effect != null) effect.release();
    }
  }

  private void releaseAll() {
    for (Virtualizer effect : effects.values()) release(effect);
    effects.clear();
    retries.clear();
  }

  private void release(Virtualizer effect) {
    if (effect == null) return;
    effect.setControlStatusListener(null);
    try {
      if (effect.hasControl()) effect.setEnabled(false);
    } catch (RuntimeException ignored) {
      // The player may have already closed its session.
    } finally {
      effect.release();
    }
  }

  private void publish(String message, int count) {
    if (!supported()) message =
      "Streaming surround requires Android 13 or newer.";
    String next =
      "{\"supported\":" +
      supported() +
      ",\"enabled\":" +
      enabled +
      ",\"count\":" +
      count +
      ",\"message\":" +
      JSONObject.quote(message) +
      "}";
    if (!next.equals(state)) {
      state = next;
      changed.run();
    }
  }
}
