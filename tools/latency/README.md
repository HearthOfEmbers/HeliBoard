# HeliBoard Fast

The `fast` build is an optimized ARM64 release with its own app ID, `helium314.keyboard.fast`. It can stay installed alongside HeliBoard and HeliBoard Debug. Each app keeps its own preferences and dictionaries.

## Typing

- **Preferences → Type on touch** enters English letters on contact in ordinary text fields that support composition. Keep your finger down and move into another letter to replace the one you just typed. Small movements near the boundary leave it alone. Starting a second tap locks in the first letter. Switch this setting off to restore release typing and letter long presses.
- **Preferences → Instant space** appears when Type on touch is enabled. It enters spaces on contact. Turn it off to swipe or long-press the space bar again. With this off, the next letter can still confirm an overlapping space tap before either finger lifts. Passwords, address fields, selection edits, touch exploration and active glide input use conventional handling.
- **Appearance → Show space bar label** controls the language name and any custom text. It starts off in a fresh install. The Slate theme follows day and night mode.
- **Text correction** still offers alternatives. English acronyms of two to five capitals keep their spelling. At modest correction strengths the keyboard also avoids most two-letter substitutions. Typing `teh` and space still allows `the`, and Backspace can undo it. If the latest lookup stalls at a word boundary, Type on touch waits up to 16 ms for that result, then keeps the literal word.

## Build

Use JDK 21, Android SDK 37 and NDK 28.0.13004108. Set `ANDROID_HOME` and add the SDK's platform-tools and build-tools binaries to `PATH`. Run from the repository root.

```sh
./gradlew :app:assembleFast :app:testRunTestsUnitTest
```

Gradle writes the unsigned APK under `app/build/outputs/apk/fast/`. Sign it with a private key you control. Keep the same key for in-place updates. Never put a keystore or password in source control. For example, with a local key and password file in the ignored `.signing` directory, use

```sh
mkdir -p dist
apksigner sign --ks .signing/fast.p12 --ks-pass file:.signing/fast.password \
    --out dist/HeliBoard-Fast-arm64.apk app/build/outputs/apk/fast/*.apk
apksigner verify --verbose dist/HeliBoard-Fast-arm64.apk
adb install --no-incremental -r dist/HeliBoard-Fast-arm64.apk
```

## Measure another build

The probe has a dedicated empty Android EditText, no app permissions and no keyboard instrumentation. It requests autocorrection and disables personalized learning in the field. It generates synthetic touches and reports their expected keys and timing. The editor checks the resulting text and reports a boolean. Use a test device or an unlocked, idle phone in portrait mode. Select the target IME first. Keep other apps and overlays out of the way during a run.

1. Set `ANDROID_SERIAL` if multiple devices are attached. Set `ANDROID_JAR` first if the installed SDK's android.jar is outside `$ANDROID_HOME/platforms/android-37.0`. Build the probe with `tools/latency/build-probe` and install it with `adb install --no-incremental -r tools/latency/build/probe.apk`.
2. Open the test field with `adb shell am start -n local.heliboard.probe/.ProbeActivity`. Check the QWERTY row centers, including the space row, in physical screen pixels. Set `rows` and horizontal gutter `inset` accordingly. The example below uses 1216 × 2688 with the Fast portrait defaults. Use the same coordinates for both builds when they fall inside the same keys.
3. Run the timer. Each run opens a fresh probe field and checks focus, keyboard visibility and row bounds before taps. Do not interact with the device until it finishes.

```sh
mkdir -p dist
adb shell am instrument -w -r -e rows 1990,2182,2376,2568 -e inset 29 \
    -e marker 1 -e repeat 3 -e hold 45 -e interval 100 \
    local.heliboard.probe/.TapTest > dist/run.csv
python3 tools/latency/report.py --from-send dist/run.csv
python3 tools/latency/report.py --from-dispatch dist/run.csv
python3 tools/latency/report.py dist/run.csv
```

For functional tests replace the timing options with `-e check slide`, `overlap`, `instantSpace`, `doubleSpace`, `rollingSpace`, `capital`, `acronym`, `short`, `correction` or `cancel`. Add `-e caps 1` for `capital`. Use `cursor` with Instant space off and horizontal cursor swipe enabled. Use `release` with Type on touch off. A successful check prints `Passed` and ends with `INSTRUMENTATION_CODE: -1`.

To time an inline emoji query, install the same English emoji dictionary in both IMEs and use `-e emoji 1 -e phrase smiling_face_with_hearts -e repeat 1`. The probe enters a colon before starting the timer. Remove the temporary app when finished with `adb uninstall local.heliboard.probe`.

### Measuring inside the IME

The normal build contains no timing hooks. For separate diagnostics on a test device, apply the opt-in patch, build and sign a separate test APK, and run the timing command above with `-e timing 1` added. For example, in a clean checkout, use

```sh
git apply tools/latency/ime-timing.patch
./gradlew :app:assembleFast
# Sign and install this diagnostic build, then run the probe with -e timing 1.
python3 tools/latency/report.py --stages dist/run.csv
git apply -R tools/latency/ime-timing.patch
./gradlew :app:assembleFast
# Sign and reinstall the regular build.
```

The instrumented IME replies to the local test field via a private command after processing DOWN. The reply contains five monotonic timestamps. These cover entry into the keyboard view, calling the key listener, the start and return of the last text-changing call, and completion of DOWN handling. Only compare samples that have all five timestamps. The timestamps within a sample come from one device. Differences of independently summarized medians need not equal the median of per-tap differences.

## Reading the timing

With `marker=1`, the requested hold runs from return of asynchronous DOWN injection until just before UP injection. The interval is the target time between starts of injection calls. Default input is the 44-character sentence `the quick brown fox jumps over the lazy dog ` including the trailing space. Each repetition has 35 letters and 9 spaces. The probe refuses to summarize a run with mismatched final text.

- Default times start just before calling UiAutomation. They include test-harness setup inside the injection call.
- `--from-send` starts at the return of the DOWN injection call. This removes most of the harness overhead. It approximates delivery, which can overlap the call.
- `--from-dispatch` uses arrival of an independent ACTION_OUTSIDE notification in a small window owned by the test activity. This cross-check has its own scheduling delay and may be missing near gesture edges.
- Editor time ends at the first matching text change. Draw ends at the EditText's onDraw return. Frame ends at Android's frame commit callback. This measures submission to the graphics pipeline. Panel scanout, digitizer sampling and physical finger-to-pixel latency require separate measurement.

See [device results](RESULTS.md) for measurements and limitations.
