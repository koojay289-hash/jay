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
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NokAccessibilityService extends AccessibilityService {
    public static final String PREF_NAME = "nok_alert_prefs";
    public static final String KEY_TARGET_PKG = "target_pkg";
    public static final String KEY_SHOW_TOAST = "show_toast";
    public static final String KEY_LAST_LOG = "last_log";

    private long lastAlertTime = 0L;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final int MAX_ROW_DP = 100;
    private static final int MAX_CONTAINER_DP = 420;
    private static final int Y_TOLERANCE_DP = 35;
    private static final int MAX_DEPTH = 8;

    // 선택지 번호로 시작하는 문구만 인정합니다.
    // NOK 뒤에 괄호 설명이나 추가 문구가 있어도 인식합니다.
    private static final Pattern OPTION = Pattern.compile(
        "^\\s*\\d+\\s*[).、]\\s*(NOK|OK|해당없음)(?=$|[^A-Za-z0-9_]).*",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    private static class Candidate {
        String text;
        int distance = Integer.MAX_VALUE;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_VIEW_CLICKED) return;

        CharSequence packageName = event.getPackageName();
        String pkg = packageName == null ? "" : packageName.toString();
        if (pkg.isEmpty() || pkg.equals(getPackageName()) || pkg.equals("com.android.systemui")) return;

        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        String target = prefs.getString(KEY_TARGET_PKG, "").trim();
        if (!target.isEmpty() && !pkg.toLowerCase(Locale.ROOT).contains(target.toLowerCase(Locale.ROOT))) return;

        AccessibilityNodeInfo source = event.getSource();
        if (source == null) return;

        try {
            source.refresh();

            // 체크 해제 상태의 라디오/체크 이벤트는 무시
            if (source.isCheckable() && !source.isChecked()) {
                saveLog(prefs, source, "(체크 해제 이벤트 무시)");
                return;
            }

            String option = findClickedOption(source);
            if (isNok(option)) {
                long now = System.currentTimeMillis();
                if (now - lastAlertTime > 800) {
                    lastAlertTime = now;
                    triggerAlert(prefs, option);
                }
            } else {
                saveLog(prefs, source, option == null ? "(선택 행 판별 실패)" : option);
            }
        } catch (Exception e) {
            prefs.edit().putString(KEY_LAST_LOG, "접근성 오류: " + e.getClass().getSimpleName()).apply();
        } finally {
            recycle(source);
        }
    }

    private String findClickedOption(AccessibilityNodeInfo source) {
        Rect clicked = new Rect();
        source.getBoundsInScreen(clicked);
        if (clicked.isEmpty()) return null;

        String direct = nodeText(source);

        // 텍스트 자체를 누른 경우 그 텍스트만 판정합니다.
        // OK/해당없음을 누른 뒤 주변 NOK를 잘못 가져오지 않습니다.
        if (isOption(direct)) return direct;
        if (!direct.isEmpty() && source.getChildCount() == 0) return null;

        float density = getResources().getDisplayMetrics().density;
        if (clicked.height() > Math.round(MAX_ROW_DP * density)) return null;

        int maxContainer = Math.round(MAX_CONTAINER_DP * density);
        int yTolerance = Math.round(Y_TOLERANCE_DP * density);

        AccessibilityNodeInfo current = AccessibilityNodeInfo.obtain(source);
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++) {
            AccessibilityNodeInfo parent = null;
            try {
                Rect container = new Rect();
                current.getBoundsInScreen(container);
                if (container.isEmpty() || container.height() > maxContainer) break;

                Candidate best = new Candidate();
                findNearestOption(current, clicked, yTolerance, 0, best);
                if (best.text != null) return best.text;

                parent = current.getParent();
            } finally {
                recycle(current);
            }
            current = parent;
        }
        return null;
    }

    // NOK뿐 아니라 OK/해당없음도 후보로 삼아 가장 가까운 선택지를 고릅니다.
    private void findNearestOption(AccessibilityNodeInfo node, Rect clicked,
                                  int tolerance, int depth, Candidate best) {
        if (node == null || depth > 18) return;

        String text = nodeText(node);
        if (isOption(text)) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (!r.isEmpty()) {
                int dy = Math.abs(r.centerY() - clicked.centerY());
                if (dy <= tolerance && dy < best.distance) {
                    best.distance = dy;
                    best.text = text;
                }
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    findNearestOption(child, clicked, tolerance, depth + 1, best);
                } finally {
                    recycle(child);
                }
            }
        }
    }

    private boolean isOption(String text) {
        if (text == null || text.trim().isEmpty() || text.length() > 300) return false;
        return OPTION.matcher(text.trim()).matches();
    }

    private boolean isNok(String text) {
        if (!isOption(text)) return false;
        Matcher m = OPTION.matcher(text.trim());
        return m.matches() && "NOK".equalsIgnoreCase(m.group(1));
    }

    private String nodeText(AccessibilityNodeInfo node) {
        if (node == null) return "";
        String t = node.getText() == null ? "" : node.getText().toString().trim();
        String d = node.getContentDescription() == null ? "" : node.getContentDescription().toString().trim();
        if (!t.isEmpty() && !d.isEmpty() && !t.equals(d)) return t + " " + d;
        return !t.isEmpty() ? t : d;
    }

    private void saveLog(SharedPreferences prefs, AccessibilityNodeInfo source, String result) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        Rect r = new Rect();
        source.getBoundsInScreen(r);
        String info = result == null ? "(텍스트없음)" : result;
        if (info.length() > 80) info = info.substring(0, 80) + "...";
        String msg = "[" + time + "] NOK 미감지\n→ " + info
            + "\n클래스=" + source.getClassName()
            + "\n체크형=" + source.isCheckable() + ", 체크됨=" + source.isChecked()
            + "\n영역=" + r.toShortString();
        prefs.edit().putString(KEY_LAST_LOG, msg).apply();
    }

    private void triggerAlert(SharedPreferences prefs, String matchedText) {
        vibrateWarning(this);
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String shortText = matchedText.length() > 55 ? matchedText.substring(0, 55) + "..." : matchedText;
        prefs.edit().putString(KEY_LAST_LOG, "🚨 [" + time + "] NOK 감지!\n→ " + shortText).apply();

        if (prefs.getBoolean(KEY_SHOW_TOAST, true)) {
            mainHandler.post(() -> Toast.makeText(getApplicationContext(),
                "⚠️ NOK 항목 선택됨!", Toast.LENGTH_SHORT).show());
        }
    }

    private void recycle(AccessibilityNodeInfo node) {
        if (node != null) {
            try { node.recycle(); } catch (Exception ignored) {}
        }
    }

    public static void vibrateWarning(Context context) {
        long[] pattern = new long[]{0, 260, 100, 260};
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            if (vm != null) vm.getDefaultVibrator().vibrate(VibrationEffect.createWaveform(pattern, -1));
        } else {
            Vibrator v = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(pattern, -1));
        }
    }

    @Override
    public void onInterrupt() {}
}
