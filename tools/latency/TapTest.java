// SPDX-License-Identifier: GPL-3.0-only
package local.heliboard.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.graphics.PointF;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.WindowInsets;
import java.util.ArrayList;
import java.util.Locale;

/** Inject actual touch streams into the IME window and time the resulting EditText updates. */
public final class TapTest extends Instrumentation {
    private Bundle args;
    private UiAutomation input;
    private ProbeActivity activity;
    private int width;
    private String[] rows;
    private int inset;
    private volatile boolean ready;

    @Override public void onCreate(Bundle options) { args = options; start(); }

    private int number(String name, int fallback) {
        return Integer.parseInt(args.getString(name, Integer.toString(fallback)));
    }

    private static final String[] KEYS = {"qwertyuiop", "asdfghjkl", "^zxcvbnm<", " "};

    PointF point(char key) {
        for (int row = 0; row < KEYS.length; row++) {
            int i = KEYS[row].indexOf(key);
            if (i == -1) continue;
            float x = width * .5f + (width - 2 * inset) * (i - (KEYS[row].length() - 1) / 2f) / 10f;
            return new PointF(x, Float.parseFloat(rows[row]));
        }
        throw new IllegalArgumentException("Use lowercase QWERTY letters and spaces");
    }

    void inject(MotionEvent e) {
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            if (!input.injectInputEvent(e, false)) throw new IllegalStateException("Touch injection failed");
        } finally {
            e.recycle();
        }
    }

    void touch(int action, long down, PointF p) {
        inject(MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, p.x, p.y, 0));
    }

    boolean matches(String expected) {
        boolean[] match = new boolean[1];
        runOnMainSync(() -> match[0] = expected.contentEquals(activity.editor.getText()));
        return match[0];
    }

    int cursor() {
        int[] position = new int[1];
        runOnMainSync(() -> position[0] = activity.editor.getSelectionStart());
        return position[0];
    }

    void prepareSample(ProbeActivity.Sample sample) {
        runOnMainSync(() -> {
            WindowInsets insets = activity.editor.getRootWindowInsets();
            ready = activity.hasWindowFocus() && insets != null && insets.isVisible(WindowInsets.Type.ime());
            width = activity.editor.getWidth();
            if (ready) {
                int keyboardHeight = insets.getInsets(WindowInsets.Type.ime()).bottom;
                int screenHeight = activity.getWindowManager().getCurrentWindowMetrics().getBounds().height();
                for (String row : rows) {
                    int y = Integer.parseInt(row);
                    if (y < screenHeight - keyboardHeight || y >= screenHeight
                            - insets.getInsets(WindowInsets.Type.navigationBars()).bottom) ready = false;
                }
            }
            if (ready && sample != null) {
                activity.pending.add(sample);
                activity.current = sample;
            }
        });
        if (!ready || inset < 0 || inset > width / 5)
            throw new IllegalStateException("Probe or keyboard no longer visible");
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            input = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            boolean measureIme = number("timing", 0) == 1;
            activity = (ProbeActivity) startActivitySync(new Intent(getTargetContext(), ProbeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra("timing", measureIme)
                    .putExtra("caps", number("caps", 0) == 1));
            SystemClock.sleep(1500);
            boolean marker = number("marker", 0) != 0;
            if (marker) runOnMainSync(activity::showMarker);
            SystemClock.sleep(500);
            int hold = number("hold", 45), interval = number("interval", 95);
            if (hold < 1 || interval <= hold) throw new IllegalArgumentException("Invalid timing");
            rows = args.getString("rows").split(",");
            if (rows.length != KEYS.length) throw new IllegalArgumentException("Expected four row centers");
            inset = number("inset", 0);
            if (args.containsKey("check")) {
                new TouchChecks(this).run(args.getString("check"));
                result.putString("stream", "Passed " + args.getString("check"));
                finish(Activity.RESULT_OK, result);
                return;
            }
            // Start an inline query before timing its letters. The optional English emoji
            // dictionary needs to be installed in both keyboards for this comparison.
            boolean emoji = number("emoji", 0) != 0;
            if (emoji) {
                prepareSample(null);
                sendStringSync(":");
                SystemClock.sleep(250);
                if (!matches(":")) throw new IllegalStateException("Could not prime inline emoji query");
            }
            String text = args.getString("phrase", "the quick brown fox jumps over the lazy dog ").replace('_', ' ');
            ArrayList<ProbeActivity.Sample> samples = new ArrayList<>();
            for (int rep = 0; rep < number("repeat", 1); rep++) {
                inset = number("inset", 0) + rep * number("insetStep", 0);
                for (char key : text.toCharArray()) {
                    ProbeActivity.Sample s = new ProbeActivity.Sample(key, samples.size() + (emoji ? 1 : 0));
                    prepareSample(s);
                    PointF p = point(key);
                    samples.add(s);
                    long start = SystemClock.uptimeMillis();
                    s.down = System.nanoTime();
                    touch(MotionEvent.ACTION_DOWN, start, p);
                    s.sent = System.nanoTime();
                    long reference = marker ? SystemClock.uptimeMillis() : start;
                    SystemClock.sleep(Math.max(0, reference + hold - SystemClock.uptimeMillis()));
                    s.up = System.nanoTime();
                    touch(MotionEvent.ACTION_UP, start, p);
                    SystemClock.sleep(Math.max(0, start + interval - SystemClock.uptimeMillis()));
                }
            }
            SystemClock.sleep(400);
            StringBuilder csv = new StringBuilder("\nkey,hold_ms,editor_ms,draw_ms,frame_ms,send_ms,dispatch_ms");
            if (measureIme) csv.append(",ime_down_ms,listener_ms,edit_start_ms,edit_sent_ms,ime_end_ms");
            csv.append('\n');
            for (ProbeActivity.Sample s : samples) {
                csv.append(s.key == ' ' ? "space" : Character.toString(s.key));
                for (long t : new long[] {s.up, s.changed, s.drawn, s.committed, s.sent, s.dispatched}) {
                    csv.append(t == 0 ? ",NA" : String.format(Locale.ROOT, ",%.3f", (t - s.down) / 1e6));
                }
                if (measureIme) {
                    if (s.imeTimes == null) csv.append(",NA,NA,NA,NA,NA");
                    else for (long t : s.imeTimes) {
                        csv.append(t == 0 ? ",NA" : String.format(Locale.ROOT, ",%.3f", (t - s.down) / 1e6));
                    }
                }
                csv.append('\n');
            }
            StringBuilder expected = new StringBuilder();
            if (emoji) expected.append(':');
            for (ProbeActivity.Sample s : samples) expected.append(s.key);
            result.putBoolean("matched", matches(expected.toString()));
            if (measureIme) result.putString("timing", activity.timingConnections + " probe connections, "
                    + activity.timingMessages + " timing replies, " + activity.noFocus + " unfocused, "
                    + activity.invalid + " invalid, " + activity.early + " early, delta=" + activity.delta);
            result.putString("stream", csv.toString());
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("stream", e.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
