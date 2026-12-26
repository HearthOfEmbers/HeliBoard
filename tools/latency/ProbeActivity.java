// SPDX-License-Identifier: GPL-3.0-only
package local.heliboard.probe;

import android.app.Activity;
import android.graphics.Canvas;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.widget.EditText;
import android.widget.PopupWindow;
import android.widget.TextView;
import java.util.ArrayDeque;

/** Separate editor process. No IME instrumentation or keyboard permissions needed. */
public final class ProbeActivity extends Activity {
    static final String TIMING_COMMAND = "local.heliboard.probe.TIMING";
    static final class Sample {
        final char key;
        final int index;
        long down, up, sent;
        volatile long dispatched, changed, drawn, committed;
        volatile long[] imeTimes;
        Sample(char key, int index) { this.key = key; this.index = index; }
    }

    final ArrayDeque<Sample> pending = new ArrayDeque<>();
    private final ArrayDeque<Sample> awaitingDraw = new ArrayDeque<>();
    EditText editor;
    Sample current;
    volatile int timingConnections, timingMessages;
    volatile int noFocus, invalid, early;
    volatile long delta;
    private PopupWindow marker;

    // Show a non-focusable test indicator in our own editor during synthetic taps only.
    // Android dispatches ACTION_OUTSIDE to this window alongside DOWN to the IME. Its
    // arrival is an independent estimate of dispatch time. No touch coordinates are read.
    void showMarker() {
        TextView status = new TextView(this);
        status.setText("Timing taps");
        status.setTextColor(0xff548bca);
        marker = new PopupWindow(status, -2, -2, false);
        marker.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        marker.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        marker.setOutsideTouchable(true);
        marker.setTouchInterceptor((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE && current != null
                    && current.dispatched == 0 && hasWindowFocus()) current.dispatched = System.nanoTime();
            return true;
        });
        marker.showAtLocation(editor, Gravity.TOP | Gravity.END, 40, 80);
    }

    @Override protected void onStop() {
        if (marker != null) marker.dismiss();
        super.onStop();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        editor = new EditText(this) {
            @Override public InputConnection onCreateInputConnection(EditorInfo info) {
                InputConnection base = super.onCreateInputConnection(info);
                if (base == null || !TIMING_COMMAND.equals(info.privateImeOptions)) return base;
                timingConnections++;
                return new InputConnectionWrapper(base, false) {
                    @Override public boolean performPrivateCommand(String action, Bundle data) {
                        if (!TIMING_COMMAND.equals(action)) return super.performPrivateCommand(action, data);
                        timingMessages++;
                        long[] times = data == null ? null : data.getLongArray("times");
                        if (current == null || !hasWindowFocus()) noFocus++;
                        else if (times == null || times.length != 5) invalid++;
                        else if (times[0] < current.down) { early++; delta = times[0] - current.down; }
                        else current.imeTimes = times;
                        return true;
                    }
                };
            }
            @Override protected void onTextChanged(CharSequence text, int start, int before, int count) {
                super.onTextChanged(text, start, before, count);
                // Retain outstanding samples when one update trails the next key, e.g. a
                // space waiting on autocorrect. A run is valid only for exact output text.
                while (!pending.isEmpty()) {
                    Sample s = pending.getFirst();
                    if (s.index >= text.length() || Character.toLowerCase(text.charAt(s.index)) != s.key)
                        break;
                    s.changed = System.nanoTime();
                    awaitingDraw.add(pending.removeFirst());
                    getViewTreeObserver().registerFrameCommitCallback(() -> s.committed = System.nanoTime());
                }
            }
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                while (!awaitingDraw.isEmpty()) awaitingDraw.removeFirst().drawn = System.nanoTime();
            }
        };
        boolean dark = getResources().getConfiguration().isNightModeActive();
        editor.setBackgroundColor(dark ? 0xff11141a : 0xfffafbfe);
        editor.setTextColor(dark ? 0xffe5e8ef : 0xff191c22);
        editor.setHintTextColor(dark ? 0xff9299a5 : 0xff676e79);
        editor.setHint("Start typing");
        editor.setTextSize(21);
        editor.setPadding(52, 145, 52, 28);
        editor.setGravity(Gravity.TOP | Gravity.START);
        int flags = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT |
                InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        if (getIntent().getBooleanExtra("caps", false)) flags |= InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
        editor.setInputType(flags);
        if (getIntent().getBooleanExtra("timing", false)) editor.setPrivateImeOptions(TIMING_COMMAND);
        editor.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        setContentView(editor);
        editor.requestFocus();
        editor.post(() -> editor.getWindowInsetsController().show(WindowInsets.Type.ime()));
    }
}
