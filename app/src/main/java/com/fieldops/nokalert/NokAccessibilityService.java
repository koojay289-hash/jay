package com.fieldops.nokalert;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 누른 줄(글자/빈 공간/동그라미 어디든)에 "NOK" 글자가 있으면 진동합니다.
 * 단, 다른 항목을 눌러 NOK가 해제되는 줄은 무시합니다.
 */
public class NokAccessibilityService extends AccessibilityService {

    public static final String PREF_NAME = "nok_alert_prefs";
    public static final String KEY_TARGET_PKG = "target_pkg";
    public static final String KEY_SHOW_TOAST = "show_toast";
    public static final String KEY_LAST_LOG = "last_log";

    private static final long EVAL_DELAY_MS = 150L;   // 선택 상태가 반영될 시간을 잠깐 기다림
    private static final long DEBOUNCE_MS = 800L;     // 연속 진동 방지

    private long lastAlertTime = 0L;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static class Item {
        final Rect r;
        final String text;
        final boolean checked;

        Item(Rect r, String text, boolean checked) {
            this.r = r;
            this.text = text;
            this.checked = checked;
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() != AccessibilityEvent.TYPE_VIEW_CLICKED) return;

        CharSequence pkgCs = event.getPackageName();
        final String pkg = pkgCs != null ? pkgCs.toString() : "";
        if (pkg.isEmpty() || pkg.equals(getPackageName()) || pkg.equals("com.android.systemui")) {
            return;
        }

        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        String targetPkg = prefs.getString(KEY_TARGET_PKG, "").trim();
        if (!targetPkg.isEmpty()
                && !pkg.toLowerCase(Locale.ROOT).contains(targetPkg.toLowerCase(Locale.ROOT))) {
            return;
        }

        AccessibilityNodeInfo source = event.getSource();
        if (source == null) return;

        final Rect rect = new Rect();
        boolean checkable = false;
        try {
            source.refresh();
            source.getBoundsInScreen(rect);
            checkable = source.isCheckable();
        } catch (Exception ignored) {
        } finally {
            try {
                source.recycle();
            } catch (Exception ignored) {
            }
        }

        if (rect.isEmpty()) return;

        final boolean srcCheckable = checkable;
        mainHandler.postDelayed(() -> evaluate(rect, srcCheckable), EVAL_DELAY_MS);
    }

    private void evaluate(Rect srcRect, boolean srcCheckable) {
        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);

        float density = getResources().getDisplayMetrics().density;
        int maxRowPx = Math.round(110 * density);
        int maxLabelPx = Math.round(60 * density);
        int tolPx = Math.round(14 * density);

        // 질문 카드 전체처럼 큰 영역이면 어느 줄인지 알 수 없으므로 판정하지 않음
        if (!srcCheckable && srcRect.height() > maxRowPx) {
            saveDebugLog(prefs, "클릭 영역이 한 줄보다 큼(" + Math.round(srcRect.height() / density) + "dp)", null);
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            saveDebugLog(prefs, "화면 정보를 읽지 못함", null);
            return;
        }

        List<Item> radios = new ArrayList<>();
        List<Item> labels = new ArrayList<>();
        try {
            collect(root, 0, radios, labels);
        } finally {
            try {
                root.recycle();
            } catch (Exception ignored) {
            }
        }

        int rowY = srcRect.centerY();

        // 같은 줄의 선택 버튼이 선택 해제 상태면(= 다른 항목을 눌러 NOK가 해제되는 중) 무시
        Item radio = nearest(radios, rowY, tolPx);
        if (radio != null && !radio.checked) {
            saveDebugLog(prefs, "선택 해제되는 줄 무시", radio.text);
            return;
        }

        // 눌린 줄(세로 위치가 같은 글자들)을 모아서 NOK 글자가 있는지만 확인
        StringBuilder row = new StringBuilder();
        if (radio != null) row.append(radio.text).append(' ');
        for (Item l : labels) {
            if (l.r.height() <= maxLabelPx && Math.abs(l.r.centerY() - rowY) <= tolPx) {
                row.append(l.text).append(' ');
            }
        }
        String rowText = row.toString().trim();

        if (rowText.toUpperCase(Locale.ROOT).contains("NOK")) {
            long now = System.currentTimeMillis();
            if (now - lastAlertTime > DEBOUNCE_MS) {
                lastAlertTime = now;
                triggerAlert(prefs, rowText);
            }
        } else {
            saveDebugLog(prefs, "줄에 NOK 글자 없음", rowText);
        }
    }

    private void collect(AccessibilityNodeInfo node, int depth, List<Item> radios, List<Item> labels) {
        if (node == null || depth > 30) return;

        if (node.isVisibleToUser()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (!r.isEmpty()) {
                String t = normalize(getNodeText(node));
                if (node.isCheckable()) {
                    radios.add(new Item(r, t, node.isChecked()));
                } else if (!t.isEmpty() && t.length() <= 160) {
                    labels.add(new Item(r, t, false));
                }
            }
        }

        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    collect(child, depth + 1, radios, labels);
                } finally {
                    try {
                        child.recycle();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    private Item nearest(List<Item> items, int y, int tolPx) {
        Item best = null;
        int bestDy = Integer.MAX_VALUE;
        for (Item it : items) {
            int dy = Math.abs(it.r.centerY() - y);
            if (dy <= tolPx && dy < bestDy) {
                bestDy = dy;
                best = it;
            }
        }
        return best;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    private String getNodeText(AccessibilityNodeInfo node) {
        if (node == null) return "";
        String t = node.getText() != null ? node.getText().toString().trim() : "";
        String d = node.getContentDescription() != null
                ? node.getContentDescription().toString().trim() : "";
        if (!t.isEmpty() && !d.isEmpty() && !t.equals(d)) {
            return t + " " + d;
        }
        return !t.isEmpty() ? t : d;
    }

    private void saveDebugLog(SharedPreferences prefs, String reason, String label) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String info = (label == null || label.isEmpty()) ? "(없음)" : label;
        if (info.length() > 35) info = info.substring(0, 35) + "...";
        String msg = "[" + time + "] 진동 안 함\n사유: " + reason + "\n줄 글자: " + info;
        prefs.edit().putString(KEY_LAST_LOG, msg).apply();
    }

    private void triggerAlert(SharedPreferences prefs, String matchedText) {
        vibrateWarning(this);

        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String shortTxt = matchedText.length() > 35 ? matchedText.substring(0, 35) + "..." : matchedText;
        String logLine = "🚨 [" + time + "] NOK 감지!\n→ " + shortTxt;
        prefs.edit().putString(KEY_LAST_LOG, logLine).apply();

        if (prefs.getBoolean(KEY_SHOW_TOAST, true)) {
            mainHandler.post(() ->
                    Toast.makeText(getApplicationContext(), "⚠️ NOK 항목 선택됨!", Toast.LENGTH_SHORT).show()
            );
        }
    }

    public static void vibrateWarning(Context context) {
        long[] pattern = new long[]{0, 260, 100, 260};
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            if (vm != null) {
                Vibrator v = vm.getDefaultVibrator();
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            }
        } else {
            Vibrator v = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            }
        }
    }

    @Override
    public void onInterrupt() {
    }
}
