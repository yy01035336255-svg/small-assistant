package com.smallassistant.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The real muscle: opens apps, taps by text, types, scrolls and goes back
 * through the accessibility APIs, without root and without screen recording.
 */
public class AssistantAccessibilityService extends AccessibilityService {

    private static volatile AssistantAccessibilityService instance;

    public static AssistantAccessibilityService get() {
        return instance;
    }

    public static boolean isReady() {
        return instance != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    // ---------------------------------------------------------------- apps

    public String openApp(String query) {
        String q = TextUtil.normalize(query);
        if (q.isEmpty()) {
            return "قولي اسم التطبيق.";
        }
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        String bestPkg = null;
        String bestLabel = null;
        int bestScore = 0;
        for (ResolveInfo info : apps) {
            if (info.activityInfo == null) {
                continue;
            }
            String label = info.loadLabel(pm).toString();
            String pkg = info.activityInfo.packageName;
            String nl = TextUtil.normalize(label);
            String np = TextUtil.normalize(pkg);
            int score = 0;
            if (np.equals(q) || np.endsWith("." + q) || np.contains(q)) {
                score = 90;
            } else if (nl.equals(q)) {
                score = 100;
            } else if (nl.startsWith(q)) {
                score = 80;
            } else if (nl.contains(q) && q.length() >= 3) {
                score = 60;
            } else if (q.contains(nl) && nl.length() >= 3) {
                score = 40;
            }
            if (score > bestScore) {
                bestScore = score;
                bestPkg = pkg;
                bestLabel = label;
            }
        }
        if (bestPkg == null) {
            return "مفيش تطبيق اسمه «" + query + "» على الموبايل.";
        }
        Intent launch = pm.getLaunchIntentForPackage(bestPkg);
        if (launch == null) {
            return "لقيت «" + bestLabel + "» بس مقدرتش أفتحه.";
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch);
            return "فتحت «" + bestLabel + "».";
        } catch (Exception e) {
            return "مقدرتش أفتح «" + bestLabel + "».";
        }
    }

    // --------------------------------------------------------------- taps

    public String clickByText(String query) {
        String q = TextUtil.normalize(query);
        if (q.isEmpty()) {
            return "قولي على النص اللي أدوس عليه.";
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return "مش شايف الشاشة. اتأكد إن صلاحية الوصول شغالة.";
        }
        List<AccessibilityNodeInfo> found = new ArrayList<>();
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < 4000) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            if (node == null) {
                continue;
            }
            String label = labelOf(node);
            if (!label.isEmpty() && TextUtil.normalize(label).contains(q)) {
                found.add(node);
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
        if (found.isEmpty()) {
            return "مفيش حاجة على الشاشة اسمها «" + query + "».";
        }
        AccessibilityNodeInfo best = null;
        long bestArea = Long.MAX_VALUE;
        for (AccessibilityNodeInfo node : found) {
            Rect rect = new Rect();
            node.getBoundsInScreen(rect);
            long area = (long) rect.width() * rect.height();
            if (area < bestArea) {
                bestArea = area;
                best = node;
            }
        }
        String label = TextUtil.shorten(labelOf(best), 28);
        AccessibilityNodeInfo clickable = clickableSelfOrAncestor(best);
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return "دوست على «" + label + "».";
        }
        Rect rect = new Rect();
        best.getBoundsInScreen(rect);
        if (rect.width() > 0 && rect.height() > 0 && tap(rect.centerX(), rect.centerY())) {
            return "دوست على «" + label + "».";
        }
        return "لقيت «" + label + "» بس مقدرتش أدوس عليها.";
    }

    private AccessibilityNodeInfo clickableSelfOrAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int i = 0; i < 6 && current != null; i++) {
            if (current.isClickable()) {
                return current;
            }
            current = current.getParent();
        }
        return null;
    }

    private boolean tap(float x, float y) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, 60);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGesture(gesture, null, null);
    }

    private boolean swipe(float x1, float y1, float x2, float y2) {
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, 280);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGesture(gesture, null, null);
    }

    // --------------------------------------------------------------- typing

    public String typeText(String text) {
        if (text == null || text.isEmpty()) {
            return "قولي أكتب إيه.";
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return "مش شايف الشاشة.";
        }
        AccessibilityNodeInfo target = findEditable(root, true);
        if (target == null) {
            target = findEditable(root, false);
        }
        if (target == null) {
            return "مفيش خانة كتابة على الشاشة.";
        }
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return "كتبت: " + TextUtil.shorten(text, 40);
        }
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("assistant", text));
            if (target.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                return "كتبت: " + TextUtil.shorten(text, 40);
            }
        }
        return "مقدرتش أكتب في الخانة.";
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo root, boolean focusedOnly) {
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        AccessibilityNodeInfo first = null;
        int visited = 0;
        while (!queue.isEmpty() && visited < 4000) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            if (node == null) {
                continue;
            }
            if (node.isEditable()) {
                if (node.isFocused()) {
                    return node;
                }
                if (first == null) {
                    first = node;
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
        return focusedOnly ? null : first;
    }

    // ------------------------------------------------------- navigation

    public String pressBack() {
        if (performGlobalAction(GLOBAL_ACTION_BACK)) {
            return "رجعت خطوة.";
        }
        return "مقدرتش أرجع.";
    }

    public String pressHome() {
        if (performGlobalAction(GLOBAL_ACTION_HOME)) {
            return "روحت للشاشة الرئيسية.";
        }
        return "مقدرتش أروح للرئيسية.";
    }

    public String scroll(boolean down) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return "مش شايف الشاشة.";
        }
        AccessibilityNodeInfo scrollable = findScrollable(root);
        if (scrollable != null) {
            boolean ok = scrollable.performAction(down
                    ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            if (ok) {
                return down ? "نزلت لتحت." : "طلعت لفوق.";
            }
        }
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        float x = metrics.widthPixels / 2f;
        float fromY = down ? metrics.heightPixels * 0.72f : metrics.heightPixels * 0.30f;
        float toY = down ? metrics.heightPixels * 0.30f : metrics.heightPixels * 0.72f;
        if (swipe(x, fromY, x, toY)) {
            return down ? "نزلت لتحت." : "طلعت لفوق.";
        }
        return "مفيش حاجة تتحرك على الشاشة.";
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo root) {
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < 4000) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            if (node == null) {
                continue;
            }
            if (node.isScrollable()) {
                return node;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
        return null;
    }

    // --------------------------------------------------------------- reading

    public String readScreen() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return "مش شايف الشاشة.";
        }
        Set<String> labels = new LinkedHashSet<>();
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < 4000 && labels.size() < 40) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            if (node == null) {
                continue;
            }
            String label = labelOf(node);
            if (!label.isEmpty()) {
                labels.add(TextUtil.shorten(label, 40));
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
        if (labels.isEmpty()) {
            return "الشاشة فيها عناصر مفيش عليها كلام.";
        }
        StringBuilder sb = new StringBuilder("على الشاشة: ");
        int i = 0;
        for (String label : labels) {
            if (i++ > 0) {
                sb.append(" · ");
            }
            sb.append(label);
        }
        return sb.toString();
    }

    private String labelOf(AccessibilityNodeInfo node) {
        String text = node.getText() == null ? "" : node.getText().toString();
        String desc = node.getContentDescription() == null ? "" : node.getContentDescription().toString();
        String hint = node.getHintText() == null ? "" : node.getHintText().toString();
        return TextUtil.join(text, desc, hint);
    }
}
