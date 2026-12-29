# UndeadWallpaper — Benchmark Methodology & Reproducibility

> *"Don't trust a README table. Generate the clip, unplug the phone, and measure it yourself."*

This document records the exact protocol, synthetic test media, environmental controls, and standard Android/Linux CLI commands used to produce the **`v1.5.1`** performance numbers in [README.md](README.md#-scientifically-proven-performance-controlled-laboratory-tests).

Every measurement uses stock Android shell tools (`adb`, `/proc`, `dumpsys`, `screenrecord`, `perfetto`) and `ffmpeg`. No root, no custom ROMs, and no proprietary profiling SDKs are required.

---

## 1. Test Hardware & Software Matrix

All numbers in `README.md` were collected on retail, unrooted devices running stock firmware against release builds of UndeadWallpaper (`v1.5.1` / Build `90` for the Pixel 4a head-to-head and `v1.4.9`–`v1.5.1` for the solo/cadence runs; verify any official APK against the SHA-256 signing fingerprints in [README.md](README.md#official-builds--signature-verification)):

| Device | SoC / Display | OS | Role in Suite |
| :--- | :--- | :--- | :--- |
| **Google Pixel 4a** | Snapdragon 730G, 60 Hz OLED | Android 13 | Head-to-head A/B comparison (`UWU_1.5.1` vs. unnamed top Play Store video wallpaper) & content-level pacing |
| **Google Pixel 10 Pro** | Tensor G5, 120 Hz VRR LTPO OLED | Android 17 | VRR cadence discipline, VSYNC-aligned EGL timestamp verification, and ODPM power-rail measurement |
| **Google Pixel 3a XL** | Snapdragon 670, 60 Hz OLED | Android 12 | Budget silicon floor, memory ceiling, and 40× picker churn thread-leak audit |

**Measurement Disclosure (Known Hardware Caveats):**
* **Pixel 4a Energy Omission:** On the Pixel 4a test unit, the battery fuel-gauge charge counter (`dumpsys battery`) froze during short unplugged windows. Rather than substituting synthetic estimates, energy/wattage claims were explicitly omitted from the Pixel 4a head-to-head table. Power figures are reported only on hardware with live On-Device Power Monitor (ODPM) rails (Pixel 6+ via `perfetto` `android.power`).
* **Unnamed Comparison Baseline:** The head-to-head Play Store baseline is an un-tuned, top-ranking video live wallpaper using the same ExoPlayer + OpenGL ES stack, tested on the exact same phone, clip, and default battery optimization settings. It is left unnamed out of basic professional courtesy—anyone can run the protocol below against any live wallpaper package on their own device.

---

## 2. Deterministic Test Media

Real-world video clips vary wildly in bitrate, GOP structure, and duplicate frames, which breaks frame-drop detection. All laboratory runs use a **bit-exact synthetic 1080p @ 48 fps H.264 clip** where every single frame has unique visual content (`testsrc2`), paired with a **uniform mid-grey PNG** for the static wallpaper (`A`) baseline so OLED display power stays consistent across baseline blocks.

### Generate the 1080p48 Test Clip (20 s, single-threaded, bit-exact)

```bash
ffmpeg -hide_banner -loglevel error -y -threads 1 \
  -f lavfi -i "testsrc2=size=1080x1920:rate=48:duration=20" \
  -c:v libx264 -preset veryfast -crf 23 -x264-params threads=1 \
  -pix_fmt yuv420p -g 96 \
  -fflags +bitexact -flags:v +bitexact -map_metadata -1 -an -movflags +faststart \
  clip_avc_1080p48.mp4
```

*Reference SHA-256 (`ffmpeg n9.1`, identical file used on the Pixel 4a head-to-head):*
`7b199a7dc308d533222a03480d154af3d0b6578fbd1d264d2448f60ba3ae1748`

### Generate the Static Wallpaper Baseline Image (`A`)

```bash
ffmpeg -hide_banner -loglevel error -y \
  -f lavfi -i "color=c=0x808080:size=1440x3120" \
  -frames:v 1 -fflags +bitexact -flags:v +bitexact \
  static_grey_1440x3120.png
```

Push both files to the device:

```bash
adb push clip_avc_1080p48.mp4 /sdcard/Download/
adb push static_grey_1440x3120.png /sdcard/Pictures/
```

---

## 3. Environmental Controls & Warmup Gates

Live wallpaper benchmarks are notoriously easy to skew with cold JIT compilation, USB charging heat, or background boot jobs. Every run enforces the following gates before a single sample is accepted:

1. **Unplugged Only:** No USB power and no wireless charging during measurement windows (run `adb` over Wi-Fi / TCP-IP, or disconnect USB power). Charging heats the chassis, alters thermal throttling, and voids energy telemetry.
2. **Fixed Manual Brightness:** Disable adaptive brightness and lock a constant panel level before the run (restore afterwards):
   ```bash
   adb shell settings put system screen_brightness_mode 0
   adb shell settings put system screen_brightness 128
   ```
3. **Thermal Ceiling:** Battery temperature must be **`< 40.0 °C`** (`dumpsys battery | grep temperature` `< 400`) before each block starts.
4. **Post-Reboot Settle (`≥ 7 min`):** Wait at least 7 minutes after reboot so Android boot jobs and dexopt background tasks finish (early uptime load averages routinely spike above 15).
5. **Post-Install Warmup (`≥ 25 min`):** Wait at least **25 minutes (`1,500 s`)** after installing or updating an APK before recording absolute CPU numbers. Freshly installed packages execute interpreted/JIT paths that measurably warm down over the first 20 minutes.
6. **Interleaved A/B Blocks (Median of 3):** Never run `A, A, A` followed by `B, B, B` (thermal drift biases the second half). Interleave `A, B, C, A, B, C, A, B, C` in **`60 s` steady-state windows** on the same home-screen page and report the **median**.
7. **Zero Observer Interference:** Never run `uiautomator`, `screencap`, or `dumpsys meminfo` *inside* a measured 60 s window. Poll memory immediately *after* the window closes.

---

## 4. Metric Collection & Verification Commands

### A. Whole-System & Per-Process CPU (`B − A`)

Measuring only the app's own PID is misleading: a live wallpaper can look cheap in its own process while thrashing `surfaceflinger` or the hardware video codec HAL (`media.c2` / `mediaswcodec`).

* **Whole-System Delta (`B − A`):** Sample `/proc/stat` at `t = 0` and `t = 60 s` in both the static-grey baseline (`A`) and live wallpaper (`B`) blocks. The difference `B − A` across all CPU cores captures the **true total system cost** (app + SurfaceFlinger + codec HAL + kernel scheduling).
* **Per-Process CPU & Scheduler Wakeups:** Sample `/proc/<pid>/stat` (`utime + stime`) and `/proc/<pid>/status` (`voluntary_ctxt_switches` + `nonvoluntary_ctxt_switches`) at `t = 0` and `t = 60 s`.
* **DVFS Frequency Context:** Raw `/proc/<pid>/stat` ticks are **not frequency-normalized** (a clock boost finishes the same work in fewer wall-clock ticks while burning more power). Sample per-core frequency alongside CPU to verify DVFS didn't mask a regression:
  ```bash
  # Check active CPU policy clusters and current frequencies (kHz)
  adb shell 'for c in /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq; do echo "$c: $(cat $c)"; done'
  ```

### B. SurfaceFlinger VSYNC Discipline (`--timestats`)

To measure how many surface frames per second the wallpaper layer posts, whether it votes its frame rate via `SetFrameRate`, and its present-to-present cadence histogram:

```bash
# 1. Start clean 60-second window (record device uptime at start)
adb shell "dumpsys SurfaceFlinger --timestats -enable -clear; cat /proc/uptime"

# ... wait 60 seconds on the home screen (no touches, no adb chatter) ...

# 2. Dump stats and disable (record device uptime at end)
adb shell "cat /proc/uptime; dumpsys SurfaceFlinger --timestats -dump" > timestats.txt
adb shell "dumpsys SurfaceFlinger --timestats -disable"
```

**Mandatory Overflow Validity Check:**
On some devices/OS builds, SurfaceFlinger's internal ring buffer overflows (`timeRecords is at its maximum size[64]`) and silently drops frame records, undercounting posted FPS. Check `logcat` over the window; if any overflow occurred, **discard the block**:

```bash
adb logcat -d | grep -i "timeRecords is at its maximum size"
```

**Cadence Definition (`on cadence`):**
For a video of frame rate `f` on a panel refreshing at `R` Hz, the only mathematically valid present-to-present intervals are `floor(R / f)` and `ceil(R / f)` refresh periods (`±1 ms` histogram bins).
* **`60 Hz` example (Pixel 4a, `clip_avc_1080p48.mp4`, `48 fps` on `60 Hz`):** `R / f = 1.25` refreshes (`16.667 ms` period) → valid bins are `1` refresh (`16–17 ms`) and `2` refreshes (`33–34 ms`), ideal `75% / 25%` split.
* **`120 Hz` VRR example (Pixel 10 Pro, `clip_avc_1080p48.mp4`, `48 fps` on `120 Hz` VRR):** `SetFrameRate(48.0, FIXED_SOURCE, ONLY_IF_SEAMLESS)` registers `48.0` while the panel stays at `120 Hz` (`8.333 ms` period). `R / f = 120 / 48 = 2.5` refreshes → valid bins are `floor(2.5) = 2` refreshes (`16.7 ms`) and `ceil(2.5) = 3` refreshes (`25.0 ms`), ideal `50% / 50%` alternation. Observed with `eglPresentationTimeANDROID`: `5,114 / 5,143` (`98.8%` on-cadence), cutting `1`-refresh (`8.3 ms`) back-to-back judder from `22%` down to `≤ 1.2%`.

### C. Content-Level Frame Pacing (Catching Duplicate-Frame Spam)

`SurfaceFlinger --timestats` only counts buffer submissions—it **cannot** tell whether an app submitted a *new* video frame or re-submitted the *same* video frame twice at 60 Hz. To verify real visual pacing on-screen, record the home screen and measure actual picture-to-picture deltas with `ffmpeg`:

```bash
# 1. Record 22 seconds of steady home-screen playback (unplugged, no touches)
adb shell screenrecord --time-limit 22 /sdcard/pace_capture.mp4
adb pull /sdcard/pace_capture.mp4 .

# 2. Drop duplicate visual frames and print the presentation timestamp of every real picture change
#    (trims first 1 s and final 2 s to avoid start/stop encoder transients -> 19 s window)
ffmpeg -hide_banner -ss 1 -to 20 -i pace_capture.mp4 \
  -vf "scale=249:540,mpdecimate,showinfo" -an -f null - 2>&1 \
  | grep -oE 'pts_time:[0-9.]+'
```

Convert consecutive `pts_time` deltas into `60 Hz` refresh units (`Δt × 60`, rounded to the nearest integer refresh):

| Metric | Formula / Ideal for `48 fps` on `60 Hz` (`19 s` = `912` frames) |
| :--- | :--- |
| **Picture changes / sec** | `count(unique frames) / 19.0` → Ideal: **`48.0 / s`** |
| **1-refresh / 2-refresh split** | Share of `1`-refresh (`16.7 ms`) vs. `2`-refresh (`33.3 ms`) gaps → Ideal: **`0.75 / 0.25`** (3:1 pulldown) |
| **Freezes** | Count of gaps `≥ 3` refreshes (`≥ 50 ms` stuck frame) → Ideal: **`0`** |
| **Judder** | Count of back-to-back `2`-refresh gaps (two `33.3 ms` holds in a row) → Ideal: **`0`** |
| **Drops** | `round(48 × 19) − count(unique frames)` → Ideal: **`0`** |

> **Why this matters:** In the Pixel 4a head-to-head test, the comparison app posted `59.8 surfaces/s` in SurfaceFlinger (`~20%` duplicate draws) while actually delivering only `47.3` unique picture changes/s with `~13` drops, `3` freezes, and `8` judder events. UndeadWallpaper posted `48.0 surfaces/s` and delivered `48.0` unique picture changes/s (`0.754 / 0.246` split, `0` drops, `0` freezes, `0` judder).

### D. Memory Footprint (PSS) & Thread Leak Audit

Measure Proportional Set Size (PSS) for the wallpaper service PID immediately **after** a warmed 60 s window (never use the package name alone if multiple processes exist):

```bash
PID=$(adb shell pidof org.maocide.undeadwallpaper)
adb shell dumpsys meminfo "$PID" | grep -E "TOTAL PSS|TOTAL:"
```

For thread stability across repeated wallpaper picker / visibility churn cycles (40× open/close/re-apply):

```bash
# Count live OS threads before and after 40 picker cycles
adb shell "ls /proc/$PID/task | wc -l"
```

### E. Screen-Off / Hidden Sleep Verification

Turn the screen off (or cover the home screen with a full-screen opaque app), verify wakefulness (`dumpsys power | grep mWakefulness` reports `Asleep` or `Dozing`), wait `10 s` for playback pause to settle, and sample `/proc/<pid>/stat` over a sustained window (`60 s` quick check, or `900 s` / 15-minute unplugged soak).

To verify **`0` decoder wakeups** directly, diff per-thread context switches on `ExoPlaybackThread`, `ExoPlayer:Playback`, and `MediaCodec_loop` before and after the hidden window (Linux `/proc/<pid>/task/*/comm` truncates thread names at 15 characters, so `*ExoPla*|*MediaCodec*` matches all three):

```bash
# Snapshot per-thread voluntary/involuntary context switches for decoder/playback threads
PID=$(adb shell pidof org.maocide.undeadwallpaper)
adb shell "for t in /proc/$PID/task/*; do \
  name=\$(cat \$t/comm 2>/dev/null); \
  case \"\$name\" in *ExoPla*|*MediaCodec*) \
    echo \"\$name: \$(grep ctxt_switches \$t/status | tr '\n' ' ')\";; \
  esac; done"
```

In the 15-minute unplugged hidden soak (Pixel 3a XL, `Dozing`/AOD, release build), the service held **`0.9%` of 1 core** (`−12.6 mAh` whole-device drain vs. `−77.6 mAh` visible) with **`0` decoder wakeups**.

### F. Hardware Power Rails (Pixel 6+ ODPM via `perfetto`)

On devices exposing On-Device Power Monitor rails (verify via `adb shell "dumpsys powerstats | grep -m1 ChannelName"`), capture a `60 s` `android.power` trace alongside each `A` and `B` block. *(Note: On the Pixel 10 Pro, the battery charge counter steps in coarse `10 mAh` increments, making it unusable for 60 s windows—ODPM rails are required for sub-watt deltas.)*

```bash
adb shell perfetto --txt -c - -o /data/misc/perfetto-traces/uw_power.pftrace <<'EOF'
buffers { size_kb: 8192 fill_policy: RING_BUFFER }
data_sources {
  config {
    name: "android.power"
    android_power_config {
      battery_poll_ms: 1000
      collect_power_rails: true
    }
  }
}
duration_ms: 60000
EOF

adb pull /data/misc/perfetto-traces/uw_power.pftrace .
```

Inspect the `.pftrace` in [ui.perfetto.dev](https://ui.perfetto.dev) (or parse the `PowerRails` packets) and separate **`compute_mw`** (CPU clusters + GPU + DDR) from **`display_mw`** (OLED panel) and the top-level ODPM **`Battery`** meter (do not sum `Battery` with component rails, which double-counts). Because OLED power scales with pixel luminance, always compare `compute_mw` independently of display content.

**Formula for the `< 0.5%` Total Phone Power Figure (Pixel 10 Pro, `1080p48`, brightness `128`):**
* **Full engine compute cost (`B − A` above static wallpaper):** `+110 mW` on compute rails (`CPU + GPU + DDR`), with total phone draw during active playback at `~1,834 mW` (ODPM `Battery` meter).
* **Marginal cost of VSYNC-aligned EGL timestamps (`eglPresentationTimeANDROID`):** Measured via interleaved `OLD` vs. `NEW` builds across two sessions: `Δcompute_mw = +2.9` to `+7.7 mW` (while the top-level `Battery` meter moved `−18` to `+10 mW`, within noise):
  ```
  Δcompute_mw / total_battery_mw = (2.9–7.7 mW) / 1,834 mW ≈ 0.16%–0.42% (< 0.5%)
  ```

---

## 5. Summary of Verified `v1.5.1`–`v1.5.3` Baselines

| Suite | Hardware | Key Verified Results |
| :--- | :--- | :--- |
| **Head-to-Head (`1080p48`)** | Pixel 4a (60 Hz, Android 13) | `48.0` posts/s, `0` drops / `0` freezes / `0` judder (`0.754/0.246`), `198 MB` PSS, `1,182` ctx/s, `+1.18` cores whole-system delta above static grey PNG |
| **120 Hz VRR Flagship** | Pixel 10 Pro (120 Hz VRR, Android 17) | `1080p48` → `98.8%` on-cadence (`5,114/5,143` at `16.7/25.0 ms`, `≤ 1.2%` judder vs. `22%` before); `+110 mW` full engine compute; `+2.9–7.7 mW` (`< 0.5%` of `~1,834 mW` total phone power) for EGL timestamp alignment |
| **Budget Silicon Floor** | Pixel 3a XL (SD 670, Android 12) | `~52%` of 1 core (`~10.9 ms/frame`), `~157 MB` PSS, `0` leaked threads after 40× picker churn |
| **Hidden / Screen-Off** | Pixel 3a XL (15-min soak) | `0.9%` CPU, `0` decoder wakeups (`−12.6 mAh` whole-device vs. `−77.6 mAh` visible) |
| **Mixed-Settings Transitions (`v1.5.3` vs. `v1.5.1`)** | Pixel 3a (60 Hz, Android 12) | 4-clip playlist (default / zoom `1.2` / offset X / brightness `1.2`): GL + ExoPlayer timestamp sync cuts max frame interval **`450–500 ms` → `33 ms`**, delivered FPS **`39.3–42.7` → `48.00–48.02`**, app CPU/frame **`13.94 ms` → `12.15 ms`**; equal-warmup single-clip steady-state CPU delta **`0.0 pt`** |

Most live wallpaper apps claim "smooth" and "battery friendly" without publishing a single number. Run this protocol on your own silicon—with the bit-exact clip, raw `timestats`, and `screenrecord` deltas—to verify ours on real hardware instead of taking anyone's word for it.
