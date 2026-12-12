const path = require("path"),
  fs = require("fs"),
  assert = require("assert"),
  { JSDOM, VirtualConsole } = require("jsdom");
const html = fs.readFileSync(
  path.join(__dirname, "../app/src/main/assets/index.html"),
  "utf8",
);
let checks = 0;
function ok(value, message) {
  assert(value, message);
  checks++;
}
function launch(saved, options = {}) {
  const frameQueue = new Map();
  let nextFrame = 1,
    frameTime = 0;
  const errors = [],
    vc = new VirtualConsole();
  vc.on("jsdomError", (e) => {
    if (!e.message.includes("Could not parse CSS")) errors.push(e.message);
  });
  let nativeSaved =
    typeof saved === "string" ? saved : JSON.stringify(saved ?? {});
  const calls = [];
  const dom = new JSDOM(html, {
    pretendToBeVisual: true,
    url: "https://airwave.test/",
    runScripts: "dangerously",
    virtualConsole: vc,
    beforeParse(w) {
      if (options.manualFrames) {
        Object.defineProperty(w.performance, "now", { value: () => frameTime });
        w.requestAnimationFrame = (cb) => {
          const id = nextFrame++;
          frameQueue.set(id, cb);
          return id;
        };
        w.cancelAnimationFrame = (id) => frameQueue.delete(id);
      }
      w.HTMLDialogElement.prototype.showModal = function () {
        this.open = true;
      };
      w.HTMLDialogElement.prototype.close = function () {
        this.open = false;
      };
      if (saved !== undefined) w.localStorage.setItem("airwave", nativeSaved);
      if (options.native)
        w.Native = {
          saved: () => nativeSaved,
          save: (s) => (nativeSaved = s),
          appearance: (t) => calls.push(["theme", t]),
          headphoneState: () =>
            JSON.stringify({ connected: false, permission: true }),
          state: () => JSON.stringify(options.state || { running: false }),
          tune: (...args) => calls.push(["tune", ...args]),
          fetchMoviePresets: (s) => calls.push(["fetch", s]),
          mode: (v) => calls.push(["mode", v]),
        };
      if (options.push) {
        w.Native.requestState = () => calls.push(["requestState"]);
        const interval = w.setInterval.bind(w);
        w.setInterval = (...args) => {
          calls.push(["interval"]);
          return interval(...args);
        };
      }
    },
  });
  if (!options.manualFrames) {
    const dispatch = dom.window.EventTarget.prototype.dispatchEvent;
    dom.window.EventTarget.prototype.dispatchEvent = function (event) {
      const result = dispatch.call(this, event);
      if (event.type === "input") dom.window.flushLiveChanges();
      return result;
    };
  }
  return {
    stepFrame: (t) => {
      frameTime = t;
      const current = [...frameQueue.values()];
      frameQueue.clear();
      for (const cb of current) cb(t);
    },
    pendingFrames: () => frameQueue.size,
    dom,
    w: dom.window,
    $: (id) => dom.window.document.getElementById(id),
    errors,
    calls,
    saved: () =>
      JSON.parse(
        options.native
          ? nativeSaved
          : dom.window.localStorage.getItem("airwave") || "{}",
      ),
    close: () => dom.window.close(),
  };
}
async function run() {
  for (const broken of [
    "null",
    "[]",
    '"bad"',
    "{bad",
    JSON.stringify({ freqs: [0, 0], gains: [null, "x"], custom: [null, {}] }),
  ]) {
    const a = launch(broken);
    ok(
      !a.errors.length,
      "Corrupt saved state must not stop startup: " + broken + " " + a.errors,
    );
    ok(a.$("bands").children.length > 0, "Bands remain usable");
    a.close();
  }
  let a = launch();
  ok(!a.errors.length, "Fresh launch: " + a.errors);
  ok(a.$("movieSelect").options.length === 54, "Full library has 53 choices");
  ok(
    a.$("movieSelectTrigger").textContent.includes("Balanced"),
    "Visible picker initialized",
  );
  for (const t of ["noise", "amoled", "glass", "solar"]) {
    a.w.document.querySelector('[data-theme-choice="' + t + '"]').click();
    ok(a.w.document.documentElement.dataset.theme === t, "Theme " + t);
  }
  a.w.document.querySelector('[data-theme-choice="glass"]').click();
  const glass = a.saved().glass;
  a.$("power").click();
  ok(a.saved().glass === glass, "EQ bypass leaves glass preference intact");
  a.$("movieSelectTrigger").click();
  ok(a.$("pickerSheet").open, "Movie sheet opens");
  ok(a.$("pickerOptions").children.length === 53, "Sheet has all presets");
  a.$("pickerOptions").children[4].click();
  ok(!a.$("pickerSheet").open, "Choosing closes sheet");
  ok(a.saved().selected === "Music · Rock", "Movie preset applied");
  ok(
    a.$("movieSelectTrigger").getAttribute("aria-expanded") === "false",
    "Picker accessible state reset",
  );
  const slider = a.$("band1");
  slider.value = "-1.5";
  slider.dispatchEvent(new a.w.Event("input"));
  ok(a.saved().gains[1] === -1.5, "Slider updates actual saved gain");
  ok(
    slider.getAttribute("aria-valuetext") === "-1.5 dB",
    "Slider accessible output",
  );
  a.$("save").click();
  a.$("presetName").value = "My <night> mix";
  a.$("nameForm").dispatchEvent(new a.w.Event("submit", { cancelable: true }));
  ok(a.saved().custom.length === 1, "Custom preset stored");
  ok(
    !a.$("customList").querySelector("night"),
    "Preset names are rendered as text",
  );
  const stored = a.saved();
  a.close();
  a = launch(stored);
  ok(!a.errors.length, "Relaunch");
  ok(
    a.saved().custom[0].name === "My <night> mix",
    "Custom preset survives restart",
  );
  a.$("customList").querySelector('button[aria-label^="Delete"]').click();
  ok(a.saved().custom.length === 0, "Deletion persists");
  const raw = {
    easy: fs.readFileSync(
      path.join(__dirname, "fixtures/EasyEQ.swift"),
      "utf8",
    ),
    cinema: fs.readFileSync(path.join(__dirname, "fixtures/apo.json"), "utf8"),
    dialogue: fs.readFileSync(
      path.join(__dirname, "fixtures/Movie Dialogue Boost.json"),
      "utf8",
    ),
  };
  a.w.onMovieSources(Object.entries(raw).map(([key, text]) => ({ key, text })));
  ok(
    a.saved().movieLibrary.length === 20,
    "Online sources produce all 20 published curves",
  );
  const cached = JSON.stringify(a.saved().movieLibrary);
  a.w.onMovieSources([
    { key: "easy", text: "INVALID" },
    { key: "dialogue", error: "offline" },
  ]);
  ok(
    JSON.stringify(a.saved().movieLibrary) === cached,
    "Invalid/offline fetch retains cached presets",
  );
  a.$("restoreMovies").click();
  ok(a.$("fetchStatus").textContent.includes("restored"), "Bundled restore");
  a.close();
  a = launch(
    { gains: [0, -2, -1, 0, 0], freqs: [60, 230, 910, 3600, 14000] },
    {
      native: true,
      state: {
        running: true,
        freqs: [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000],
        low: -12,
        high: 12,
        sessions: 1,
        active: true,
      },
    },
  );
  ok(!a.errors.length, "Native bridge launch " + a.errors);
  const tune = a.calls.find((c) => c[0] === "tune");
  ok(
    tune && tune.length === 4,
    "Native tune includes gain and frequency arrays",
  );
  ok(
    JSON.parse(tune[1]).length === JSON.parse(tune[3]).length,
    "Frequency/gain counts match",
  );
  ok(a.$("bands").children.length === 10, "Engine band layout shown");
  ok(
    a.$("globalMode").getAttribute("aria-checked") === "true",
    "System mode defaults on",
  );
  const beforeMode = JSON.stringify(a.saved().gains);
  a.$("globalMode").click();
  ok(
    a.calls.some((c) => c[0] === "mode" && c[1] === false),
    "Mode switch reaches native service",
  );
  ok(a.saved().globalMode === false, "Mode choice persists");
  ok(
    JSON.stringify(a.saved().gains) === beforeMode,
    "Mode switch preserves EQ curve",
  );
  a.$("fetchSource").value = "cinema";
  a.$("fetchMovies").click();
  ok(
    a.calls.some((c) => c[0] === "fetch" && c[1] === "cinema"),
    "Scoped native fetch",
  );
  a.close();
  a = launch(
    { globalMode: true },
    {
      native: true,
      state: { running: true, systemMode: false, requestedSystemMode: true },
    },
  );
  ok(
    a.$("globalMode").getAttribute("aria-checked") === "true" &&
      a.saved().globalMode === true,
    "Fallback preserves the requested global preference",
  );
  ok(
    !a.calls.some((c) => c[0] === "mode"),
    "Fallback does not cause a mode retry loop",
  );
  a.close();
  a = launch();
  let requests = 0;
  const beforeFetch = JSON.stringify(a.w.eval("movieLibrary"));
  a.w.AbortController = AbortController;
  a.w.fetch = async () => {
    requests++;
    throw Error("offline");
  };
  await a.$("fetchMovies").onclick();
  ok(requests === 3, "All three online sources attempted");
  ok(!a.$("fetchMovies").disabled, "Fetch button recovers from offline errors");
  ok(
    a.$("fetchStatus").textContent.includes("cached library kept"),
    "Offline message truthful",
  );
  ok(
    JSON.stringify(a.w.eval("movieLibrary")) === beforeFetch,
    "Offline refresh does not erase presets",
  );
  a.$("fetchSource").value = "easy";
  a.w.fetch = async () => ({ ok: true, text: async () => raw.easy });
  await a.$("fetchMovies").onclick();
  ok(
    a.$("fetchStatus").textContent.includes("Updated 10"),
    "Scoped EasyEQ fetch updates ten curves",
  );
  a.w.fetch = async () => ({ ok: true, text: async () => "{bad data" });
  await a.$("fetchMovies").onclick();
  ok(
    !a.$("fetchMovies").disabled,
    "Malformed response does not lock fetch button",
  );

  a.$("fetchSource").value = "cinema";
  const files = JSON.parse(raw.cinema);
  let catalogueRequests = 0;
  a.w.fetch = async (url) => {
    catalogueRequests++;
    if (url.includes("api.github.com"))
      return {
        ok: true,
        text: async () =>
          JSON.stringify(
            files.map((f) => ({
              name: f.name,
              type: "file",
              download_url:
                "https://raw.githubusercontent.com/Eustakius/equalizer-apo-editor/57378642104098aa094bd09f1d62ce21d2dceba3/presets/voicing/" +
                encodeURIComponent(f.name),
            })),
          ),
      };
    const f = files.find((f) => url.endsWith(encodeURIComponent(f.name)));
    if (!f) throw Error("Unknown path");
    return { ok: true, text: async () => f.text };
  };
  await a.$("fetchMovies").onclick();
  ok(catalogueRequests === 10, "Catalogue discovery downloads every entry");
  ok(
    a.$("fetchStatus").textContent.includes("Updated 9"),
    "Complete live-shaped catalogue updates",
  );
  const safeCache = JSON.stringify(a.w.eval("movieLibrary"));
  a.w.fetch = async () => ({
    ok: true,
    text: async () =>
      JSON.stringify([
        {
          name: "Wrong.txt",
          type: "file",
          download_url: "https://example.com/Wrong.txt",
        },
      ]),
  });
  await a.$("fetchMovies").onclick();
  ok(
    JSON.stringify(a.w.eval("movieLibrary")) === safeCache,
    "Unexpected catalogue download host rejected",
  );
  ok(!a.$("fetchMovies").disabled, "Rejected URL releases fetch control");
  for (const genre of [
    "movies",
    "music",
    "podcasts",
    "gaming",
    "night",
    "reference",
    "all",
  ]) {
    const before = JSON.stringify(a.w.eval("gains"));
    a.$("genreSelect").value = genre;
    a.$("genreSelect").dispatchEvent(
      new a.w.Event("change", { bubbles: true }),
    );
    ok(a.$("movieSelect").options.length > 1, "Category populated " + genre);
    ok(a.saved().genre === genre, "Category persists " + genre);
    ok(
      JSON.stringify(a.w.eval("gains")) === before,
      "Filtering preserves sound " + genre,
    );
    const rows = a.w
      .eval("libraryRows()")
      .filter(
        (p) =>
          genre === "all" ||
          (p.category ? [p.category] : a.w.eval("categories")(p)).includes(
            genre,
          ),
      );
    ok(
      a.$("movieSelect").options.length === rows.length + 1,
      "Only matching choices " + genre,
    );
  }
  a.$("genreSelectTrigger").click();
  ok(
    a.$("pickerOptions").children.length === 7,
    "Category sheet includes all choices",
  );
  a.$("pickerOptions").children[2].click();
  ok(a.saved().genre === "music", "Category sheet selection works");
  const old = a.saved();
  a.close();
  a = launch(old);
  ok(
    a.$("genreSelect").value === "music",
    "Selected category survives restart",
  );
  a.w.eval(
    "choose('Music · Detail',[0,-1.5,-.5,0,-.5],[60,230,910,3600,14000])",
  );
  ok(
    a.saved().gains.every((g) => g >= -1.5 && g <= 0),
    "Detail preset has mild gain cuts",
  );
  const extra = JSON.parse(raw.cinema);
  extra.push({
    name: "New Music.txt",
    text: "Preamp: 0 dB\nFilter 1: ON PK Fc 1000 Hz Gain -1 dB Q 1",
  });
  a.w.onMovieSources([{ key: "cinema", text: JSON.stringify(extra) }]);
  ok(
    a.saved().movieLibrary.length === 21,
    "New online entry is added beyond bundled count",
  );
  const expanded = a.saved();
  a.close();
  a = launch(expanded);
  ok(
    a.w.eval("movieLibrary.length") === 21,
    "Discovered entries survive restart",
  );
  const beforeInvalid = JSON.stringify(a.w.eval("movieLibrary"));
  a.w.onMovieSources([
    {
      key: "cinema",
      text: JSON.stringify([
        { name: "Bad.txt", text: "Filter 1: ON BAD Fc 1 Hz" },
      ]),
    },
  ]);
  ok(
    JSON.stringify(a.w.eval("movieLibrary")) === beforeInvalid,
    "Unsupported catalogue keeps cache",
  );
  a.$("restoreMovies").click();
  ok(
    a.w.eval("movieLibrary.length") === 20,
    "Restore replaces expanded catalogue",
  );
  a.close();
  a = launch();
  a.$("movieSelectTrigger").click();
  a.$("closePicker").click();
  ok(
    a.$("movieSelectTrigger").getAttribute("aria-expanded") === "false",
    "Dismiss resets picker accessibility state",
  );
  a.$("movieSelectTrigger").click();
  a.$("pickerSheet").dispatchEvent(new a.w.Event("cancel"));
  ok(
    a.$("movieSelectTrigger").getAttribute("aria-expanded") === "false",
    "Escape/cancel resets picker state",
  );
  a.$("pickerSheet").close();
  a.w.document.querySelector('[data-theme-choice="solar"]').click();
  const enabledBefore = a.saved().enabled;
  for (let i = 0; i < 20; i++)
    a.w.document.querySelectorAll("[data-theme-choice]")[i % 4].click();
  ok(
    a.saved().enabled === enabledBefore,
    "Repeated appearance changes preserve audio state",
  );
  a.close();

  a = launch();
  ok(
    !a.w.document.querySelector(".liquid-scene"),
    "Background ring layer removed",
  );
  ok(a.$("glassTransparency").value === "65", "Default transparency");
  ok(!a.$("glassTransparency").disabled, "Transparency enabled with glass");
  const originalGains = JSON.stringify(a.w.eval("gains"));
  for (const value of ["0", "50", "100"]) {
    a.$("glassTransparency").value = value;
    a.$("glassTransparency").dispatchEvent(new a.w.Event("input"));
    ok(
      a.saved().glassTransparency === Number(value),
      "Saved transparency " + value,
    );
    ok(
      a.$("transparencyValue").textContent === value + "%",
      "Live percentage " + value,
    );
  }
  ok(
    JSON.stringify(a.w.eval("gains")) === originalGains,
    "Transparency leaves EQ untouched",
  );
  const appearance = a.saved();
  a.close();
  a = launch(appearance);
  ok(a.$("glassTransparency").value === "100", "Transparency survives restart");
  a.w.document.querySelector('[data-theme-choice="amoled"]').click();
  ok(a.$("glassTransparency").disabled, "Slider disabled for solid mode");
  a.w.document.querySelector('[data-theme-choice="glass"]').click();
  ok(
    !a.$("glassTransparency").disabled &&
      a.$("glassTransparency").value === "100",
    "Reenable retains setting",
  );
  a.w.document.querySelector('[data-theme-choice="solar"]').click();
  ok(a.saved().glassTransparency === 100, "Theme change retains transparency");
  a.close();
  for (const [value, wanted] of [
    [-10, "0"],
    [200, "100"],
    ["bad", "65"],
  ]) {
    a = launch({ glassTransparency: value });
    ok(
      a.$("glassTransparency").value === wanted,
      "Invalid persisted transparency sanitized",
    );
    a.close();
  }

  a = launch();
  for (const category of [
    "all",
    "movies",
    "music",
    "podcasts",
    "gaming",
    "night",
    "reference",
  ]) {
    a.$("genreSelect").value = category;
    a.$("genreSelect").dispatchEvent(
      new a.w.Event("change", { bubbles: true }),
    );
    const cards = [...a.$("categoryPresets").children],
      options = [...a.$("movieSelect").options].filter((o) => o.value);
    ok(
      cards.length === options.length,
      "Cards mirror dropdown count " + category,
    );
    ok(
      cards.every((b, i) => b.dataset.name === options[i].textContent),
      "Cards match category choices " + category,
    );
    ok(
      cards.filter((b) => /bass/i.test(b.dataset.name)).length >= 2,
      "Multiple bass options " + category,
    );
    ok(
      a.$("presets").children.length === 5,
      "Signature cards retained " + category,
    );
    const bass = cards.find((b) => /bass/i.test(b.dataset.name));
    bass.click();
    ok(
      a.saved().selected === bass.dataset.name &&
        bass.classList.contains("selected"),
      "Bass card applies and highlights " + category,
    );
    ok(
      a.$("movieSelect").selectedOptions[0].textContent === bass.dataset.name,
      "Card updates dropdown " + category,
    );
  }
  a.close();

  a = launch();
  a.$("presetSearch").value = "deep bass";
  a.$("presetSearch").dispatchEvent(new a.w.Event("input"));
  ok(a.$("movieSelect").options.length === 2, "Search narrows list");
  ok(a.$("categoryPresets").children.length === 1, "Search synchronizes cards");
  a.$("presetSearch").value = "not a preset";
  a.$("presetSearch").dispatchEvent(new a.w.Event("input"));
  ok(!a.$("emptyLibrary").hidden, "Empty search explained");
  a.$("clearSearch").click();
  ok(a.$("movieSelect").options.length === 54, "Clear restores library");
  a.$("favoriteCurrent").click();
  ok(a.saved().favorites.includes("Balanced"), "Favourite persists");
  a.$("favoritesOnly").click();
  ok(a.$("movieSelect").options.length === 2, "Favourites filter");
  const favState = a.saved();
  a.close();
  a = launch(favState);
  ok(
    a.$("favoriteCurrent").getAttribute("aria-pressed") === "true",
    "Favourite survives restart",
  );
  a.$("favoriteCurrent").click();
  ok(!a.saved().favorites.includes("Balanced"), "Unfavourite persists");
  a.$("captureA").click();
  a.w.eval("choose('Music · Bass',[0,-1,-2,-1,-1],[60,230,910,3600,14000])");
  a.$("eqStrength").value = "50";
  a.$("eqStrength").dispatchEvent(new a.w.Event("input"));
  a.$("autoHeadroom").click();
  a.$("captureB").click();
  a.$("listenA").click();
  ok(
    a.saved().selected === "Balanced" &&
      a.saved().eqStrength === 100 &&
      a.saved().autoHeadroom,
    "A restores tone and processing",
  );
  a.$("listenB").click();
  ok(
    a.saved().selected === "Music · Bass" &&
      a.saved().eqStrength === 50 &&
      !a.saved().autoHeadroom,
    "B restores tone and processing",
  );
  const ab = a.saved();
  a.close();
  a = launch(ab);
  ok(
    !a.$("listenA").disabled && !a.$("listenB").disabled,
    "A/B slots survive restart",
  );
  a.w.onPresetImport(
    JSON.stringify({
      format: "airwave-custom-presets",
      version: 1,
      presets: [
        { name: "Imported", freqs: [60, 1000, 14000], gains: [0, -2, -1] },
      ],
    }),
  );
  ok(a.saved().custom.length === 1, "Valid backup imported");
  a.w.onPresetImport(a.w.eval("backupJson()"));
  ok(a.saved().custom.length === 1, "Duplicate import skipped");
  const prior = JSON.stringify(a.saved().custom);
  a.w.onPresetImport(
    JSON.stringify({
      format: "airwave-custom-presets",
      version: 1,
      presets: [
        { name: "Good", freqs: [60, 1000], gains: [0, 0] },
        { name: "Bad", freqs: [1000, 60], gains: [0, 0] },
      ],
    }),
  );
  ok(
    JSON.stringify(a.saved().custom) === prior,
    "Mixed invalid backup rejected atomically",
  );
  a.w.onPresetImport("{broken");
  ok(
    a.$("transferStatus").textContent.includes("Import failed"),
    "Malformed JSON explained",
  );
  a.w.onPresetImport("x".repeat(262145));
  ok(
    a.$("transferStatus").textContent.includes("too large"),
    "Oversized backup rejected",
  );
  a.$("backupPresets").click();
  ok(
    a.$("transferDialog").open &&
      JSON.parse(a.$("backupText").value).format === "airwave-custom-presets",
    "Export dialog contains usable JSON",
  );
  a.close();
  a = launch(
    { gains: [3, 1, 0, -2, -1], freqs: [60, 230, 910, 3600, 14000] },
    { native: true, state: { running: true } },
  );
  let effective = JSON.parse(a.calls.filter((c) => c[0] === "tune").at(-1)[1]);
  ok(
    Math.max(...effective) === 0 && effective[1] === -2,
    "Native bridge receives compensated curve",
  );
  ok(
    a.saved().gains[0] === 3 && a.saved().processingGains[0] === 0,
    "Editable and startup processing curves kept separate",
  );
  a.$("eqStrength").value = "150";
  a.$("eqStrength").dispatchEvent(new a.w.Event("input"));
  effective = JSON.parse(a.calls.filter((c) => c[0] === "tune").at(-1)[1]);
  ok(effective[1] === -3, "Strength scales relative shape");
  a.$("eqStrength").value = "0";
  a.$("eqStrength").dispatchEvent(new a.w.Event("input"));
  ok(
    JSON.parse(a.calls.filter((c) => c[0] === "tune").at(-1)[1]).every(
      (g) => g === 0,
    ),
    "Zero strength sends flat curve",
  );
  a.$("eqStrength").value = "100";
  a.$("eqStrength").dispatchEvent(new a.w.Event("input"));
  a.$("autoHeadroom").click();
  ok(
    JSON.parse(a.calls.filter((c) => c[0] === "tune").at(-1)[1])[0] === 3,
    "Headroom off preserves requested boost",
  );
  a.close();
  a = launch({
    eqStrength: "bad",
    autoHeadroom: "bad",
    favorites: [null, 5],
    compareSlots: { A: { name: "bad", freqs: [0], gains: [0] } },
  });
  ok(
    !a.errors.length &&
      a.$("eqStrength").value === "100" &&
      a.$("listenA").disabled,
    "Malformed tool settings recover safely",
  );
  a.close();

  a = launch();
  const visibleCards = () =>
    [...a.$("categoryPresets").children].filter((b) => !b.hidden);
  ok(visibleCards().length === 6, "Only first six cards initially visible");
  ok(
    !a.$("expandCategoryPresets").hidden &&
      a.$("expandCategoryPresets").textContent.includes("47"),
    "Remaining presets expandable with count",
  );
  a.$("expandCategoryPresets").click();
  ok(
    visibleCards().length === 53 &&
      a.$("expandCategoryPresets").getAttribute("aria-expanded") === "true",
    "Expand reveals remaining cards",
  );
  a.$("expandCategoryPresets").click();
  ok(visibleCards().length === 6, "Collapse restores compact grid");
  a.$("expandCategoryPresets").click();
  a.$("genreSelect").value = "movies";
  a.$("genreSelect").dispatchEvent(new a.w.Event("change", { bubbles: true }));
  ok(
    visibleCards().length === 6 &&
      a.$("expandCategoryPresets").getAttribute("aria-expanded") === "false",
    "Category change resets expansion",
  );
  a.$("presetSearch").value = "Movie · Dialogue";
  a.$("presetSearch").dispatchEvent(new a.w.Event("input"));
  ok(
    visibleCards().length === 1 && a.$("expandCategoryPresets").hidden,
    "Small result set needs no expander",
  );
  a.$("presetSearch").value = "no such preset";
  a.$("presetSearch").dispatchEvent(new a.w.Event("input"));
  ok(
    visibleCards().length === 0 && a.$("expandCategoryPresets").hidden,
    "Empty search hides expander",
  );
  a.$("clearSearch").click();
  ok(
    visibleCards().length === 6 && a.$("movieSelect").options.length > 7,
    "Dropdown remains complete when cards collapsed",
  );
  a.close();

  a = launch(undefined, {
    native: true,
    manualFrames: true,
    state: { running: true },
  });
  let startCalls = a.calls.filter((c) => c[0] === "tune").length;
  for (let i = 0; i < 50; i++) {
    a.$("band0").value = String(-(i % 10));
    a.$("band0").dispatchEvent(new a.w.Event("input"));
  }
  ok(
    a.calls.filter((c) => c[0] === "tune").length === startCalls,
    "Drag burst does not block on native tuning",
  );
  a.stepFrame(1000);
  ok(
    a.calls.filter((c) => c[0] === "tune").length === startCalls + 1,
    "One frame coalesces a burst to one native update",
  );
  ok(
    JSON.parse(a.calls.filter((c) => c[0] === "tune").at(-1)[1])[0] === -9,
    "Latest drag value wins",
  );
  a.$("band0").value = "-4";
  a.$("band0").dispatchEvent(new a.w.Event("input"));
  a.stepFrame(1008);
  ok(
    a.calls.filter((c) => c[0] === "tune").length === startCalls + 1,
    "120 Hz UI does not force 120 Hz audio writes",
  );
  a.$("band0").dispatchEvent(new a.w.Event("change", { bubbles: true }));
  ok(a.saved().gains[0] === -4, "Release persists final value");
  ok(
    JSON.parse(a.calls.filter((c) => c[0] === "tune").at(-1)[1])[0] === -4,
    "Release flushes final native curve",
  );
  a.w.onDisplayRate(120);
  ok(
    a.$("renderStatus").textContent.includes("120 Hz"),
    "Current system rate reflected",
  );
  a.w.onDisplayRate(60);
  ok(
    a.$("renderStatus").textContent.includes("60 Hz"),
    "System rate changes reflected",
  );
  a.close();
  a = launch(undefined, { manualFrames: true });
  a.$("glassTransparency").value = "90";
  a.$("glassTransparency").dispatchEvent(new a.w.Event("input"));
  a.stepFrame(1000);
  ok(
    a.$("transparencyValue").textContent === "90%",
    "Transparency paints on next display frame",
  );
  a.$("glassTransparency").dispatchEvent(
    new a.w.Event("change", { bubbles: true }),
  );
  ok(a.saved().glassTransparency === 90, "Transparency release persists");
  a.close();

  a = launch(undefined, { manualFrames: true });
  a.w.onDisplayRate(90);
  ok(
    a.$("renderStatus").textContent.includes("90 Hz"),
    "90 Hz system mode supported",
  );
  a.w.onDisplayRate(120);
  for (let i = 1; i <= 28; i++) {
    a.w.eval("noteInteraction()");
    a.stepFrame(i * 25);
  }
  ok(
    a.w.document.documentElement.dataset.glassQuality === "light",
    "Repeated over-budget frames select lighter material",
  );
  a.stepFrame(2000);
  ok(a.pendingFrames() === 0, "Interaction monitor stops while idle");
  a.w.onDisplayRate(60);
  ok(
    a.w.document.documentElement.dataset.glassQuality === "light",
    "Material quality does not oscillate on rate change",
  );
  a.close();

  a = launch(undefined, { native: true, state: { running: true } });
  let surroundActive = false,
    settingsOpened = false;
  a.w.Native.soundSettings = () => {
    settingsOpened = true;
  };
  a.w.Native.localSurround = (on) => {
    surroundActive = on;
  };
  a.w.Native.surroundState = () =>
    JSON.stringify({
      ready: true,
      active: surroundActive,
      message: "Mock session",
    });
  a.$("openSoundSettings").click();
  ok(settingsOpened, "Phone sound settings bridge opens");
  a.w.updateSurround();
  ok(!a.$("localSurround").disabled, "Local session exposes surround control");
  a.$("localSurround").click();
  a.w.updateSurround();
  ok(
    a.$("localSurround").getAttribute("aria-checked") === "true",
    "Surround switch follows engine confirmation",
  );
  a.$("localSurround").click();
  a.w.updateSurround();
  ok(
    a.$("localSurround").getAttribute("aria-checked") === "false",
    "Surround can be turned off",
  );
  a.$("bypassForDolby").click();
  ok(a.saved().enabled === false, "Dolby shortcut can bypass EQ");
  a.$("quickDialogue").click();
  ok(
    a.saved().enabled && a.saved().selected === "Movie · Dialogue",
    "Dialogue button applies its EQ",
  );
  a.$("headsetControls").click();
  ok(
    a.$("helpDialog").open && a.$("headsetGuide").open,
    "Headset hardware guide opens",
  );
  a.close();
  a = launch(undefined, { native: true, state: { running: true } });
  let streamingEnabled = false,
    streamingCount = 0,
    streamingSupported = true;
  a.w.Native.streamingSurround = (on) => {
    streamingEnabled = on;
  };
  a.w.Native.streamingSurroundState = () =>
    JSON.stringify({
      supported: streamingSupported,
      enabled: streamingEnabled,
      count: streamingCount,
      message: streamingCount
        ? "Surround attached"
        : "Waiting for a compatible player",
    });
  a.w.updateSurround();
  a.$("streamingSurround").click();
  a.w.updateSurround();
  ok(
    streamingEnabled &&
      a.$("streamingSurround").getAttribute("aria-checked") === "true" &&
      a.$("streamingSurroundStatus").textContent.includes("Waiting"),
    "Streaming toggle distinguishes enabled from attached",
  );
  streamingCount = 1;
  a.w.updateSurround();
  ok(
    a.$("streamingSurroundStatus").textContent === "Surround attached",
    "Streaming attachment is confirmed by the engine",
  );
  a.$("streamingSurround").click();
  a.w.updateSurround();
  ok(
    !streamingEnabled &&
      a.$("streamingSurround").getAttribute("aria-checked") === "false",
    "Streaming toggle can turn off independently",
  );
  streamingSupported = false;
  a.w.updateSurround();
  ok(
    a.$("streamingSurround").disabled,
    "Unsupported engine disables the streaming switch",
  );
  a.close();
  a = launch();
  ok(
    ![...a.$("previewModel").options].some(
      (option) => option.value === "Airwave Max",
    ),
    "Selector lists only verified models",
  );
  for (const model of [
    "Airwave Max 2",
    "Airwave Max 3",
    "Airwave Max 4",
    "Airwave Max 5",
    "Airwave Max 6",
    "Airwave Max XR",
  ]) {
    a.$("previewModel").value = model;
    a.$("previewModel").dispatchEvent(new a.w.Event("change"));
    ok(
      a.$("headsetModel").textContent === model,
      "Series preview identifies " + model,
    );
    const artwork = a.w.document
      .querySelector(".product-photo")
      .getAttribute("src");
    ok(
      artwork === "headphone-mark.svg",
      "Public build uses original artwork for " + model,
    );
    ok(
      a.$("max5Controls").hidden === (model !== "Airwave Max 5"),
      "Model-specific ANC instructions are scoped to Max 5",
    );
  }
  a.w.showHeadphone({ connected: true, model: "Airwave Max", battery: 82 });
  ok(
    a.$("headsetModel").textContent === "Model unknown" &&
      a.w.document.querySelector(".product-photo").hidden,
    "Unnumbered Bluetooth name shows unknown without an illustration",
  );
  a.$("previewToggle").click();
  ok(
    a.$("headsetModel").textContent === "Airwave Max",
    "Disconnected card returns to series branding",
  );
  a.close();
  a = launch(undefined, { native: true, push: true });
  ok(
    a.calls.some((call) => call[0] === "requestState"),
    "Event bridge requests an initial snapshot",
  );
  ok(
    !a.calls.some((call) => call[0] === "interval"),
    "Modern native UI does not schedule interval polling",
  );
  const source = a.w.eval("bundledMovies").find((p) => p.id === "easy-music");
  a.w.eval("choose")(source.name, source.gains, source.freqs);
  const snapshot = {
    engine: {
      running: true,
      systemMode: false,
      requestedSystemMode: true,
      active: true,
      sessions: 1,
      freqs: source.freqs,
      low: -15,
      high: 15,
      effectStatus: "Session EQ enabled",
      modeStatus: "System-wide requested; using session fallback",
      route: "Noise Airwave Max 5",
      routeScope: "Android media route; browser playback unverified",
    },
    headphones: {
      connected: true,
      permission: true,
      model: "Airwave Max 5",
      battery: 82,
    },
    localSurround: {
      ready: false,
      active: false,
      message: "Open a local file",
    },
    streamingSurround: { supported: true, enabled: false, message: "Off" },
    displayRate: 120,
  };
  a.w.onNativeUpdate(snapshot);
  ok(
    JSON.stringify(a.saved().sourceGains) === JSON.stringify(source.gains),
    "Selecting before engine starts retains all original preset points",
  );
  ok(
    JSON.stringify(a.saved().gains) === JSON.stringify(source.gains),
    "Ten-band device receives the original curve without double resampling",
  );
  ok(a.saved().globalMode === true, "Event fallback preserves requested mode");
  ok(
    a.$("modeStatus").textContent.includes("fallback"),
    "Effective fallback is displayed separately",
  );
  ok(
    a.$("route").textContent.includes("browser playback unverified"),
    "Routing scope distinguishes browser verification",
  );
  ok(
    a.$("connectionText").textContent === "Connected",
    "Event snapshot updates connection",
  );
  ok(
    a.$("batteryText").textContent === "82%",
    "Event snapshot updates battery",
  );
  a.$("captureA").click();
  snapshot.engine.freqs = [60, 230, 910, 3600, 14000];
  a.w.onNativeUpdate(snapshot);
  a.w.eval("choose('Balanced',[0,0,0,0,0],[60,230,910,3600,14000])");
  a.$("listenA").click();
  ok(
    a.saved().sourceGains.length === 10,
    "A/B comparison retains original frequency points",
  );
  snapshot.engine.freqs = source.freqs;
  a.w.onNativeUpdate(snapshot);
  ok(
    JSON.stringify(a.saved().gains) === JSON.stringify(source.gains),
    "Round-trip hardware layouts preserve preset detail",
  );
  a.$("save").click();
  a.$("presetName").value = "Full source";
  a.$("nameForm").dispatchEvent(new a.w.Event("submit", { cancelable: true }));
  ok(
    a.saved().custom[0].freqs.length === 10,
    "Saved custom preset retains source frequencies",
  );
  const complete = a.saved();
  a.close();
  a = launch(complete, { native: true, push: true });
  ok(
    JSON.stringify(a.w.eval("sourceGains")) === JSON.stringify(source.gains),
    "Original source curve survives app restart",
  );
  const band = a.$("band1");
  band.value = "-2";
  band.dispatchEvent(new a.w.Event("input"));
  ok(
    a.saved().sourceGains[1] === -2 &&
      JSON.stringify(a.saved().sourceFreqs) === JSON.stringify(a.saved().freqs),
    "Manual band edits create a coherent custom source curve",
  );
  ok(!a.errors.length, "Event UI has no JavaScript errors");
  a.close();
  console.log("PASS: " + checks + " DOM/bridge checks");
  fs.writeFileSync(
    path.join(__dirname, "results.json"),
    JSON.stringify({ checks, status: "passed" }, null, 2),
  );
}
run().catch((e) => {
  console.error(e);
  process.exit(1);
});
