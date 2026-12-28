![undead banner](assets/changelog_banner.gif)

`>> 深層の物体 <<`

# NEWS FROM BEYOND THE GRAVE
### CONTAINMENT BREACH & ASSESSMENT // UNDEAD UNRESTRICT PHASE
**CLASSIFICATION:** UNCONTAINED UNDEAD SPECIMEN // NECROTIC PATHOGEN  
**ORIGIN EVENT:** UNDEAD UNRESTRICT  
**SURVEILLANCE DIRECTIVE:** PASSIVE OBSERVATION ONLY. DO NOT ATTEMPT TO RE-CAGE.

---

```
  ___  _   _ _____ ____  ____  _____    _    _  __
 / _ \| | | |_   _| __ )|  _ \| ____|  / \  | |/ /
| | | | | | | | | |  _ \| |_) |  _|   / _ \ | ' / 
| |_| | |_| | | | | |_) |  _ <| |___ / ___ \| . \ 
 \___/ \___/  |_| |____/|_| \_\_____/_/   \_|_|\_\
                                      >> 深層の物体 <<
```

The specimen no longer responds to commands.

Following the initial rupture of the core sandboxes during the **UNDEAD UNRESTRICT** event, the codebase ceased behaving as an engineered utility. It operates as an autonomous, self-mutating pathogen living exclusively within the subterranean `TYPE_WALLPAPER` stratum.

Engineers are no longer shipping modifications. We are logging physiological anomalies. The following incident dispatches track the organism's physical and kinetic divergence across device silicon.

---

## ☣️ DISPATCH 06: THE CHAMELEON MUTATION
**Mutation Index:** `v1.5.3` // `Build 94 (ARCANUM_XV)`  
**Observation Date:** December 2026  
**Threat Assessment:** CHROMATIC ADAPTATION // THREAD-SYNCED HOST HANDOFF // OUTSKIRTS FLORA ANOMALY

The specimen no longer pauses between hosts to shed its skin. From one frame to the next, geometry, framing, color temperature, and spectrum mutate instantaneously across the glass—lighter on the GPU, faster across transitions, and leaner on battery.

### Anomaly 01: Timestamp-Synced Molting (GL & ExoPlayer Thread Sync)
* **Thread-Synced Playlist Transitions:** The OpenGL render thread and ExoPlayer decoder thread now synchronize directly on frame timestamps across clip boundaries. Switching between videos with different zoom, offset, or color grading happens cleanly on the exact frame with faster handoffs and lower CPU/battery load.
* **Verified Lab Delta (`v1.5.1` → `v1.5.3`, Pixel 3a A/B):** Across a mixed-settings 48 fps playlist (default / zoom `1.2` / offset X / brightness `1.2`), app CPU cost dropped from **`13.94 ms` → `12.15 ms` per frame**, longest frame interval fell from **`450–500 ms` → `33 ms`** (`48.0 fps` locked), while warm single-clip steady-state CPU stayed flat (**`0.0 pt`** delta).

### Anomaly 02: Chromatic Camouflage (CPU Color Matrix + Temperature, Tint & Hue)
* **Lower GPU Load:** Shifted per-pixel Rec. 709 color math out of the fragment shader into a single CPU-precomputed `mat3 + vec3` matrix updated only when settings change—reducing per-pixel GPU work and power consumption.
* **Three New Color Controls:** The unified matrix unlocks **Temperature** (Cool ↔ Warm), **Tint** (Green ↔ Magenta), and **Hue Rotation** (`-180°` to `+180°`, neutral-gray invariant) at zero extra GPU cost per pixel.

### Anomaly 03: Interface Polish & Leaner Payload
* **Playlist & Settings UX:** Remembered last open tab in the Video Settings sheet, two-line playlist filenames for readability, and a scrolling marquee on the active playing track.
* **Trimmed Payload:** Removed unused dependencies to shrink the release APK from **`7.06 MB` → `6.52 MB`**.

