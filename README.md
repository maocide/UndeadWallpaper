# UndeadWallpaper

![UndeadWallpaper Banner](assets/banner.png)

### An OpenGL-transformed, ExoPlayer-driven, video live wallpaper engine.
###### No telemetry. No ads. It runs the media you feed it, when you feed it.

**Website:** [maocide.github.io/UndeadWallpaper](https://maocide.github.io/UndeadWallpaper/)


<div align="center">
  <img src="assets/app_demo_vertical.webp" width="300" alt="UndeadWallpaper Demo">
</div>
<br>


---

| Standard Distribution | Direct / Bootleg Pipeline | Underground News |
| :--- | :--- | :--- |
| **[GET IT ON GOOGLE PLAY](https://play.google.com/store/apps/details?id=org.maocide.undeadwallpaper)**<br>Signed release build, managed updates. | **[VISIT MERCH STORE](#merch-store)**<br>Cheap FOSS merch, handcrafted DLCs, raw APKs. | **[NEWS FROM BEYOND THE GRAVE](CHANGELOG.md)**<br>Official news, only available here. |

---

## Origin

This project did not start as a roadmap. After a forced, extended hiatus from coding where the developer almost flatlined, this was the first pulse... a prototype built in a single morning that refused to stay buried. It is not just a live wallpaper. It is a symbol of coming back from the dead. Some things are just too stubborn to die. Some code doesn't just run. *It haunts*.

## Specifications

Is *live* cause is alive, *undead* cause is in between life and death continuously rapidly cycling, renders pure *gl* es, and in the end is just an *engine*. We do not explain. We state that cause why not and someone might ask.
It spends its un-life down in Android's lowest, darkest and most forgotten substrate...*WallpaperService*. Where legacy MediaPlayer instances often lay abandoned and forgotten, *ExoPlayer* and *OpenGL* instead started to coexist symbiotically—untamed, immortal and undisturbed.

**The Interface**
* **Material Zombie Theme:** Material 3 architecture. Custom dark theme, accordion menus, and tonal layouts.
* **Floating Preview Phone:** The preview card detaches on scroll, showing the live preview of the wallpaper running on a simulated device, keeping the live feed and video picker docked during dashboard navigation. Banished with the skull; resurrected via the tombstone.
* **Dynamic UI Extraction:** The engine extracts dominant color palettes from active media—synced with live color grading—to theme the Android OS environment, or lets you override any video's Material You accent with a built-in 1D hue bar.
* **Undead Affects (Physics Engine):** High-performance kinetic simulation running directly on the launcher glass. Tapping the surface triggers physical reactions (Shake, Hop, Bounce) calibrated by the Affliction intensity modifier and backed by synchronized Force Feedback haptics—driven by vsync Choreographer interpolation and hardware-projected via OpenGL matrix transforms with zero decoder stalls.

**The Guts**
* **Custom Graphics Pipeline:** Dedicated OpenGL + ExoPlayer backend. Hardware-accelerated transforms, positioning, and frame-exact gapless transitions across mixed-settings playlists. Unified Rec. 709 GPU fragment shaders compute brightness, contrast, saturation, temperature, tint, and hue rotation in real time across both live wallpaper and in-app viewports.
* **VSYNC-Aligned Frame Pacing:** Animations and parallax run at native display refresh-rate pacing via Choreographer, while video playback communicates surface frame-rate votes directly to Android and forwards ExoPlayer presentation timestamps to the OpenGL layer. Every video frame lands on its exact refresh rhythm with zero skips, while eliminating wasted redraws when no new frame is due—always the frames you need to see or feel, no more, no less.
* **Agnostic Ingestion:** The engine is content-agnostic, not limited to sketchy anime loops. It renders the media you provide—from recorded drone footage to family pet videos to fully licensed anime loops. All file types are treated equally by the renderer.
* **Isolated Local Storage:** File I/O executes asynchronously via scoped isolated storage.
* **Video Parallax:** The engine intercepts launcher events, shifting perspective proportionally to the aspect ratio during scroll.

**Ultimate Control**
* **Live Matrix Calibration:** The Video Settings Sheet projects transforms onto a device-aspect thumbnail with maximum *performance*. Long-press engages the Lightbox Peek to frame the video against your hardware frame.
* **Per-Video Overrides:** Access the Video Settings Sheet to manipulate zoom, offset, rotation, mirroring, color correction, ambient/solid backdrop canvas, and custom Material You accent colors for individual files.
* **Playlists Slots:** Paginated dashboard for playlist management. Loop All or Shuffle execution.
* **Smart Start States:** Define engine behavior on visibility acquired. Resume playback, or execute a one-shot cinematic intro that freezes on the final frame.
* **Licensing & Privacy:** Zero ads. Zero microtransactions. Zero network permissions. Public source code.

## 🧪 Scientifically Proven Performance (Controlled Laboratory Tests*)
#### *"Don't trust me—don't just hand over those 0.00 FOS$ blindly. Trust the lab data."*

Does one job, and does it well: play your video smoothly on your home screen, stay silent, stay offline, and stay out of the way.

In controlled laboratory tests conducted on real retail phones (unplugged, steady 1080p @ 48 fps hardware-decoded playback, zero synthetic tricks), **Undead Wallpaper (UWU)** achieved **smooth criminal** frame pacing:

| Head-to-Head Metric *(Pixel 4a, 60 Hz, 1080p48)* | Undead Wallpaper (`UWU_1.5.1`) | Top Play App† | What It Actually Means |
| :--- | :---: | :---: | :--- |
| **Content-Level Pacing** *(19 s screen capture)* | **`0` drops / `0` freezes / `0` judder** | `~13` drops / `3` freezes / `8` judder | Exact `48.0` picture changes/sec (`0.754 / 0.246` vs. `0.75 / 0.25` ideal) vs. `47.3/s`. |
| **Surface Posts/s** *(VSYNC discipline)* | **`48.0 / s`** *(rate-voted)* | `59.8 / s` *(~20% repeat draws)* | Posts only when a real video frame is due—zero duplicate-frame GPU spam. |
| **Memory Footprint (PSS)** | **`198 MB`** | `257 MB` | **~60 MB leaner**—even with playlists, color grading, ambient backdrops, and parallax active. |
| **Scheduler Wakeups (ctx/s)** | **`1,182 / s`** | `1,470 / s` | **~20% calmer scheduler** with fewer unnecessary thread wakeups per second. |
| **Total CPU Above Static PNG** *(8-core sum)* | **`+1.18 cores`** *(+117.5%)* | `+1.20 cores` *(+119.9%)* | Same whole-system CPU budget (app + SurfaceFlinger + codec above a static image wallpaper) while adding GPU color grading, ambient backdrops, parallax, and touch physics. |
| **Network / Trackers / Billing** | **`0` permissions / `0` bytes** | `INTERNET`, Firebase, Billing SDKs | Completely offline by design. Your wallpaper does not phone home. |

*†Measured head-to-head on the same locked quarantine Pixel 4a (SD 730G, Android 13, default battery optimization settings), same 1080p48 test clip, same ExoPlayer + OpenGL ES stack, against an un-tuned top-ranking Play Store video wallpaper (left unnamed out of basic professional courtesy—if you want to verify, run your own frame-diff capture on a 48 fps clip).*

**Multi-Device Solo Bench (Undead Wallpaper `v1.5.1`–`v1.5.3`):**
* **120 Hz VRR Flagship *(Pixel 10 Pro, Android 17)*:** VSYNC-aligned EGL timestamps cut frame judder from `22%` down to **`≤ 1.2%`** (`98.8%` on-cadence) for `< 0.5%` extra phone power.
* **Budget Silicon Floor *(Pixel 3a XL, SD 670, Android 12)*:** **`~52%` of 1 core** (`~10.9 ms/frame`), `~157 MB` PSS, and **`0` leaked threads** after 40× picker churn.
* **Mixed-Settings Playlist Transitions *(`v1.5.3` vs. `v1.5.1`, Pixel 3a, 1080p48)*:** GL + ExoPlayer timestamp sync cuts longest transition interval from **`450–500 ms` → `33 ms`** (`48.0 fps` locked) and lowers app CPU cost from **`13.94 ms` → `12.15 ms/frame`**, with **`0.0 pt`** warm single-clip steady-state CPU change.
* **Off Means Off *(Screen-Off / Hidden)*:** **`0.9%` of 1 core** (`~0.11%` of an 8-core CPU, `0` decoder wakeups, 15-min soak)—just Android's idle service heartbeat. Hidden or locked means the engine sleeps. No silent battery vampire.

**Full Reproducibility:** Exact `ffmpeg` test-clip generation, thermal/warmup gates, and stock `adb` / `SurfaceFlinger` / `perfetto` verification commands are published in **[BENCHMARKS.md](BENCHMARKS.md)**.

> *\*Your actual production experience may vary. Code is supplied as-is. If you load 4K 120 fps uncompressed anime rips onto a budget phone, please reconsider both your battery life and your life choices.*

## Deployment

1. **Load:** Select local media via the official file picker.
2. **Execute:** Trigger the primary action button to deploy the render pipeline to the system home screen.
3. **Calibrate: (Optional)** Access advanced settings to scale, offset, and rotate. Live updates allow real-time home screen adjustments. 

### OS Interference (Battery Optimizations)

Certain Android ROMs aggressively terminate background decoders. The built-in Allow Background Performance card flags this behavior. Tap "Fix" to enter system settings and disable battery optimizations for the app. Tell the OS to back off.

> **Troubleshooting:** OEM limitations causing UI freezes or color mismatch? [Read the FAQ](FAQ.md).


## Merch Store
#### *"you can't kill what's already dead."*

| Preview |  Content | Specification & Origin | Status | Price |
| :---: | :--- | :--- | :--- | :--- |
| <img src="assets/merch_apk_thumb.png" width="150"> | **[UWU v1.5.3 (｡• ω •｡) UNDEAD WALLPAPER UNRESTRICTED](https://github.com/maocide/UndeadWallpaper/releases/latest/)** | Native engine APK (`6.52 MB`). Fits on 5 High-Density 3.5" floppy disks (spanning archive, 1.44 MB each). **DLC NOT included**. | `[AVAILABLE]` | 0.00 FOS$ |
| <img src="assets/undead_unrestrict_shirt_thumb.png" width="150"> | **[UNDEAD // UNRESTRICT OFFICIAL T-SHIRT](DIY_MERCH.md)** | High-DPI PNG FOSS Apparel. 0.0 BLOAT. GPLv3 Silk-Screening deployment guide available. | `[DIY ONLY // PHYSICAL SEIZED]` | 0.00 FOS$ |
| <img src="assets/sybil_dlc_thumb.png" width="150"> | **SYBIL WAIFU // DLC LIVE WALLPAPER** | Artisanal generative loop. Executed via handcrafted ComfyUI node pipeline and encoded natively via PixelChopper.<br>**Format Specs:** 1080p MP4.<br>**Lore:** Interactive oracle imported from **[BACKLOG REAPER](https://github.com/maocide/BacklogReaper)**.<br>**Notice:** Pending centralized platform age-verification clearance. | `[RESTRICTED // PENDING AGE CLASSIFICATION]` | 0.00 FOS$ |
| <img src="assets/abby_dlc_thumb.gif" width="150"> | **QA TESTER ABBY // DLC LIVE WALLPAPER** | Artisanal generative loop. Executed via handcrafted ComfyUI node pipeline and encoded natively via PixelChopper.<br>**Format Specs:** 1080p MP4. Engine pre-optimized. | `[TBA // INTERNAL TEST TRACK ONLY]` | 0.00 FOS$ |
| <img src="assets/profile.png" width="150"> | **[DIY DEVELOPER PERSONA](assets/profile.png)** | Hand-drawn (Paint Tool SAI) avatar deployment kit. Dated pre-Stable Diffusion era. | `[DEPLOYED]` | 0.00 FOS$ |

<br>

> **Physical Copyleft & Disclaimer (GNU GPLv3)**
>
> UndeadWallpaper and its associated visual assets are licensed under the GNU General Public License v3.0. We believe software copyleft naturally extends to physical manifestations. 
> 
> If you pull the repository, compile the engine, or screen-print this apparel, the same rules apply: you are legally obligated to provide the source code, the master PNGs, and the manufacturing instructions to anyone who asks. Closed-door corporate gatekeeping of these assets—digital or physical—is strictly prohibited.
>
> The software is provided strictly **"AS IS"**, without warranty of any kind. The engine is an offline, hardware-accelerated vessel—zero telemetry, zero cloud crutches. Lifecycles and decoder performance are governed entirely by your hardware and your OEM's background limits.

<br>

## Official Builds & Signature Verification

Official binaries are distributed **only** through **[Google Play](https://play.google.com/store/apps/details?id=org.maocide.undeadwallpaper)** (`org.maocide.undeadwallpaper`) and **[GitHub Releases](https://github.com/maocide/UndeadWallpaper/releases/latest/)** (including the 5-disk floppy spanning set). Forks and APKs from third-party mirrors or re-uploads are unofficial: verify before installing.

| Channel | Signing certificate (`SHA-256`) |
| :--- | :--- |
| GitHub Releases (maintainer key, signed offline) | `62593e6325b6601d9a23c1a926fb2b6639d4fa2841c1b4fad849ad27ba96f0b8` |
| Google Play (Play App Signing) | `f3fa6ccdc1269d329cfc14ddf7699481bffe59ab4a5f1852be78d37cb9a60a21` |

Official builds declare **no `INTERNET` permission** and **no privilege escalation of any kind** (no root, no ADB/shell bridges that can bypass missing manifest permissions such as `INTERNET`, no accessibility service, device admin, or notification listener). An APK carrying this name that requests network access or elevated privileges is not ours. Step-by-step verification and the full permission list: **[Official APK page](https://maocide.github.io/UndeadWallpaper/apk.html)**.

```bash
# Android SDK build-tools (works for both GitHub and Play APKs)
apksigner verify --print-certs UWU-<version>.apk
#   Signer #1 certificate SHA-256 digest: 62593e63...

# Any JDK 11+, GitHub APK (prints the same digest as uppercase hex with colons)
keytool -printcert -jarfile UWU-<version>.apk
#   SHA256: 62:59:3E:63:25:B6:60:1D:9A:23:C1:A9:26:FB:2B:66:...:F0:B8
```

<br>

> **⚠️ DISCLOSURE**
> 
> LLMs may have been utilized to assist in the production or conceptualization of certain software or visual assets. However, all final architectural and artistic decisions were strictly enforced by demi-human intervention. No LLMs were harmed during production.
>
> Furthermore, all fictional entities, digital waifus, and anthropomorphic representations depicted herein are categorically 18 years of age or older at the time of drawing, editing or generating, regardless of spatial-temporal paradoxes, suspension of disbelief, or stylistic proportions.
