# HeliBoard Fast measurements

For a 45 ms synthetic press, the editor received letters in **3.49 ms** with Fast and **49.70 ms** with the previously installed keyboard. Fast sends ordinary English letters on contact, so it saves the wait for finger lift. The speedup depends on how long each tap lasts.

## Physical phone

One ARM64 phone running Android API 37, portrait, English QWERTY, autocorrect enabled, using the same test field and tap coordinates. The previous IME was HeliBoard Debug 4.3-beta2. Its exact source revision is unknown. Fast was the signed release build from this branch. They have separate settings and dictionaries. This is a comparison of the two installations, including their different defaults.

All times below are milliseconds after the asynchronous DOWN injection call returned. The editor column measures the first matching text change. Frame measures the editor's frame submission callback. The display can present that frame later. The test does not capture the digitizer or screen scanout.

| 45 ms press | Previous median | Fast median | Previous p95 | Fast p95 | Median speedup |
|---|---:|---:|---:|---:|---:|
| Letter reaches editor | 49.70 | 3.49 | 51.65 | 5.23 | 14.2× |
| Letter frame submitted | 60.42 | 11.77 | 64.16 | 13.72 | 5.1× |
| Space reaches editor | 56.82 | 3.81 | 105.84 | 5.25 | 14.9× |
| Space frame submitted | 66.27 | 11.04 | 116.33 | 13.17 | 6.0× |

The test repeated the same sentence three times per timing and keyboard, covering 105 letters and 27 spaces per run. Each final text matched exactly. Here is how the median changed with the simulated hold duration.

| Hold / target interval | Letter to editor, previous → Fast | Letter to frame, previous → Fast | Space to editor, previous → Fast |
|---|---:|---:|---:|
| 20 / 75 | 25.78 → 3.20 | 35.49 → 11.87 | 50.54 → 3.72 |
| 45 / 100 | 49.70 → 3.49 | 60.42 → 11.77 | 56.82 → 3.81 |
| 70 / 120 | 74.55 → 3.62 | 84.89 → 11.74 | 118.00 → 3.42 |

An additional Fast run at a target 58 ms interval and 22 ms hold produced all 176 characters correctly. Median letter delivery was 3.14 ms and p95 was 4.21 ms.

### Timing cross-checks

The harness can spend about 10 ms inside Android's injection call. These two checks use the same 45 ms run and different starting points.

| Starting point | Letter to editor, previous → Fast | Letter to frame, previous → Fast |
|---|---:|---:|
| Before calling UiAutomation, including injection overhead | 59.67 → 12.55 | 70.71 → 21.27 |
| Arrival of the independent dispatch marker in the test activity | 49.45 → 2.70 | 60.23 → 11.09 |

Input dispatch and editor scheduling vary by device and app. Near the left and right screen edges this phone sometimes delayed taps until UP. The new portrait gutter moves the centers of Q and P inward. Both keyboards were measured with `-e rows 1990,2182,2376,2568 -e inset 29` so the positions matched. Extreme edge taps can still be delayed.

### Time inside the keyboard

Two additional runs used the [optional timing patch](ime-timing.patch) with 45 ms presses. All 210 letters and 54 spaces returned timings. The signed distribution APK excludes the patch.

| Time from DOWN entering the keyboard view | Letter median / p95 | Space median / p95 |
|---|---:|---:|
| Return from the text edit call | 0.400 / 0.657 | 0.606 / 1.202 |
| Completion of the DOWN handler | 0.690 / 1.128 | 0.987 / 1.871 |
| Editor text changed | 1.830 / 2.789 | 1.998 / 3.486 |

Sub-millisecond figures describe keyboard processing. They exclude the time before Android delivered the touch and the time spent waiting for the editor and display.

## Other checks

Both the phone and the ARM64 emulator passed checks for sliding, jitter, capitalization, overlapping thumbs, rolling across space, immediate space, double-space punctuation, cancellation, preserving `AF` and `af`, and correcting and undoing `teh`. The emulator also checked the settings for release typing, space swipes and the space bar label.

On the emulator, an optimized release of `69b442a` served as a second baseline. With the same 45 ms simulated holds, median letter delivery was 47.83 ms on that build and 3.79 ms on Fast. Median space delivery was 52.33 ms and 2.16 ms respectively. Emulator timing is sensitive to host load, so the physical phone is the primary comparison.

With the same optional English emoji dictionary installed in both emulator keyboards, three runs each of `:smiling face with hearts` gave median letter delivery of 48.03 ms on the comparison build and 3.42 ms on Fast. The colon was entered before each run. These figures cover text entry during an inline search. Emoji result display and selection were checked separately.

See [the test instructions](README.md) for the commands, the tap sequence and definitions.
