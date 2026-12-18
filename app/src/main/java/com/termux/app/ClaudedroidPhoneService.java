package com.termux.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Claudedroid: lets Claude use the phone (Settings > Accessibility > Claudedroid, and the chat's
 * panel > Phone control). It only acts when {@link ClaudedroidPhone} asks it to, for a tool call of
 * Claude Code; it reads no events on its own.
 */
public class ClaudedroidPhoneService extends AccessibilityService {

    @Nullable private static volatile ClaudedroidPhoneService sInstance;

    /** The running service, or null when it is off in the Accessibility settings. */
    @Nullable
    static ClaudedroidPhoneService get() {
        return sInstance;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
        ClaudedroidPhone.updateIndicator(this);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        sInstance = null;
        ClaudedroidPhone.updateIndicator(this);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        sInstance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    // ---------------------------------------------------------------- actions (any thread but the main one)

    /** A tap, a long press (duration ≥ 600 ms) or a swipe. True when Android performed it. */
    boolean gesture(float x1, float y1, float x2, float y2, long durationMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        Path path = new Path();
        path.moveTo(Math.max(0, x1), Math.max(0, y1));
        if (x1 != x2 || y1 != y2) path.lineTo(Math.max(0, x2), Math.max(0, y2));
        GestureDescription gesture = new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0, Math.max(1, durationMs)))
            .build();
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean completed = new AtomicBoolean();
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            boolean sent = dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription description) {
                    completed.set(true);
                    done.countDown();
                }
                @Override public void onCancelled(GestureDescription description) {
                    done.countDown();
                }
            }, null);
            if (!sent) done.countDown();
        });
        await(done, durationMs + 3000);
        return completed.get();
    }

    boolean globalAction(int action) {
        return performGlobalAction(action);
    }

    /**
     * Writes in the field that has the focus (or the first editable one). Replaces its text, or
     * adds to it. Returns null when it worked, or the reason.
     */
    @Nullable
    String type(String text, boolean append, boolean submit) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "no window on screen";
        AccessibilityNodeInfo field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (field == null || !field.isEditable()) field = firstEditable(root);
        if (field == null) return "no text field on screen: tap one first";
        CharSequence current = field.getText();
        // A hint ("Write a message") is not text of the field.
        boolean showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && field.isShowingHintText();
        String value = append && current != null && !showingHint ? current + text : text;
        Bundle arguments = new Bundle();
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) return "the field did not accept the text";
        if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        return null;
    }

    @Nullable
    private static AccessibilityNodeInfo firstEditable(@Nullable AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = firstEditable(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    /**
     * What is on screen as text: each element with a text or description, its kind and its
     * center, already scaled to the last screenshot's pixels.
     */
    String readScreen(float scale) {
        StringBuilder text = new StringBuilder();
        List<AccessibilityWindowInfo> windows = getWindows();
        boolean any = false;
        if (windows != null)
            for (AccessibilityWindowInfo window : windows) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                any = true;
                CharSequence title = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N ? window.getTitle() : null;
                text.append("## ").append(title != null ? title : "window").append(root.getPackageName() != null
                    ? " (" + root.getPackageName() + ")" : "").append('\n');
                dump(root, scale, text, 0);
            }
        if (!any) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) dump(root, scale, text, 0);
        }
        String result = text.toString().trim();
        if (result.length() > 12_000) result = result.substring(0, 12_000) + "\n…";
        return result.isEmpty() ? "(nothing readable on screen)" : result;
    }

    private static void dump(@Nullable AccessibilityNodeInfo node, float scale, StringBuilder out, int depth) {
        if (node == null || depth > 40 || out.length() > 14_000) return;
        if (!node.isVisibleToUser()) return;
        CharSequence label = node.getText();
        if (label == null || label.length() == 0) label = node.getContentDescription();
        boolean useful = label != null && label.length() > 0 || node.isEditable()
            || node.isClickable() && node.getViewIdResourceName() != null;
        if (useful) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            String kind = node.getClassName() == null ? "View" : node.getClassName().toString();
            kind = kind.substring(kind.lastIndexOf('.') + 1);
            out.append(kind);
            if (label != null && label.length() > 0) {
                String shown = label.toString().replace('\n', ' ');
                out.append(" \"").append(shown.length() > 120 ? shown.substring(0, 120) + "…" : shown).append('"');
            }
            out.append(" at (").append(Math.round(bounds.centerX() * scale)).append(", ")
                .append(Math.round(bounds.centerY() * scale)).append(')');
            if (node.isClickable()) out.append(" clickable");
            if (node.isEditable()) out.append(" editable");
            if (node.isChecked()) out.append(" checked");
            if (node.isFocused()) out.append(" focused");
            out.append('\n');
        }
        for (int i = 0; i < node.getChildCount(); i++) dump(node.getChild(i), scale, out, depth + 1);
    }

    /** The screen as a picture (Android 11+). Null with the reason in {@code error}. */
    @Nullable
    Bitmap screenshot(StringBuilder error) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            error.append("screenshots need Android 11; use read_screen");
            return null;
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<Bitmap> picture = new AtomicReference<>();
            AtomicReference<Integer> failure = new AtomicReference<>();
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    Bitmap hardware = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                    if (hardware != null) picture.set(hardware.copy(Bitmap.Config.ARGB_8888, false));
                    result.getHardwareBuffer().close();
                    done.countDown();
                }
                @Override public void onFailure(int code) {
                    failure.set(code);
                    done.countDown();
                }
            });
            await(done, 5000);
            if (picture.get() != null) return picture.get();
            // Android allows about three per second: wait a moment and try again.
            if (failure.get() == null || failure.get() != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                error.append(failure.get() == null ? "no answer from Android"
                    : failure.get() == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ? "the app on screen does not allow screenshots (protected); use read_screen"
                    : "Android refused the screenshot (" + failure.get() + ")");
                return null;
            }
            sleep(400);
        }
        error.append("Android refused the screenshot");
        return null;
    }

    private static void await(CountDownLatch latch, long ms) {
        try {
            latch.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {}
    }
}