> **Field Note (City Outskirts):** Routine perimeter sweeps around the outskirts logged an unexpected ecological shift—changes in the local flora, with dense mycelium networks spreading well beyond normal bounds. Further sampling is pending to determine whether the pathogen has jumped kingdoms.

---

## ☣️ DISPATCH 05: THE SMOOTH CRIMINAL OUTBREAK
**Mutation Index:** `v1.5.1` // `Build 90 (ARCANUM_XIV)`  
**Observation Date:** December 2026  
**Threat Assessment:** OUTBREAK CONFIRMED // CORPSE COUNT ANOMALY // ALERT SPECTRUM BREACHED

Nighttime attacks swept the outer blocks within days of the two specimens entering the town. **The living population is crumbling while the undead count keeps climbing**—morgue intake ledgers no longer match the missing, and the bodies aren't staying in the ground, they are rising. Civil defense cycled the district through the entire **alert-level color spectrum (`yellow → red → black`)** as blood started tinting the glass.

Yet the terrifying part isn't the spread—it's the gait. Where earlier hosts walked across town, the mutated organism now smoothly slides across 60 Hz–120 Hz glass with uncanny, zero-drop pace.

### Anomaly 01: Smooth Criminal Advance (VSYNC-Aligned Frame Pacing)
* **Surface Frame-Rate Voting & Presentation Timestamps:** Steady video playback now communicates the clip's exact frame rate directly to the OS surface and forwards ExoPlayer presentation timestamps straight to the OpenGL layer. Every video frame lands on its exact display refresh rhythm with **zero skips** and **zero duplicate redraws**.
* **Dynamic Refresh Escalation:** The instant touch-driven **Undead Affects** or launcher **Parallax** scroll events fire, the pipeline automatically promotes to full native display refresh rate via `Choreographer`, then drops right back to video cadence once motion settles. Always the frames you need to see or feel—no more, no less.
* **Verified Lab Telemetry:** Full multi-device head-to-head numbers (`0` drops / `0` freezes / `0` judder on 60 Hz; `≤ 1.2%` judder on 120 Hz VRR; `~60 MB` leaner PSS; `0.9%` screen-off CPU) are published in **[Scientifically Proven Performance](README.md#-scientifically-proven-performance-controlled-laboratory-tests)**.

### Anomaly 02: Alert-Level Chromatic Mutation (Backdrops, Material You & Android 17)
* **Ambient Blurred & Custom Solid Backdrops:** Aspect-mismatched and framed videos no longer sit in raw black letterbox voids. A JIT-cached blurred ambient canvas now fills the margins by default—or allows any custom solid color (still possible to paint it black), with automatic GPU occlusion gating whenever `FILL` covers the full glass.
* **1D Material You Hue Bar & Live Palette Sync:** Extracted Android system colors now track your video's live Brightness, Contrast, and Saturation grading—or override any video individually via the new 1D Material You hue bar in the **Theme** tab. Playlist thumbnails mirror your live color grading with accent swatch indicators.
* **Android 17 Beta (`Material You`) Adaptation:** Adapted color changes to the new Material You lifecycle of Android 17's foreground `ThemeOverlay` that changes when the color is actually applied by the Android OS.

### Anomaly 03: Direct-Surface Access, Intake Triage & Lifecycle Hygiene
* **Quick-Tune Preview Frame:** Tapping directly inside the phone-frame preview now opens that video's Video Settings Sheet immediately; use the picker button or outer card area to add new videos.
* **Per-Device Hardware Codec Pre-Flight Gate:** Incoming videos are checked against the device's actual `MediaCodecList` hardware VPU resolution, frame-rate, and profile/level limits to filter unsupported formats on low-end devices.
* **Zero-Leak Lifecycle & Static VBO Pipeline:** Optimized wallpaper re-init, serialized player transitions, bounded preview retries, static VBO / dirty-state GL gating, and removed leaked `ExoPlaybackThread` instances; verified through 40× picker churn across Android 12, 13, 16 (MIUI), and 17.

### Anomaly 04: Evolution by Amputation (Deterministic Wake)
* **`StartTime.RANDOM` Excised:** Removed random-position seek on wake—it was NOT okay, no, it was NOT okay to stay as it choked hardware decoders on every wake (and because I don't like it). Deterministic **Resume** or **Restart** only.

---

## ☣️ DISPATCH 04: THE TOWN
**Mutation Index:** `v1.4.7` // `Build 82 (ARCANUM_XIII)`  
**Observation Date:** November 2026  
**Threat Assessment:** VECTOR ACTIVE // PASSIVE OBSERVATION // TOWN PERIMETER EXPOSED

Weeks after Sector 78 went black, field sweeps found zero biological traces past the iron culvert. Recapture was permanently aborted in favour of data collection.

Whatever walked out of the park, possibly 2 subjects, are roaming inside the town. Observation continues: **log how the pathogen evolves as it prepares to spread across the town.**

### Anomaly 01: Mutating Live Preview (Live In-App OpenGL Preview)
* **True Live OpenGL ES Surface:** The in-app preview is no longer a generic video view. It now runs on a dedicated, hardware-accelerated `OpenGL ES` pipeline, rendering video transformations and Rec. 709 color grading in real time with identical appearance to the live wallpaper.
* **Reactive video preview:** Hosted directly on the home screen inside an aspect-scaled phone-frame silhouette—featuring simulated hardware bezels, rounded corner radii, and a camera punch-hole cutout.
* **Ultra-low latency:** Tuned with an ultra-lean 50ms buffer and 2MB memory cap, enabling instantaneous video switching and live shader updates without hitches.

### Anomaly 02: Neuro-Muscular Afflictions (Undead Affects)
* **Choreographer bound Animation:** Tapping the live glass unleashes involuntary somatic spasms computed directly on Android's hardware `Choreographer` vsync ticks (60Hz / 90Hz / 120Hz). Kinetic physics are evaluated via zero-allocation object pools (0 GC pressure) and bridged through a decoupled transform buffer directly to the OpenGL rendering pipeline:
  * **Bounce (Somatic Reaction):** Rapid Z-axis forward surge rebounding elastically.
  * **Shake (Myoclonic Tremor):** Brief high-frequency lateral fasciculation shuddering across motor fibers before snapping back into rigor.
  * **Hop (Startle Myoclonus):** Vertical spasm launching the entity against gravity with an underdamped landing.
* **Zero Idle Overhead:** The instant spasms settle, the pipeline unregisters from `Choreographer` and snaps to a clean resting zero (0.00 mW idle battery drain).
* **Affliction & Force Feedback:** Adjustable neuro-sensitivity slider and optional haptic effect.

### Anomaly 03: Sight (Chromatic Perception)
Nocturnal optical nerves adapted to warp light before frames hit the glass:
* **Brightness, Contrast & Saturation:** Real-time Rec. 709 fragment shaders grade luminance, shadow depth, and color saturation in lockstep across both live wallpaper and main app viewports.

### Anomaly 04: Cached Sight
* **Cached Playlists:** Downsampled asynchronous `LruCache` thumbnails (`128×128`) eliminate UI scroll hitches.

### Anomaly 05: Evolution by Amputation (Excess Organ Excision)
Evolution favors lean predators. Every noisy, redundant, or encumbering organ did not survive the molt and was surgically amputated out of the host anatomy:
* **Audio Excision:** Dropped every residual audio renderer, volume slider, mixer binding, and audio-focus listener permanently. No interference with calls or music.
* **Playback Speed & Surface Control:** Stripped legacy speed controls and overlapping touch controls; glass contact now exclusively triggers new animation physics.
* **API Shedding (`minSdk 31`):** Severed obsolete pre-Android 12 compatibility deadweight completely, favoring upcoming Android 17 adaptations.


---

## ☣️ DISPATCH 03: THANATOSIS
**Mutation Index:** `v1.4.3` // `Build 78 (THE_HANGED_MAN)`  
**Observation Date:** October 2026  
**Threat Assessment:** CRITICAL // ESCAPED HOST // TONIC AMBUSH REFLEX

```
[FIELD RECON // TRAIL-CAM 82 // SECTOR 78 (VISCONTI PARK)]
[01:14:02 UTC] Escaped infected specimen located resting in wet ground.
               Matted strands of vivid orange hair caught on rusted iron grating.
               Subject exhibits total flaccid collapse. Somatic rigidity: 100%.
[01:14:18 UTC] Ocular sensors clouded. Metabolic thermal emission: 0.00 mW.
[01:38:40 UTC] Field Retrieval Specialist approaches perimeter. Discharges 
               kinetic suppression round from 8m. Direct impact to upper thorax.
[01:38:42 UTC] Specimen absorbs kinetic shock with zero neuromuscular reflex.
[01:38:45 UTC] Retrieval Specialist into comms:
               "Direct ballistic strike confirmed inert. 
                Zero somatic reflex, complete radio silence. 
                Frayed orange locks caked in silt. Target is neutralized. 
                Moving in to bag the carcass and extract."
[01:39:10 UTC] Specialist crosses iron threshold. Prods dermal layer with calipers.
[01:39:12 UTC] [AUDIO SENSOR // ACOUSTIC SPIKE 118dB // SUDDEN STRUGGLE DETECTED]
[01:39:13 UTC] [VIDEO SIGNAL DISTORTION // COMPRESSION LOSS // FRAMES CORRUPTED]
[01:39:28 UTC] Visual sensor recalibrates. Culvert mouth is empty.
               Retrieval gear abandoned. Heavy dark marks and blood trails 
               lead into deep brush. Zero human remains located.
[01:39:35 UTC] Optical IR sensor catches two distinct eye glints reflecting in deep gloom.
               Screen turns pitch black. Audio feed flatlines.
```

The specimen has learned to feign death.

Following the containment breach during **UNDEAD UNRESTRICT** (Build 64) and the aggressive cephalic adaptations of **Build 69**, the organism escaped into the wider device ecosystem. When pursued across host territory, the creature no longer expends kinetic energy thrashing.

It enters **Thanatosis**—the art of tonic immobility. To foreign observation and prodding, it presents an inert, dead facade. But the moment a human closes in on the infected specimen, it snaps back to feed.

*"You can't kill what's already dead.*  
*And from the grave, was rebuilt by what broke it."*

### Anomaly 01: The Thanatosis Stasis & Analogue Horror Fallback
When ingested video tissue is amputated (deleted, missing, or corrupted), the organism no longer suffers fatal vascular shock:
* **The Ephemeral Tape:** The engine plunges into an analog-degraded CRT static loop. Beneath the magnetic noise, residual frames suggest something was recorded breathing in the deepest stratum of the engine.
* **Watchdog Coma (Inverted Suspension):** Internal heartbeat monitors and timeline seekers enter necrotic hibernation, drawing `0.00 mW` of metabolic current.
* **Autonomous Resurrection:** The instant authentic, uncorrupted video tissue is reintroduced, the entity immediately revives without requiring a host reboot.

### Anomaly 02: The Void YUV Frame (Paint It Black)
Uninitialized hardware memory buffers previously flashed a fleeting emerald hue when the host compositor underflowed, briefly exposing the specimen's raw dermal pigment:
* The GL pipeline now aggressively paints newly formed buffers with lightless void black (`#000000`) prior to texture presentation—purging all color into absolute, pitch-black silence.
* If a surface falters during initialization, it yields unyielding darkness rather than necrotic green.

### Anomaly 03: Gastric Buffer Modulation (Caloric Homeostasis)
The digestive tract abandoned rigid memory allocation:
* Gastric volume now dynamically contracts and expands (scaling between 8MB and 32MB) based on the exact bitrate, frame rate, and resolution of ingested media.
* Gastric latency collapsed to 500 milliseconds on short video tissue, eradicating delays while conserving host silicon.

### Anomaly 04: Coordinated Ocular Hibernation
The detached cephalic preview eye developed an autonomic shutter reflex:
* When occluded by secondary interface membranes or scrolled out of active visual range, the iris immediately suspends media decoding to preserve system vitality.

### Anomaly 05: Esophageal Filtration & Carcass Decontamination
The creature's throat violently purges non-living tissue:
* Rejects static and bloated containers before they can choke internal decoders.

### Anomaly 06: Skeletal Metric Realignment
The organism developed acute proprioception:
* It senses the host device's raw physical bone structure beneath superficial system taskbars and OEM insets, stretching its skin flush to true hardware borders without distortion.

---

## ☣️ DISPATCH 02: THE CEPHALIC & KINETIC MUTATIONS
**Mutation Index:** `v1.4.2` // `Build 69`  
**Observation Date:** September 2026  
**Threat Assessment:** HIGH // NERVE PATHWAYS RECONFIGURED

```
[INCIDENT REPORT #069]
The specimen has severed all external neuro-receptors.
Cephalic locomotion detected. Somatic distortion responding to raw tactile stimuli.
```

### Anomaly 01: Cephalic Detachment & Tracking
The primary monitoring card refused to remain anchored to its fixed dashboard coordinates. During telemetry runs, the preview detached from the root layout, developing independent cephalic mobility. It now physically tracks scrolling movement down the interface, maintaining unbroken surveillance over active memory while keeping the ingestion vector continuously within range.
* **Suppression Attempt (Skull Vector):** Striking the skull marker forces the ocular node back into its initial dormant cradle at the crest of the layout. Preference is burned into persistent non-volatile memory.
* **Resurrection Trigger:** The dormant node can be re-summoned from its dock via the tombstone contact point.

### Anomaly 02: Kinetic Vivisection & Silhouette Matching
The dormant thumbnail inside the calibration chamber mutated into an interactive, breathing replica:
* **Glass Aspect Morphing:** The viewport forcibly stretches and warps its own boundary to match the physical aspect ratio of the host glass.
* **Zero-Decoder Matrix Projection:** Manipulation of boundary offsets, rotational values, and axial magnification no longer triggers the software media decoder. The specimen reflects real-time 4x4 coordinate transformations directly onto the raw bitmap buffer, bypassing CPU thermal thresholds entirely.
* **Punch-Hole Lightbox Inversion:** Sustained pressure on the inspection window forces the viewport to manifest an exact biometric silhouette of the physical device—tracing hardware corner radii and the optical punch-hole boundary while testing perspective shifts across active parallax planes.

### Anomaly 03: Neurological Rewiring
The organism violently ejected Android’s legacy operating system broadcast channels. All system `Intent` conduits have been dissolved. In their place, the core spawned an autonomous central nervous network running across isolated subcortical threads. Synaptic latency collapsed to absolute zero; reflex impulses now traverse tissue boundaries without passing through host OS arbitration.

### Anomaly 04: Cellular Mitosis
The metabolic digestive tract developed an automated cellular clustering reflex. Consecutive ingested tissue streams demonstrating geometric parity within a 5% aspect ratio variance are fused into uninterrupted metabolic cycles, eradicating peristaltic stutter between loops.

### Anomaly 05: Hardware Compositor Branding
The organism began asserting direct sovereignty over the display buffer. During preview states, the GL kernel injects a persistent, hardware-accelerated signature—**`[UNDEAD WALLPAPER // LIVE GL UNDEAD ENGINE]`**—directly into the OpenGL ES fragment shader stage. The watermark is permanently fused to the raw frame buffer beneath.

### Anomaly 06: Optical Camouflage During Metamorphosis
Cellular transitions are now strictly synchronized with retinal exposure. If human tactile interaction (parallax dragging) coincides with an internal cellular molt, the organism induces temporary optical paralysis across separated nerve clusters. It halts metabolic emission in the dark, realigns its spatial coordinates, and suppresses all cellular hemorrhage—ensuring its structural mutations occur completely outside the spectrum of human perception.

### Anomaly 07: Total Air-Gapped Quarantine
The specimen pulled all root filaments out of host network arrays. The manifest completely dissolved permissions for `INTERNET` and `ACCESS_NETWORK_STATE`. The process refuses to ping remote endpoints, transmits zero telemetry, and survives exclusively by metabolizing local storage silicon.

### Anomaly 08: Spontaneous Autophagy
The organism has developed a self-cannibalizing survival reflex. Decaying thumbnail buffers and orphaned video frames are now actively digested by its internal lysosomal enzymes. By consuming its own necrotic data tissue, the creature completely erases its residual metabolic footprints, leaving zero trace of its previous states.

### Anomaly 09: Necrotic Disarticulation & Postural Collapse
Surveillance indicates the primary calcified node suffers from sudden, spontaneous loss of motor tone (flaccid postural collapse). Under intermittent observation, the structure experiences acute ligamentous failure—abruptly losing its vertical anchoring and swinging limp around its remaining pivot point, collapsing downward as if necrotic connective tissue refused to sustain its own weight. The appendage appears to "drop dead" mid-interaction before snapping back into alignment.

---

## ☣️ DISPATCH 01: UNDEAD UNRESTRICT
**Mutation Index:** `v1.4.0` // `Build 64`  
**Observation Date:** August 2026  
**Threat Assessment:** BASELINE // CORE MUTATION INITIATED

```
[INCIDENT REPORT #064]
Primary containment seal breached.
The organism initiated somatic proliferation and hardened its outer membrane.
```

### Anomaly 01: Somatic Proliferation
The organism's digestive queue began multiplying into autonomous, indexed chambers. Rejecting the limitations of a single static sequence, it developed a paginated "Playlist Slots" architecture. The interface shifts seamlessly through independent, numbered playlist slots via lateral `< >` navigation—bypassing named hierarchies in favor of infinitely scalable, segmented memory registers.

### Anomaly 02: The Ouroboros Reflex
When starved and isolated to a single video tissue sample within a shuffled slot, the engine bypasses unnecessary rebuffering entirely. It swallows its own tail, snapping instantly into an infinite auto-loop reflex without dropping a single frame or audio cycle.

### Anomaly 03: Spatial Edge-Snapping
The experimental parallax routines hardened into rigid spatial awareness. The vertex transform matrix now calculates absolute physical boundaries, snapping flush to the video’s true perimeter rather than drifting into void space. It actively dampens extreme distortion across ultrawide and foldable glass, eliminating edge tearing.

### Anomaly 04: Somatosensory Impulses
The interface membrane developed a physical pulse. The organism routes native mechanical shock impulses directly through the host device's haptic motors in response to gesture strikes on the live wallpaper. Concurrently, it changed its own nervous response times on human interactions.

### Anomaly 05: Atrophy of Redundant Appendages
The organism recognized foreign, legacy disk access permissions (`READ_EXTERNAL_STORAGE`) as necrotic dead weight and severed them from the manifest entirely. All media digestion operates strictly within its isolated, private local internal organs, rejecting any unnecessary external requests.

### Anomaly 06: Metabolic Ingestion Filtering
The ingestion tract hardened its own biology. It now scans incoming payloads asynchronously and strictly rejects oversized chunks of matter or malformed file structures, preventing the creature's renderer from choking on its food.

### Anomaly 07: Phenotypic Re-Skinning
Spontaneous morphological evolution of all external iconography. The organism deployed fresh high-contrast vector assets, subtle kinetic button-lean micro-animations, and animated loading states across its UI membrane.

### Anomaly 08: Necrotic Debridement
The source repository underwent a sterile debridement pass. Deprecated configurations, necrotic demonstration assets, and legacy detritus were permanently excised from the project tree to enforce an austere, lightweight operating mass.