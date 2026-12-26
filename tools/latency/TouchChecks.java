// SPDX-License-Identifier: GPL-3.0-only
package local.heliboard.probe;

import android.graphics.PointF;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import static android.view.MotionEvent.*;

/** Functional tests for the English Fast layout. Never log the editor's contents. */
final class TouchChecks {
    private final TapTest test;

    TouchChecks(TapTest test) { this.test = test; }

    private void expect(String expected, String step) {
        long limit = SystemClock.uptimeMillis() + 700;
        while (!test.matches(expected)) {
            if (SystemClock.uptimeMillis() > limit) throw new AssertionError("Mismatch at " + step);
            SystemClock.sleep(10);
        }
    }

    private long press(char c) {
        test.prepareSample(null);
        long down = SystemClock.uptimeMillis();
        test.touch(ACTION_DOWN, down, test.point(c));
        return down;
    }

    private void tap(char c) {
        long start = press(c);
        SystemClock.sleep(40);
        test.touch(ACTION_UP, start, test.point(c));
        SystemClock.sleep(80);
    }

    private void pointer(long down, int action, int firstId, String keys) {
        test.prepareSample(null);
        int count = keys.length();
        PointerProperties[] ids = new PointerProperties[count];
        PointerCoords[] coords = new PointerCoords[count];
        for (int i = 0; i < count; i++) {
            ids[i] = new PointerProperties();
            ids[i].id = firstId + i;
            ids[i].toolType = TOOL_TYPE_FINGER;
            PointF p = test.point(keys.charAt(i));
            coords[i] = new PointerCoords();
            coords[i].x = p.x;
            coords[i].y = p.y;
            coords[i].pressure = 1;
            coords[i].size = .08f;
        }
        test.inject(MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, ids, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0));
    }

    void run(String check) {
        expect("", "empty field");
        switch (check) {
            case "slide":
                long down = press('d');
                expect("d", "first DOWN");
                PointF jitter = test.point('d');
                jitter.x = (jitter.x + test.point('f').x) / 2 + 2;
                test.touch(ACTION_MOVE, down, jitter);
                SystemClock.sleep(90);
                expect("d", "edge jitter");
                test.touch(ACTION_MOVE, down, test.point('f'));
                expect("f", "slide right");
                test.touch(ACTION_MOVE, down, test.point('d'));
                expect("d", "slide back");
                test.touch(ACTION_UP, down, test.point('f'));
                SystemClock.sleep(100);
                expect("f", "last position on UP");
                long hold = press('o');
                expect("fo", "second DOWN");
                SystemClock.sleep(650);
                test.touch(ACTION_UP, hold, test.point('o'));
                tap('o');
                expect("foo", "hold and repeat");
                break;
            case "overlap":
                long start = SystemClock.uptimeMillis();
                pointer(start, ACTION_DOWN, 0, "t");
                expect("t", "first thumb down");
                pointer(start, ACTION_POINTER_DOWN | (1 << ACTION_POINTER_INDEX_SHIFT), 0, "tg");
                expect("tg", "second thumb down");
                pointer(start, ACTION_POINTER_UP, 0, "tg");
                pointer(start, ACTION_MOVE, 1, "h");
                expect("th", "second thumb slides after first lifts");
                pointer(start, ACTION_UP, 1, "h");
                tap('e');
                expect("the", "no duplicate after overlap");
                break;
            case "instantSpace":
                for (char c : "teh".toCharArray()) tap(c);
                long instant = press(' ');
                expect("the ", "autocorrection on space DOWN");
                PointF moved = test.point(' ');
                moved.x -= 1.5f * (test.point('f').x - test.point('d').x);
                test.touch(ACTION_MOVE, instant, moved);
                SystemClock.sleep(650);
                test.touch(ACTION_UP, instant, moved);
                SystemClock.sleep(120);
                expect("the ", "one space after hold and move");
                if (test.cursor() != 4) throw new AssertionError("Space moved cursor");
                tap('<');
                expect("teh", "undo after instant space");
                break;
            case "doubleSpace":
                for (char c : "hello".toCharArray()) tap(c);
                tap(' ');
                tap(' ');
                expect("hello. ", "double-space punctuation");
                break;
            case "rollingSpace":
                for (char c : "the".toCharArray()) tap(c);
                long space = SystemClock.uptimeMillis();
                pointer(space, ACTION_DOWN, 0, " ");
                pointer(space, ACTION_POINTER_DOWN | (1 << ACTION_POINTER_INDEX_SHIFT), 0, " g");
                expect("the g", "next letter without waiting for either thumb to lift");
                pointer(space, ACTION_POINTER_UP, 0, " g");
                pointer(space, ACTION_MOVE, 1, "h");
                expect("the h", "space release does not freeze the next letter");
                pointer(space, ACTION_UP, 1, "h");
                tap('i');
                expect("the hi", "one space across overlapping thumbs");
                break;
            case "cursor":
                for (char c : "hello".toCharArray()) tap(c);
                expect("hello", "before cursor move");
                SystemClock.sleep(500);
                long drag = press(' ');
                PointF left = test.point(' ');
                left.x -= 1.5f * (test.point('f').x - test.point('d').x);
                SystemClock.sleep(120);
                test.touch(ACTION_MOVE, drag, left);
                SystemClock.sleep(80);
                test.touch(ACTION_UP, drag, left);
                SystemClock.sleep(200);
                expect("hello", "space swipe inserts no text");
                if (test.cursor() < 0 || test.cursor() >= 5) throw new AssertionError("Cursor did not move left");
                break;
            case "release":
                long normal = press('a');
                SystemClock.sleep(110);
                expect("", "type on touch disabled");
                test.touch(ACTION_UP, normal, test.point('a'));
                expect("a", "only type on release");
                break;
            case "capital":
                long capital = press('g');
                expect("G", "initial capital");
                test.touch(ACTION_MOVE, capital, test.point('h'));
                expect("H", "shift retained through slide");
                test.touch(ACTION_UP, capital, test.point('h'));
                tap('i');
                expect("Hi", "shift released exactly once");
                break;
            case "acronym":
                for (char c : "^a^f ".toCharArray()) tap(c);
                expect("AF ", "manual uppercase on space");
                break;
            case "short":
                for (char c : "af ".toCharArray()) tap(c);
                expect("af ", "lowercase abbreviation on space");
                break;
            case "correction":
                for (char c : "teh ".toCharArray()) tap(c);
                expect("the ", "ordinary transposition on space");
                tap('<');
                expect("teh", "backspace undo");
                tap('a');
                expect("teh a", "space restored on next letter");
                break;
            case "cancel":
                long last = press('b');
                expect("b", "down before cancellation");
                test.touch(ACTION_CANCEL, last, test.point('b'));
                tap('e');
                expect("be", "no duplicate after cancellation");
                break;
            default: throw new IllegalArgumentException("Unknown check");
        }
    }
}
