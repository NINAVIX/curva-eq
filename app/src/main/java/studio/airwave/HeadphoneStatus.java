package studio.airwave;

import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Connection status and best-effort cached / broadcast headset battery reports. */
final class HeadphoneStatus {

  final Context context;
  BluetoothAdapter adapter;
  final Map<Integer, BluetoothProfile> profiles = new LinkedHashMap<>();
  final Set<Integer> requestedProfiles = new HashSet<>();
  String cachedState = "";
  long cachedAt;
  boolean cachedPermission;
  boolean registered, closed;
  final Map<String, Integer> batteries = new HashMap<>();

  HeadphoneStatus(Context c) {
    context = c;
    BluetoothManager m = c.getSystemService(BluetoothManager.class);
    adapter = m == null ? null : m.getAdapter();
  }

  private Runnable changed = () -> {};

  synchronized void setChangeListener(Runnable listener) {
    changed = listener;
  }

  boolean allowed() {
    return (
      Build.VERSION.SDK_INT < 31 ||
      context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") ==
      PackageManager.PERMISSION_GRANTED
    );
  }

  int battery(BluetoothDevice device) {
    // No hidden-API exemptions: a blocked or absent getter falls back to reports.
    try {
      Object value = device
        .getClass()
        .getMethod("getBatteryLevel")
        .invoke(device);
      if (value instanceof Integer) {
        int level = (Integer) value;
        if (level >= 0 && level <= 100) {
          batteries.put(device.getAddress(), level);
          return level;
        }
      }
    } catch (
      ReflectiveOperationException
      | SecurityException
      | LinkageError ignored
    ) {}
    return batteries.getOrDefault(device.getAddress(), -1);
  }

  final BluetoothProfile.ServiceListener listener =
    new BluetoothProfile.ServiceListener() {
      public void onServiceConnected(int p, BluetoothProfile proxy) {
        synchronized (HeadphoneStatus.this) {
          cachedAt = 0;
          changed.run();
          if (closed) {
            adapter.closeProfileProxy(p, proxy);
            return;
          }
          profiles.put(p, proxy);
        }
      }

      public void onServiceDisconnected(int p) {
        synchronized (HeadphoneStatus.this) {
          cachedAt = 0;
          changed.run();
          profiles.remove(p);
          requestedProfiles.remove(p);
        }
      }
    };
  final BroadcastReceiver receiver = new BroadcastReceiver() {
    public void onReceive(Context c, Intent i) {
      synchronized (HeadphoneStatus.this) {
        cachedAt = 0;
        changed.run();
        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (d == null || !allowed()) return;
        String address = d.getAddress();
        if (
          !"android.bluetooth.device.action.BATTERY_LEVEL_CHANGED".equals(
            i.getAction()
          )
        ) {
          if (
            i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) ==
            BluetoothProfile.STATE_DISCONNECTED
          ) batteries.remove(address);
          return;
        }
        int level = i.getIntExtra(
          "android.bluetooth.device.extra.BATTERY_LEVEL",
          -1
        );
        if (level >= 0 && level <= 100) batteries.put(address, level);
        else batteries.remove(address);
      }
    }
  };

  synchronized void connect() {
    if (closed || adapter == null || !allowed()) return;
    try {
      if (!registered) {
        IntentFilter f = new IntentFilter(
          "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        );
        f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
          f.addAction(
            BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED
          );
          context.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
        } else context.registerReceiver(receiver, f);
        registered = true;
      }
      requestProfile(BluetoothProfile.A2DP);
      if (Build.VERSION.SDK_INT >= 33) requestProfile(
        BluetoothProfile.LE_AUDIO
      );
    } catch (SecurityException ignored) {}
  }

  private void requestProfile(int id) {
    if (
      !requestedProfiles.contains(id) &&
      adapter.getProfileProxy(context, listener, id)
    ) requestedProfiles.add(id);
  }

  synchronized String state() {
    long now = android.os.SystemClock.elapsedRealtime();
    boolean permission = allowed();
    if (
      !cachedState.isEmpty() &&
      cachedAt != 0 &&
      now - cachedAt < 3000 &&
      permission == cachedPermission
    ) return cachedState;
    JSONObject o = new JSONObject();
    try {
      o.put("permission", allowed());
      o.put("connected", false);
      o.put("battery", -1);
      if (!allowed()) o.put("status", "Allow Bluetooth access");
      else if (adapter == null) o.put("status", "Bluetooth unavailable");
      else if (!adapter.isEnabled()) {
        o.put("status", "Bluetooth off");
        batteries.clear();
      } else if (profiles.isEmpty()) o.put("status", "Checking connection…");
      else {
        o.put("status", "No Airwave Max connected");
        JSONArray devices = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (BluetoothProfile profile : profiles.values())
          for (BluetoothDevice device : profile.getConnectedDevices()) {
            if (!allowed()) break;
            String name = device.getName();
            String model = AirwaveModel.fromBluetoothName(name);
            if (model == null || !seen.add(device.getAddress())) continue;
            JSONObject item = new JSONObject()
              .put("name", name)
              .put("model", model)
              .put("battery", battery(device));
            devices.put(item);
            if (devices.length() == 1) {
              o
                .put("connected", true)
                .put("status", "Connected")
                .put("name", name)
                .put("model", model)
                .put("battery", item.getInt("battery"));
            }
          }
        o.put("devices", devices);
      }
    } catch (SecurityException denied) {
      try {
        o.put("permission", false);
        o.put("connected", false);
        o.put("battery", -1);
        o.put("status", "Allow Bluetooth access");
      } catch (Exception ignored) {}
    } catch (Exception e) {
      try {
        o.put("status", "Connection unavailable");
      } catch (Exception ignored) {}
    }
    cachedState = o.toString();
    cachedPermission = permission;
    cachedAt = now;
    return cachedState;
  }

  synchronized void close() {
    closed = true;
    changed = () -> {};
    if (registered) context.unregisterReceiver(receiver);
    if (adapter != null) for (Map.Entry<
      Integer,
      BluetoothProfile
    > entry : profiles.entrySet())
      adapter.closeProfileProxy(entry.getKey(), entry.getValue());
    profiles.clear();
    batteries.clear();
  }
}
