# Timeline baseline (A15 B0)

**Emulator, not a phone. Not the gate.** These numbers come from slot 2's emulator. W3 § 18's gate (G7 of the plan) is run on
a mid-range phone and judged by A15 § 10's fixed thresholds only: the operator decided on 2026-11-29 «Лише абсолютні пороги»
(absolute thresholds only), so there is no stock column and no "stock + 10 %" rule. These numbers say where the emulator stands
and are measured under the phone's conditions (animations on); they are no gate.

## What was measured

| | |
|---|---|
| Build | `fix/android-timeline-fling-crash` `f45b8538c2` (on `main` `84ddc29b93`: Spiral's timeline with the fling crash fixed), the app's `benchmark` build type: release with its libraries' release variants, R8, not debuggable, profileable, debug-signed, the dev stack |
| Device | `Spiral_API_37` (`sdk_gphone64_arm64`, API 37, 4 cores), Apple-silicon host, plugged in, battery 100 %; its display has one mode, 60 Hz. **Animation scales 1.0** (window, transition, animator): the system's default, set by `TimelineBenchmark` before the app starts and put back after (`emu.py prepare` sets them to 0 for the walks) |
| Network | the local dev stack over `adb reverse`, idle: nothing was sent to the room during the run (not airplane mode, which doesn't cut `adb reverse`) |
| Data | R500 of the room seeding script of Spiral's dev stack (not published: it needs that stack): 500 timeline rows of W3 § 18's mix (reactions and thread replies on top, as they are no rows), from its own generator, unencrypted, two throwaway accounts (deleted after) |
| Compilation | `CompilationMode.Partial()`: the libraries' baseline profiles, installed by profileinstaller |
| Runs | 10 measured iterations each, 2026-11-29 03:35–03:50; a warm test first runs its scenario once unmeasured, since `Partial()` kills the app while it installs the profile, which would make the first warm iteration a cold one |
| Raw results | `results/2026-11-29-emulator-fling-fix-benchmarkData.json` (Macrobenchmark's JSON of this run, trimmed to per-iteration summaries); B0's first run, G6 only, in `results/2026-11-29-emulator-benchmarkData.json` |

## Numbers

| # | Scenario | Result | A15 § 10 / W3 § 18 (phone) |
|---|---|---|---|
| G1 | Fling 5 screens up and 5 down, warm | 16 065 frames: overrun P95 −8.0, P99 4.0 ms; 2.9 % janky (overrun > 0); 1 frame over 100 ms (longest overrun 125.2 ms, 100.1 ms CPU) | P95 ≤ 0, P99 ≤ 8 ms, ≤ 3 % janky, none > 100 ms |
| G2 | The same in a process started for the iteration | 15 016 frames: overrun P95 3.0, P99 19.8 ms; 10.4 % janky; none over 250 ms (longest overrun 246.3 ms, 176.5 ms CPU), 6 over 100 ms | P95 ≤ 8 ms, none > 250 ms |
| G6 | Open R500 from the chat list, warm | settled median 739.7 ms (min 720.8, max 754.6); main-thread frame work median 73.6 ms; its 428 frames' overrun P95 2.7, P99 14.6 ms, longest frame 32.7 ms CPU | first full frame ≤ 350 ms |
| G6 | The same, first open in a process started for the iteration | settled median 756.9 ms (min 738.3, max 806.6); main-thread frame work median 145.4 ms; its 416 frames' overrun P95 21.4, P99 48.4 ms, longest frame 76.5 ms CPU | ≤ 900 ms |

"Settled" (`OpenRoomMetric`, `OpeningWindow`) is from the tap's UP event to the end of the last frame that did work in the
measured block, which ends once the room's first message bubble is on screen. It has to be one burst of frames: a pause of
100 ms without frame work (a loading view standing still, say) fails the iteration rather than end the window early. It
includes the navigation's animation and whatever else animates as the room comes in (about 41 frames), so it is an upper
bound of W3's "first full frame"; the app marks no trace section of its own, so nothing nearer is readable without changing
the app.

Read against A15 § 10's phone thresholds, the emulator's G1 meets three of its four (P95 −8.0 ≤ 0, P99 4.0 ≤ 8 ms, 2.9 % ≤ 3 %)
and misses "none over 100 ms" by one frame; G2 meets both, the longest frame 3.7 ms under 250 ms. One G2 iteration drew 736
frames where the others drew 1 342–1 689: its flings were cut short, not the app (no crash, the iteration passed). They are the
emulator's numbers, not the gate.

**The crash, fixed.** B0's first run (2026-11-29 01:22, 01:23, 01:27) crashed in every G1 and G2:
`IllegalArgumentException: LayoutNode … not found in RectList` in Compose UI 1.12.1's `RectManager.indexInRectList` (BOM
2026.09.00). The cause was the row's own layout: `SpiralEventRowContent` aligned the avatar by an alignment line of the bubble
(`alignBy(BubbleBottom)`), and a `Row` reading a child's alignment line lays out (places) that child's subtree while the row is
still being measured. When the lazy list's prefetch premeasured a row, its subtree was placed under a parent that was never
placed, and `RectManager` threw on the parent's cached index. It did not depend on the animation scales: the debug build crashed
with them at 0 too, flung by `adb shell input swipe` (why B0's UiAutomator flings at 0 didn't crash was not looked into; the
likeliest reason is that Compose's fling runs on the animator scale, so at 0 it stops when the finger lifts and prefetches
little). `f45b8538c2` lays the row out in one pass (`AvatarOnBubbleLayout`); the counts on slot 2's emulator, R500:

| Build | Before (`84ddc29b93`) | After (`f45b8538c2`) |
|---|---|---|
| debug, scales 1.0, 10 rounds of 5 flings up and 5 down per cold start | crashed in 4 of 4 runs, within 20 flings | 0 crashes in 3 runs, 300 flings |
| debug, scales 0, the same | crashed in round 1 | 0 crashes in 100 flings |
| benchmark (R8), scales 1.0, the same | B0: crashed in 3 of 3 benchmark runs | 0 crashes in 200 flings, then this table's 20 G1/G2 iterations |

Repro for Compose (not filed; the operator's call): `LazyColumn` items whose `Row` does `alignBy(line)` on a `Column` that gets `line`
from a nested `layout(…, alignmentLines = …)`; fling a few hundred with `input swipe` → "not found in RectList" (UI 1.12.1).

Not measured: G3–G5, G7–G9 (they need events sent during the run or composition tracing), at the first unread, R2000 and RDM.
The seed can't make R500E2EE (no crypto over the client-server API) or notice cards (only this server's agent makes one).

## On a phone, 2026-12-15

**A budget phone, at its own 90 Hz (11.1 ms a frame), not the gate's 60 Hz, so this is no pass or fail of G1 and G2.** Xiaomi
24040RN64Y: Helio G85 (MT6769), Mali-G52, 1080 x 2460, Android 16 on HyperOS; charging, battery 35–37 °C, thermal status 0.
The `benchmark` build of `main` `b0f75c2e07`, compiled `speed-profile`; the dev stack over `adb reverse`; animation scales 1.0.
Ten quick `input swipe`s, five each way, four rounds, read from `dumpsys gfxinfo`: not the Macrobenchmark's flings, see below.

| List | Frame P50 / P90 / P95 / P99, ms | GPU P50 / P90, ms | Over 100 ms |
|---|---|---|---|
| Feed, warm | 10 / 14 / 17 / 27 | 4 / 5 | 0 of 4 002 |
| Feed, new process | 8 / 12 / 15 / 32 | 4 / 5–6 | 0 of 3 974 |
| R500, warm | 29 / 42 / 46 / 57 | 14–15 / 19–20 | 0 of 9 768 |
| R500, new process | 29 / 46 / 57 / 77 | 15–16 / 21–22 | 14 of 5 980 (longest 150 ms) |
| 150 rows, 30 of them interactive posts, warm | 30 / 42 / 48 / 57 | 14–15 / 19–20 | 0 of 9 056 |
| The same, new process | 30 / 44 / 48 / 65 | 15 / 21 | 2 of 8 936 |

What reached the screen (`dumpsys SurfaceFlinger --timestats`): the Feed showed a frame at every refresh; R500 came a refresh late
in 19–24 % of its frames and the chat with posts in 24–27 %. Six cold starts took 974–1 161 ms (`am start -W`). Opening a room
was not measured on the phone.

**Why the chat is slow: the GPU, on what lies behind the text.** R500 warm, two rounds each, one part of the drawing left out at a time
(a trial build, not in `main`):

| Drawn | Frame P50 / P90, ms | GPU P50 / P90, ms |
|---|---|---|
| Everything (three runs) | 29 / 40–42 | 14–15 / 19–20 |
| Without the shadows | 22 / 34 | 10 / 16 |
| Without the background picture | 23 / 36 | 10 / 16–17 |
| Without the bubble's clip (its fill drawn in the shape instead) | 23 / 32 | 11 / 15–16 |
| Without shadows and clip | 16 / 25 | 8 / 9–10 |
| Without all three | 13 / 22 | 6 / 6 |
| The shadow only where it shows round a bubble, no clip, the picture kept | 19 / 27 | 9 / 12 |

The last row showed 0.1–0.3 % late frames against 22–24 % for everything, run one after the other, and the same screen (text bubbles,
dark theme) pixel for pixel. A change for `main` has to keep the clip for what reaches a bubble's corners: pictures and the ripple.

**After the change** (the shadow only round a solid surface; a text bubble cut at its straight edges, its fill in the shape, the ripple
alone clipped to it; pictures, voice messages and posts still clipped). The same phone, swipes and rooms, three rounds each, the same evening:

| List | Frame P50 / P90 / P95 / P99, ms | GPU P50 / P90, ms | A refresh late |
|---|---|---|---|
| R500, warm, just before | 30 / 42 / 48 / 57 | 14–15 / 19–20 | 22–24 % (earlier that day) |
| R500, warm, after | 22 / 34 / 40 / 48 | 10 / 15 | 2–6 % |
| R500, new process, after | 22 / 36 / 46 / 65 (8 of 5 994 over 100 ms, longest 125) | 10 / 16–18 | not counted |
| The chat with posts, warm, after | 27 / 40 / 46 / 57 | 11–12 / 17–18 | 8–10 % (24–27 % before) |
| Feed, warm, after | 9 / 14 / 16 / 26 | 4 / 5 | not counted |

What is left is the background picture and the clip of the bubbles whose content reaches the corners.

HyperOS: `Partial()` fails there (a broadcast to an app that isn't running is held back), so start the app, send
`androidx.profileinstaller.action.INSTALL_PROFILE` to it, run `cmd package compile -m speed-profile -f <package>` and pass
`-e spiral.compiled yes`. Simulated touches need its own switch, "USB debugging (Security settings)". UI Automator took over a minute per iteration and
its slower gesture drew only 212–354 frames, so the Feed's two Macrobenchmark runs (overrun P95 -0.0 and -1.2, P99 18.3 and 25.3 ms)
say less than the swipes above.

## How

1. Two throwaway accounts on a homeserver of one's own and a room "Bench R500" of the mix above, sent by the second account,
   unencrypted (Spiral's dev stack seeds it with a script that isn't published, in 70 s). `flingPosts*` reads "Bench Posts", a chat
   with 30 interactive posts, which the same script makes when asked for `Posts`.
2. `./gradlew :app:assembleGplayBenchmark :benchmark:timeline:assembleBenchmark`. The `benchmark` variant exists
   only for the dev stack (`-Dspiral.server` unset): it is debug-signed (`isBuiltForServer`).
3. Install `app/build/outputs/apk/gplay/benchmark/app-gplay-benchmark.apk`, sign in as the owner once, "Not now" to
   notifications, tick "Do not show this again" on the push dialog (until A13), open "Bench R500" and scroll it to its start.
   When the account has another client (the debug app), the new one asks to confirm the identity: "Can't confirm?", reset it
   (a throwaway account).
   Leave the animation scales as they are: the benchmark sets them to 1.0 for its run and puts them back.
4. Run on one emulator or phone only (Gradle's `connected…` task would use every device attached):
   `adb -s <serial> install -r -t benchmark/timeline/build/outputs/apk/benchmark/timeline-benchmark.apk`, then
   `adb -s <serial> shell am instrument -w -e class md.spiral.benchmark.timeline.TimelineBenchmark
   -e androidx.benchmark.suppressErrors EMULATOR md.spiral.benchmark.timeline/androidx.test.runner.AndroidJUnitRunner`
   (about 15 minutes); the JSON and traces are in `/sdcard/Android/media/md.spiral.benchmark.timeline/`. The metric's own
   tests: the same with `-e class md.spiral.benchmark.timeline.OpeningWindowTest` (no app needed).
5. On a phone: the same without `suppressErrors`, 60 Hz pinned (`settings put system peak_refresh_rate 60`), charged and cool,
   and judged against A15 § 10's thresholds.
