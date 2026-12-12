package studio.airwave;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Virtualizer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.CopyOnWriteArraySet;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class AudioService extends Service {

  public static volatile AudioService live;
  private static final CopyOnWriteArraySet<Runnable> stateListeners =
    new CopyOnWriteArraySet<>();
  private final Handler handler = new Handler(Looper.getMainLooper());
  final Map<Integer, Equalizer> effects = new HashMap<>();
  private final Set<Integer> waitingForControl = new HashSet<>();
  private final SessionRegistry sessionsByOwner = new SessionRegistry();
  private final EffectRetry retries = new EffectRetry();
  private final Runnable retryEffects = this::recoverEffects;
  private final Runnable notifyListeners = () -> {
    for (Runnable listener : stateListeners) listener.run();
  };
  private boolean destroyed;
  volatile MediaPlayer player;
  volatile boolean prepared;
  volatile String message =
    "Start music in a compatible player, or open an audio file.";
  AudioFocusRequest focus;
  private Virtualizer localSurround;
  StreamingSurround streamingSurround;
  private String surroundMessage =
    "Open an audio file to try headphone surround.";
  private String effectError = "";
  EqCurve curve = new EqCurve(
    new double[] { 60, 230, 910, 3600, 14000 },
    new double[] { 0, 0, 0, 0, 0 }
  );
  boolean enabled = true;
  boolean systemMode;
  private boolean requestedSystemMode = true;
  short[] originalGlobalLevels;
  boolean originalGlobalEnabled;
  int[] freqs = { 60, 230, 910, 3600, 14000 };
  int low = -12;
  int high = 12;

  static void addStateListener(Runnable listener) {
    stateListeners.add(listener);
  }

  static void removeStateListener(Runnable listener) {
    stateListeners.remove(listener);
  }

  private void changed() {
    handler.removeCallbacks(notifyListeners);
    handler.postDelayed(notifyListeners, 40);
  }

  final BroadcastReceiver sessions = new BroadcastReceiver() {
    @Override
    public void onReceive(Context context, Intent intent) {
      int id = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1);
      String owner = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME);
      if (
        owner == null || owner.equals(getPackageName()) || id == localSession()
      ) return;
      int senderUid = Build.VERSION.SDK_INT >= 34 ? getSentFromUid() : -1;
      String senderPackage = Build.VERSION.SDK_INT >= 34
        ? getSentFromPackage()
        : null;
      if (!senderMatches(owner, senderUid, senderPackage)) return;
      if (
        AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION.equals(
          intent.getAction()
        )
      ) {
        if (!sessionsByOwner.open(id, owner, senderUid)) return;
        attach(id);
        streamingSurround.open(id, owner);
      } else if (
        AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION.equals(
          intent.getAction()
        )
      ) {
        if (!sessionsByOwner.close(id, owner, senderUid)) return;
        release(id);
        streamingSurround.close(id, owner);
      }
      changed();
    }
  };

  // Older broadcasts do not expose authenticated sender identity. Validate ownership when available.
  private boolean senderMatches(
    String owner,
    int senderUid,
    String senderPackage
  ) {
    if (senderPackage != null) return owner.equals(senderPackage);
    if (senderUid < 0) return true;
    String[] packages = getPackageManager().getPackagesForUid(senderUid);
    // Package visibility can hide the sender. Declared ownership is still checked by the registry.
    return packages == null || Arrays.asList(packages).contains(owner);
  }

  final BroadcastReceiver noisy = new BroadcastReceiver() {
    @Override
    public void onReceive(Context context, Intent intent) {
      if (
        !AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())
      ) return;
      streamingSurround.outputLost();
      if (player != null && prepared) {
        try {
          if (player.isPlaying()) {
            player.pause();
            abandonFocus();
            message = "Paused after audio output changed";
          }
        } catch (IllegalStateException ignored) {
          // Playback may have ended while the route changed.
        }
      }
      changed();
    }
  };

  private final AudioDeviceCallback outputChanges = new AudioDeviceCallback() {
    @Override
    public void onAudioDevicesAdded(AudioDeviceInfo[] devices) {
      outputChanged();
    }

    @Override
    public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) {
      outputChanged();
    }
  };

  private void outputChanged() {
    if (destroyed) return;
    retries.clear();
    recoverEffects();
    streamingSurround.routeChanged();
    if (localSurround != null && !hasBluetoothRoute()) clearLocalSurround();
    changed();
  }

  @Override
  public void onCreate() {
    super.onCreate();
    streamingSurround = new StreamingSurround(
      getSystemService(AudioManager.class),
      this::changed
    );
    NotificationManager notifications = getSystemService(
      NotificationManager.class
    );
    notifications.createNotificationChannel(
      new NotificationChannel(
        "audio",
        "Audio processing",
        NotificationManager.IMPORTANCE_LOW
      )
    );
    PendingIntent launch = PendingIntent.getActivity(
      this,
      0,
      new Intent(this, MainActivity.class),
      PendingIntent.FLAG_IMMUTABLE
    );
    startForeground(
      1,
      new Notification.Builder(this, "audio")
        .setContentTitle("Cuvra EQ")
        .setContentText("Audio processing controls")
        .setSmallIcon(R.drawable.ic_notification)
        .setContentIntent(launch)
        .build()
    );

    IntentFilter filter = new IntentFilter();
    filter.addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION);
    filter.addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
    registerAudioSessions(filter);
    IntentFilter noisyFilter = new IntentFilter(
      AudioManager.ACTION_AUDIO_BECOMING_NOISY
    );
    if (Build.VERSION.SDK_INT >= 33) registerReceiver(
      noisy,
      noisyFilter,
      Context.RECEIVER_NOT_EXPORTED
    );
    else registerReceiver(noisy, noisyFilter);
    restoreSettings();
    live = this;
    getSystemService(AudioManager.class).registerAudioDeviceCallback(
      outputChanges,
      handler
    );
    setSystemMode(requestedSystemMode);
    changed();
  }

  private void restoreSettings() {
    try {
      JSONObject saved = new JSONObject(
        getSharedPreferences("MainActivity", 0).getString("studio", "{}")
      );
      JSONArray values = saved.optJSONArray("sourceProcessingGains");
      JSONArray frequencies = saved.optJSONArray("sourceFreqs");
      if (
        values == null ||
        frequencies == null ||
        values.length() != frequencies.length()
      ) {
        values = saved.optJSONArray("processingGains");
        frequencies = saved.optJSONArray("freqs");
      }
      if (values == null) values = saved.optJSONArray("gains");
      if (values != null) {
        tune(
          values.toString(),
          saved.optBoolean("enabled", true),
          frequencies == null
            ? "[60,230,910,3600,14000]"
            : frequencies.toString()
        );
      }
      requestedSystemMode = saved.optBoolean("globalMode", true);
    } catch (JSONException ignored) {
      message = "Saved audio settings could not be restored";
    }
  }

  @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
  void registerAudioSessions(IntentFilter filter) {
    // External media players announce sessions through these broadcasts.
    if (Build.VERSION.SDK_INT >= 33) registerReceiver(
      sessions,
      filter,
      Context.RECEIVER_EXPORTED
    );
    else registerReceiver(sessions, filter);
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent != null && "load".equals(intent.getAction())) loadAudio(intent);
    return START_NOT_STICKY;
  }

  private void loadAudio(Intent intent) {
    clearLocalSurround();
    abandonFocus();
    int previousSession = localSession();
    prepared = false;
    if (previousSession > 0) release(previousSession);
    if (player != null) player.release();
    MediaPlayer next = new MediaPlayer();
    player = next;
    if (Build.VERSION.SDK_INT >= 28) {
      next.addOnRoutingChangedListener(
        router -> {
          if (router != player) return;
          if (!hasBluetoothRoute()) clearLocalSurround();
          changed();
        },
        handler
      );
    }
    try {
      next.setAudioAttributes(mediaAttributes());
      next.setDataSource(this, intent.getData());
      next.setOnPreparedListener(ready -> {
        if (ready != player) return;
        prepared = true;
        attach(ready.getAudioSessionId());
        startPlayback();
      });
      next.setOnCompletionListener(finished -> {
        if (finished != player) return;
        message = "Track finished";
        abandonFocus();
        changed();
      });
      next.setOnErrorListener((failed, what, extra) -> {
        if (failed == player) {
          int session = localSession();
          prepared = false;
          clearLocalSurround();
          if (session > 0) release(session);
          message = "Unable to play this file";
          abandonFocus();
          changed();
        }
        return true;
      });
      next.prepareAsync();
      message = "Loading audio...";
    } catch (Exception error) {
      prepared = false;
      next.release();
      player = null;
      message = "Could not open this audio file";
    }
    changed();
  }

  private AudioAttributes mediaAttributes() {
    return new AudioAttributes.Builder()
      .setUsage(AudioAttributes.USAGE_MEDIA)
      .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
      .build();
  }

  private int localSession() {
    if (player == null) return -1;
    try {
      return player.getAudioSessionId();
    } catch (IllegalStateException ignored) {
      return -1;
    }
  }

  private boolean hasBluetoothRoute() {
    if (Build.VERSION.SDK_INT < 28 || player == null) return false;
    AudioDeviceInfo route = player.getRoutedDevice();
    return route != null && isBluetooth(route.getType());
  }

  private boolean isBluetooth(int type) {
    return (
      type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
      (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    );
  }

  synchronized void setLocalSurround(boolean requested) {
    clearLocalSurround();
    if (!requested) return;
    if (!prepared || player == null) {
      surroundMessage = "Open an audio file to try headphone surround.";
      changed();
      return;
    }
    try {
      if (!hasBluetoothRoute()) {
        surroundMessage = "Play the file through Bluetooth headphones first.";
        changed();
        return;
      }
      localSurround = new Virtualizer(0, player.getAudioSessionId());
      int mode = Virtualizer.VIRTUALIZATION_MODE_BINAURAL;
      if (
        !localSurround.canVirtualize(AudioFormat.CHANNEL_OUT_STEREO, mode) ||
        !localSurround.forceVirtualizationMode(mode)
      ) {
        throw new UnsupportedOperationException("Binaural mode unavailable");
      }
      if (localSurround.getStrengthSupported()) localSurround.setStrength(
        (short) 450
      );
      if (localSurround.setEnabled(true) != AudioEffect.SUCCESS) {
        throw new IllegalStateException("Cannot enable surround");
      }
      surroundMessage = "Headphone surround enabled for this file.";
    } catch (RuntimeException error) {
      clearLocalSurround();
      surroundMessage = "Local surround is unavailable on this output.";
    }
    changed();
  }

  private synchronized void clearLocalSurround() {
    if (localSurround != null) {
      try {
        localSurround.setEnabled(false);
      } catch (RuntimeException ignored) {
        // The player may already have closed the effect session.
      } finally {
        localSurround.release();
        localSurround = null;
      }
    }
    surroundMessage = "Headphone surround is off.";
    changed();
  }

  synchronized String surroundState() {
    JSONObject result = new JSONObject();
    try {
      boolean active =
        prepared &&
        localSurround != null &&
        localSurround.hasControl() &&
        localSurround.getEnabled();
      result.put("ready", prepared && Build.VERSION.SDK_INT >= 28);
      result.put("active", active);
      result.put(
        "message",
        Build.VERSION.SDK_INT < 28
          ? "Local surround requires Android 9 or newer."
          : localSurround != null && !active
            ? "Headphone surround is inactive on this output."
            : surroundMessage
      );
    } catch (RuntimeException | JSONException ignored) {
      return "{\"ready\":false,\"active\":false}";
    }
    return result.toString();
  }

  synchronized void attach(int id) {
    if (
      destroyed || (systemMode && id != 0) || (id != 0 && effects.size() >= 17)
    ) return;
    Equalizer existing = effects.get(id);
    if (existing != null) return;
    Equalizer effect = null;
    try {
      effect = new Equalizer(0, id);
      int count = effect.getNumberOfBands();
      if (count < 1) throw new UnsupportedOperationException("No EQ bands");
      final Equalizer attached = effect;
      if (!effect.hasControl()) waitingForControl.add(id);
      effect.setControlStatusListener((changedEffect, controlled) ->
        handler.post(() -> {
          if (destroyed || effects.get(id) != attached) return;
          if (controlled) {
            try {
              if (
                waitingForControl.remove(id) && id == 0
              ) captureGlobalSettings(attached);
              apply(attached);
            } catch (RuntimeException error) {
              effectError = "EQ control returned; settings unavailable";
            }
          } else {
            waitingForControl.add(id);
          }
          changed();
        })
      );
      if (id == 0) captureGlobalSettings(effect);
      if (effects.isEmpty() || id == 0) {
        freqs = new int[count];
        for (short band = 0; band < count; band++) freqs[band] =
          effect.getCenterFreq(band) / 1000;
        short[] range = effect.getBandLevelRange();
        low = range[0] / 100;
        high = range[1] / 100;
      }
      effects.put(id, effect);
      effect = null;
      retries.reset(id);
      effectError = "";
      apply(attached);
    } catch (UnsupportedOperationException | IllegalArgumentException error) {
      retries.unsupported(id);
      effectError = "EQ is unsupported for this audio session";
    } catch (RuntimeException error) {
      retries.failed(id, SystemClock.elapsedRealtime());
      effectError = "EQ temporarily unavailable; retrying when possible";
    } finally {
      if (effect != null) {
        waitingForControl.remove(id);
        effect.release();
      }
    }
    scheduleRecovery();
    changed();
  }

  private void captureGlobalSettings(Equalizer effect) {
    if (!effect.hasControl()) {
      originalGlobalLevels = null;
      return;
    }
    int count = effect.getNumberOfBands();
    short[] levels = new short[count];
    for (short band = 0; band < count; band++) levels[band] =
      effect.getBandLevel(band);
    originalGlobalLevels = levels;
    originalGlobalEnabled = effect.getEnabled();
  }

  synchronized void release(int id) {
    retries.reset(id);
    waitingForControl.remove(id);
    Equalizer effect = effects.remove(id);
    if (effect == null) return;
    effect.setControlStatusListener(null);
    if (id == 0 && originalGlobalLevels != null) {
      try {
        if (effect.hasControl()) {
          for (short band = 0; band < originalGlobalLevels.length; band++) {
            effect.setBandLevel(band, originalGlobalLevels[band]);
          }
          effect.setEnabled(originalGlobalEnabled);
        }
      } catch (RuntimeException ignored) {
        // Restore only while the global effect is still owned by this app.
      }
    }
    effect.release();
    if (id == 0) originalGlobalLevels = null;
    changed();
  }

  synchronized void setSystemMode(boolean requested) {
    requestedSystemMode = requested;
    for (int id : new ArrayList<>(effects.keySet())) release(id);
    retries.clear();
    systemMode = false;
    if (requested) {
      attach(0);
      systemMode = effects.containsKey(0);
    }
    if (!systemMode) attachKnownSessions();
    changed();
  }

  private void attachKnownSessions() {
    int local = localSession();
    if (prepared && local > 0) attachIfDue(local);
    for (int session : sessionsByOwner.snapshot().keySet())
      attachIfDue(session);
  }

  private void attachIfDue(int session) {
    if (
      !effects.containsKey(session) &&
      (!retries.attempted(session) ||
        retries.ready(session, SystemClock.elapsedRealtime()))
    ) {
      attach(session);
    }
  }

  private synchronized void recoverEffects() {
    if (destroyed) return;
    if (requestedSystemMode && !systemMode) {
      attachIfDue(0);
      if (effects.containsKey(0)) {
        for (int id : new ArrayList<>(effects.keySet()))
          if (id != 0) release(id);
        systemMode = true;
      }
    }
    if (!systemMode) attachKnownSessions();
    scheduleRecovery();
    changed();
  }

  private void scheduleRecovery() {
    handler.removeCallbacks(retryEffects);
    long delay = retries.nextDelay(SystemClock.elapsedRealtime());
    if (!destroyed && delay >= 0) handler.postDelayed(retryEffects, delay);
  }

  synchronized void apply(Equalizer effect) {
    try {
      if (!effect.hasControl()) return;
      short[] range = effect.getBandLevelRange();
      for (short band = 0; band < effect.getNumberOfBands(); band++) {
        short value = curve.millibelsAt(
          effect.getCenterFreq(band) / 1000.0,
          range[0],
          range[1]
        );
        effect.setBandLevel(band, value);
      }
      if (effect.setEnabled(enabled) != AudioEffect.SUCCESS) {
        throw new IllegalStateException("Enable rejected");
      }
      effectError = "";
    } catch (RuntimeException error) {
      effectError = "Audio engine rejected settings";
    }
    changed();
  }

  public synchronized void tune(
    String values,
    boolean requestedEnabled,
    String frequencies
  ) {
    try {
      JSONArray gains = new JSONArray(values);
      JSONArray bands = new JSONArray(frequencies);
      if (
        gains.length() != bands.length() ||
        gains.length() < 1 ||
        gains.length() > 64
      ) return;
      double[] next = new double[gains.length()];
      double[] source = new double[bands.length()];
      for (int index = 0; index < next.length; index++) {
        next[index] = gains.getDouble(index);
        source[index] = bands.getDouble(index);
      }
      curve = new EqCurve(source, next);
      enabled = requestedEnabled;
      for (Equalizer effect : effects.values()) apply(effect);
      changed();
    } catch (JSONException | IllegalArgumentException ignored) {
      effectError = "Invalid EQ settings";
      changed();
    }
  }

  void abandonFocus() {
    if (focus != null) getSystemService(
      AudioManager.class
    ).abandonAudioFocusRequest(focus);
  }

  void startPlayback() {
    if (player == null || !prepared) return;
    if (focus == null) {
      focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(mediaAttributes())
        .setOnAudioFocusChangeListener(
          change -> {
            if (change >= 0 || player == null || !prepared) return;
            try {
              player.pause();
              message = "Paused for another audio source";
              changed();
            } catch (IllegalStateException ignored) {
              // The file may have ended while focus was changing.
            }
          },
          handler
        )
        .build();
    }
    try {
      int result = getSystemService(AudioManager.class).requestAudioFocus(
        focus
      );
      if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
        player.start();
        message = "Playing local audio";
      } else {
        message = "Audio focus unavailable; try again";
      }
    } catch (IllegalStateException error) {
      prepared = false;
      message = "Playback unavailable; reopen the audio file";
    }
    changed();
  }

  public void toggle() {
    handler.post(() -> {
      if (player == null || !prepared) return;
      try {
        if (player.isPlaying()) {
          player.pause();
          abandonFocus();
          message = "Local audio paused";
          changed();
        } else startPlayback();
      } catch (IllegalStateException ignored) {
        message = "Reopen the audio file";
        changed();
      }
    });
  }

  private String effectStatus(boolean active) {
    if (!effectError.isEmpty()) return effectError;
    if (!enabled) return "EQ bypassed";
    if (
      active && systemMode
    ) return "Output EQ enabled; browser coverage unverified";
    if (active) return "Session EQ enabled";
    if (!effects.isEmpty()) return "Waiting for EQ control";
    return "Waiting for an audio session";
  }

  synchronized String state() {
    JSONObject result = new JSONObject();
    try {
      boolean playing = false;
      if (prepared && player != null) playing = player.isPlaying();
      boolean active = false;
      for (Equalizer effect : effects.values()) {
        try {
          active |= effect.hasControl() && effect.getEnabled();
        } catch (RuntimeException ignored) {
          // An audio engine can disappear while Android changes its output.
        }
      }
      result
        .put("running", true)
        .put("systemMode", systemMode)
        .put("requestedSystemMode", requestedSystemMode)
        .put("sessions", effects.size())
        .put("message", message)
        .put("freqs", new JSONArray(freqs))
        .put("low", low)
        .put("high", high)
        .put("playing", playing)
        .put("active", active)
        .put("effectStatus", effectStatus(active))
        .put(
          "modeStatus",
          requestedSystemMode && !systemMode
            ? "System-wide requested; using session fallback"
            : systemMode
              ? "Shared output"
              : "Player sessions"
        );
      addRoute(result);
    } catch (RuntimeException | JSONException ignored) {
      return "{\"running\":true,\"message\":\"Audio state temporarily unavailable\"}";
    }
    return result.toString();
  }

  private void addRoute(JSONObject result) throws JSONException {
    if (prepared && player != null && Build.VERSION.SDK_INT >= 28) {
      AudioDeviceInfo route = player.getRoutedDevice();
      if (route != null) {
        result
          .put("route", route.getProductName().toString())
          .put("routeScope", "Local player output");
        return;
      }
    }
    AudioManager audio = getSystemService(AudioManager.class);
    if (Build.VERSION.SDK_INT >= 33) {
      try {
        var devices = audio.getAudioDevicesForAttributes(mediaAttributes());
        if (!devices.isEmpty()) {
          StringJoiner names = new StringJoiner(", ");
          for (var device : devices)
            names.add(device.getProductName().toString());
          result
            .put("route", names.toString())
            .put(
              "routeScope",
              "Android media route; browser playback unverified"
            );
          return;
        }
      } catch (RuntimeException ignored) {
        // Device-specific routing APIs may be unavailable.
      }
    }
    StringJoiner names = new StringJoiner(", ");
    for (AudioDeviceInfo device : audio.getDevices(
      AudioManager.GET_DEVICES_OUTPUTS
    )) {
      if (isBluetooth(device.getType())) names.add(
        device.getProductName().toString()
      );
    }
    result
      .put(
        "route",
        names.length() == 0 ? "Playback output unverified" : names.toString()
      )
      .put(
        "routeScope",
        "Available Bluetooth outputs; playback route unverified"
      );
  }

  @Override
  public void onDestroy() {
    destroyed = true;
    getSystemService(AudioManager.class).unregisterAudioDeviceCallback(
      outputChanges
    );
    unregisterReceiver(sessions);
    unregisterReceiver(noisy);
    streamingSurround.setEnabled(false);
    abandonFocus();
    synchronized (this) {
      clearLocalSurround();
      for (int id : new ArrayList<>(effects.keySet())) release(id);
      if (player != null) player.release();
    }
    handler.removeCallbacksAndMessages(null);
    live = null;
    for (Runnable listener : stateListeners) listener.run();
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }
}
