package studio.airwave;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;
import org.json.*;

public class MainActivity
  extends Activity
  implements android.hardware.display.DisplayManager.DisplayListener {

  android.hardware.display.DisplayManager displayManager;
  volatile float currentDisplayRate;
  boolean displayListenerRegistered;
  private final Handler stateHandler = new Handler(Looper.getMainLooper());
  private final Runnable stateChanged = this::queueNativeState;
  private final Runnable publishState = this::pushNativeState;
  private boolean resumed;
  private boolean pageLoaded;
  String pendingPresetExport;
  WebView web;
  FrameLayout content;
  HeadphoneStatus headphones;
  final java.util.concurrent.atomic.AtomicBoolean fetching =
    new java.util.concurrent.atomic.AtomicBoolean(false);
  volatile boolean destroyed;

  @android.annotation.SuppressLint("SetJavaScriptEnabled") // Required for bundled offline UI; remote navigation and file access are disabled.
  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    headphones = new HeadphoneStatus(this);
    headphones.setChangeListener(stateChanged);
    displayManager = getSystemService(
      android.hardware.display.DisplayManager.class
    );
    getWindow().setStatusBarColor(0xff080b10);
    getWindow().setNavigationBarColor(0xff080b10);
    content = new FrameLayout(this);
    content.setBackgroundColor(0xff080b10);
    web = new WebView(this);
    web.setBackgroundColor(0xff080b10);
    content.addView(web, new FrameLayout.LayoutParams(-1, -1));
    if (Build.VERSION.SDK_INT >= 35) {
      // Android 15 draws edge to edge. Inset the entire WebView, including fixed controls.
      content.setOnApplyWindowInsetsListener((view, insets) -> {
        int protectedEdges =
          WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
        android.graphics.Insets safe = insets.getInsets(protectedEdges);
        view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
        return insets.inset(safe.left, safe.top, safe.right, safe.bottom);
      });
    }
    // Older Android versions fit the window to the system bars and cutout by default.
    setContentView(content);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setAllowFileAccess(false);
    web.getSettings().setAllowContentAccess(false);
    web.addJavascriptInterface(new Bridge(), "Native");
    web.setWebViewClient(
      new WebViewClient() {
        @Override
        public boolean shouldOverrideUrlLoading(
          WebView view,
          WebResourceRequest request
        ) {
          return true;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
          pageLoaded = "file:///android_asset/index.html".equals(url);
          queueNativeState();
        }
      }
    );
    web.loadUrl("file:///android_asset/index.html");
  }

  String downloadPreset(String url, int limit) throws Exception {
    java.net.HttpURLConnection connection =
      (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
    try {
      connection.setConnectTimeout(10000);
      connection.setReadTimeout(15000);
      connection.setInstanceFollowRedirects(false);
      connection.setRequestProperty("User-Agent", "CurvaEQ");
      if (connection.getResponseCode() != 200) throw new java.io.IOException(
        "HTTP response"
      );
      try (
        java.io.InputStream input = connection.getInputStream();
        java.io.ByteArrayOutputStream bytes =
          new java.io.ByteArrayOutputStream()
      ) {
        byte[] buffer = new byte[4096];
        int n;
        while ((n = input.read(buffer)) != -1) {
          if (bytes.size() + n > limit) throw new java.io.IOException(
            "Source too large"
          );
          bytes.write(buffer, 0, n);
        }
        return bytes.toString("UTF-8");
      }
    } finally {
      connection.disconnect();
    }
  }

  String downloadCatalogue() throws Exception {
    JSONArray entries = new JSONArray(
        downloadPreset(
          "https://api.github.com/repos/Eustakius/equalizer-apo-editor/contents/presets/voicing?ref=57378642104098aa094bd09f1d62ce21d2dceba3",
          524288
        )
      ),
      files = new JSONArray();
    for (int i = 0; i < entries.length(); i++) {
      JSONObject e = entries.getJSONObject(i);
      String name = e.getString("name");
      if (
        !"file".equals(e.optString("type")) || !name.endsWith(".txt")
      ) continue;
      String url =
        "https://raw.githubusercontent.com/Eustakius/equalizer-apo-editor/57378642104098aa094bd09f1d62ce21d2dceba3/presets/voicing/" +
        java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20");
      if (
        !url.equals(e.optString("download_url"))
      ) throw new java.io.IOException("Unexpected source path");
      files.put(
        new JSONObject()
          .put("name", name)
          .put("text", downloadPreset(url, 65536))
      );
      if (files.toString().length() > 524288) throw new java.io.IOException(
        "Catalogue too large"
      );
    }
    return files.toString();
  }

  void transferStatus(String message) {
    runOnUiThread(() -> {
      if (!destroyed) web.evaluateJavascript(
        "window.onPresetTransferStatus(" + JSONObject.quote(message) + ")",
        null
      );
    });
  }

  private void queueNativeState() {
    stateHandler.post(() -> {
      if (destroyed || !resumed || !pageLoaded) return;
      stateHandler.removeCallbacks(publishState);
      stateHandler.postDelayed(publishState, 48);
    });
  }

  private void pushNativeState() {
    if (destroyed || !resumed || !pageLoaded) return;
    try {
      Bridge bridge = new Bridge();
      JSONObject snapshot = new JSONObject()
        .put("engine", new JSONObject(bridge.state()))
        .put("headphones", new JSONObject(headphones.state()))
        .put("localSurround", new JSONObject(bridge.surroundState()))
        .put(
          "streamingSurround",
          new JSONObject(bridge.streamingSurroundState())
        )
        .put("displayRate", currentDisplayRate);
      web.evaluateJavascript(
        "window.onNativeUpdate && window.onNativeUpdate(" + snapshot + ")",
        null
      );
    } catch (JSONException ignored) {
      // The next engine, route or permission change will provide a fresh snapshot.
    }
  }

  class Bridge {

    @JavascriptInterface
    public void requestState() {
      queueNativeState();
    }

    @JavascriptInterface
    public String deviceInfo() {
      return (
        "{\"model\":" +
        JSONObject.quote(Build.MODEL) +
        ",\"android\":" +
        JSONObject.quote(Build.VERSION.RELEASE) +
        ",\"sdk\":" +
        Build.VERSION.SDK_INT +
        "}"
      );
    }

    @JavascriptInterface
    public void streamingSurround(boolean enabled) {
      runOnUiThread(() -> {
        AudioService service = AudioService.live;
        if (service != null) service.streamingSurround.setEnabled(enabled);
      });
    }

    @JavascriptInterface
    public String streamingSurroundState() {
      if (
        Build.VERSION.SDK_INT < 33
      ) return "{\"message\":\"Streaming surround requires Android 13 or newer.\"}";
      AudioService service = AudioService.live;
      return service == null
        ? "{\"message\":\"Start the audio engine to use streaming surround.\"}"
        : service.streamingSurround.state();
    }

    @JavascriptInterface
    public void soundSettings() {
      runOnUiThread(() ->
        startActivity(
          new Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)
        )
      );
    }

    @JavascriptInterface
    public void localSurround(boolean enabled) {
      runOnUiThread(() -> {
        AudioService service = AudioService.live;
        if (service != null) service.setLocalSurround(enabled);
      });
    }

    @JavascriptInterface
    public String surroundState() {
      if (
        Build.VERSION.SDK_INT < 28
      ) return "{\"ready\":false,\"active\":false,\"message\":\"Local surround requires Android 9 or newer.\"}";
      AudioService service = AudioService.live;
      return service == null
        ? "{\"ready\":false,\"active\":false}"
        : service.surroundState();
    }

    @JavascriptInterface
    public float displayRate() {
      return currentDisplayRate;
    }

    @JavascriptInterface
    public void exportPresets(String text) {
      if (text == null || text.length() > 262144) {
        transferStatus("Backup is too large");
        return;
      }
      try {
        JSONObject data = new JSONObject(text);
        if (
          !"airwave-custom-presets".equals(data.optString("format")) ||
          data.optInt("version") != 1
        ) return;
      } catch (JSONException e) {
        return;
      }
      runOnUiThread(() -> {
        pendingPresetExport = text;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
          .setType("application/json")
          .addCategory(Intent.CATEGORY_OPENABLE)
          .putExtra(Intent.EXTRA_TITLE, "Curva-EQ-custom-presets.json");
        try {
          startActivityForResult(intent, 12);
        } catch (ActivityNotFoundException e) {
          pendingPresetExport = null;
          transferStatus("No document provider available");
        }
      });
    }

    @JavascriptInterface
    public void importPresets() {
      runOnUiThread(() -> {
        try {
          startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT)
              .setType("*/*")
              .addCategory(Intent.CATEGORY_OPENABLE),
            13
          );
        } catch (ActivityNotFoundException e) {
          transferStatus("No document provider available");
        }
      });
    }

    @JavascriptInterface
    public void appearance(String theme) {
      runOnUiThread(() -> {
        int color;
        switch (theme) {
          case "amoled":
            color = 0xff000000;
            break;
          case "noise":
            color = 0xfff5f5f5;
            break;
          case "solar":
            color = 0xfff8f9f3;
            break;
          case "glass":
            color = 0xff0b1424;
            break;
          default:
            color = 0xff080b10;
        }
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(color);
        web.setBackgroundColor(color);
        content.setBackgroundColor(color);
        if (Build.VERSION.SDK_INT >= 30) {
          WindowInsetsController controller = getWindow().getInsetsController();
          if (controller != null) {
            int mask =
              WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS |
              WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(
              ("solar".equals(theme) || "noise".equals(theme)) ? mask : 0,
              mask
            );
          }
        } else {
          int mask =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR |
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
          View decor = getWindow().getDecorView();
          decor.setSystemUiVisibility(
            (decor.getSystemUiVisibility() & ~mask) |
              (("solar".equals(theme) || "noise".equals(theme)) ? mask : 0)
          );
        }
      });
    }

    @JavascriptInterface
    public void openSource(String url) {
      runOnUiThread(() -> {
        try {
          android.net.Uri u = android.net.Uri.parse(url);
          if (
            "https".equals(u.getScheme()) && "github.com".equals(u.getHost())
          ) startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception ignored) {}
      });
    }

    @JavascriptInterface
    public void fetchMoviePresets(String scope) {
      if (!fetching.compareAndSet(false, true)) return;
      new Thread(
        () -> {
          JSONArray result = new JSONArray();
          String[][] sources = {
            {
              "easy",
              "https://raw.githubusercontent.com/gzldc/EasyEQ/5a969a8311a8ddfd62e715fd19d2af3127db5642/Sources/EasyEQCore/Preset.swift",
            },
            {
              "cinema",
              "https://raw.githubusercontent.com/Eustakius/equalizer-apo-editor/57378642104098aa094bd09f1d62ce21d2dceba3/presets/voicing/Cinematic.txt",
            },
            {
              "dialogue",
              "https://raw.githubusercontent.com/M0Rf30/easyeffects-presets/654f94b780183c2fa5c78ed002b288e15ffca20f/Movie%20Dialogue%20Boost.json",
            },
          };
          for (String[] source : sources) {
            if (!"all".equals(scope) && !source[0].equals(scope)) continue;
            JSONObject item = new JSONObject();
            java.net.HttpURLConnection connection = null;
            try {
              item.put("key", source[0]);
              item.put(
                "text",
                "cinema".equals(source[0])
                  ? downloadCatalogue()
                  : downloadPreset(source[1], 524288)
              );
            } catch (Exception e) {
              try {
                item.put("error", "Source unavailable");
              } catch (Exception ignored) {}
            } finally {
              if (connection != null) connection.disconnect();
            }
            result.put(item);
          }
          fetching.set(false);
          runOnUiThread(() -> {
            if (!destroyed) web.evaluateJavascript(
              "window.onMovieSources(" + result.toString() + ")",
              null
            );
          });
        },
        "preset-refresh"
      )
        .start();
    }

    @JavascriptInterface
    public String saved() {
      return getPreferences(0).getString("studio", "{}");
    }

    @JavascriptInterface
    public void save(String s) {
      if (s.length() < 524288) getPreferences(0)
        .edit()
        .putString("studio", s)
        .apply();
    }

    @JavascriptInterface
    public void start() {
      runOnUiThread(() -> {
        if (
          Build.VERSION.SDK_INT >= 33 &&
          checkSelfPermission("android.permission.POST_NOTIFICATIONS") !=
          android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(
          new String[] { "android.permission.POST_NOTIFICATIONS" },
          9
        );
        startForegroundService(
          new Intent(MainActivity.this, AudioService.class)
        );
      });
    }

    @JavascriptInterface
    public void stop() {
      runOnUiThread(() ->
        stopService(new Intent(MainActivity.this, AudioService.class))
      );
    }

    @JavascriptInterface
    public void mode(boolean system) {
      runOnUiThread(() -> {
        AudioService s = AudioService.live;
        if (s != null) s.setSystemMode(system);
      });
    }

    @JavascriptInterface
    public String state() {
      AudioService s = AudioService.live;
      return s == null ? "{\"running\":false}" : s.state();
    }

    @JavascriptInterface
    public String headphoneState() {
      return headphones.state();
    }

    @JavascriptInterface
    public void headphonePermission() {
      runOnUiThread(() -> {
        if (
          Build.VERSION.SDK_INT >= 31 && !headphones.allowed()
        ) requestPermissions(
          new String[] { "android.permission.BLUETOOTH_CONNECT" },
          11
        );
        else headphones.connect();
      });
    }

    @JavascriptInterface
    public void tune(String values, boolean enabled, String frequencies) {
      if (
        values == null ||
        frequencies == null ||
        values.length() > 8192 ||
        frequencies.length() > 8192
      ) return;
      runOnUiThread(() -> {
        AudioService service = AudioService.live;
        if (service != null) service.tune(values, enabled, frequencies);
      });
    }

    @JavascriptInterface
    public void pick() {
      runOnUiThread(() -> {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
          .setType("audio/*")
          .addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, 10);
      });
    }

    @JavascriptInterface
    public void playPause() {
      AudioService s = AudioService.live;
      if (s != null) s.toggle();
    }

    @JavascriptInterface
    public void bluetooth() {
      runOnUiThread(() ->
        startActivity(
          new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
        )
      );
    }
  }

  @Override
  protected void onActivityResult(int req, int result, Intent data) {
    super.onActivityResult(req, result, data);
    if (req == 12 || req == 13) {
      String export = pendingPresetExport;
      pendingPresetExport = null;
      if (result != RESULT_OK || data == null || data.getData() == null) {
        transferStatus("File selection cancelled");
        return;
      }
      android.net.Uri uri = data.getData();
      if (req == 12 && export == null) {
        transferStatus("Export interrupted; please retry");
        return;
      }
      new Thread(
        () -> {
          try {
            if (req == 12) {
              try (
                java.io.OutputStream output =
                  getContentResolver().openOutputStream(uri, "wt")
              ) {
                if (output == null) throw new java.io.IOException();
                output.write(
                  export.getBytes(java.nio.charset.StandardCharsets.UTF_8)
                );
              }
              transferStatus("Custom preset backup exported");
            } else {
              String json;
              try (
                java.io.InputStream input =
                  getContentResolver().openInputStream(uri);
                java.io.ByteArrayOutputStream output =
                  new java.io.ByteArrayOutputStream()
              ) {
                if (input == null) throw new java.io.IOException();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = input.read(buffer)) != -1) {
                  if (
                    output.size() + n > 262144
                  ) throw new java.io.IOException();
                  output.write(buffer, 0, n);
                }
                json = output.toString("UTF-8");
              }
              final String value = json;
              runOnUiThread(() -> {
                if (!destroyed) web.evaluateJavascript(
                  "window.onPresetImport(" + JSONObject.quote(value) + ")",
                  null
                );
              });
            }
          } catch (Exception e) {
            transferStatus(
              "File transfer failed; check the file and try again"
            );
          }
        },
        "preset-file"
      )
        .start();
      return;
    }
    if (
      req == 10 && result == RESULT_OK && data != null && data.getData() != null
    ) {
      startForegroundService(
        new Intent(this, AudioService.class)
          .setAction("load")
          .setData(data.getData())
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      );
    }
  }

  void updateDisplayRate() {
    Display display = Build.VERSION.SDK_INT >= 30
      ? getDisplay()
      : getWindowManager().getDefaultDisplay();
    if (display != null) currentDisplayRate = display.getRefreshRate();
    queueNativeState();
  }

  @Override
  public void onDisplayAdded(int id) {
    updateDisplayRate();
  }

  @Override
  public void onDisplayRemoved(int id) {
    updateDisplayRate();
  }

  @Override
  public void onDisplayChanged(int id) {
    updateDisplayRate();
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    AudioService.addStateListener(stateChanged);
    if (web != null) web.onResume();
    if (headphones != null) headphones.connect();
    if (displayManager != null && !displayListenerRegistered) {
      displayManager.registerDisplayListener(
        this,
        new Handler(getMainLooper())
      );
      displayListenerRegistered = true;
    }
    updateDisplayRate();
  }

  @Override
  protected void onPause() {
    resumed = false;
    AudioService.removeStateListener(stateChanged);
    stateHandler.removeCallbacksAndMessages(null);
    if (web != null) {
      web.evaluateJavascript(
        "if(window.flushLiveChanges)window.flushLiveChanges()",
        null
      );
      web.onPause();
    }
    if (displayManager != null && displayListenerRegistered) {
      displayManager.unregisterDisplayListener(this);
      displayListenerRegistered = false;
    }
    super.onPause();
  }

  @Override
  public void onRequestPermissionsResult(
    int request,
    String[] permissions,
    int[] results
  ) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == 11 && headphones != null) headphones.connect();
    queueNativeState();
  }

  @Override
  public void onDestroy() {
    destroyed = true;
    AudioService.removeStateListener(stateChanged);
    stateHandler.removeCallbacksAndMessages(null);
    headphones.close();
    web.removeJavascriptInterface("Native");
    web.destroy();
    super.onDestroy();
  }
}
