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

public class NokAccessibilityService extends AccessibilityService {

    public static final String PREF_NAME = "nok_alert_prefs";
    public static final String KEY_TARGET_PKG = "target_pkg";
    public static final String KEY_SHOW_TOAST = "show_toast";
    public static final String KEY_LAST_LOG = "last_log";

    private long lastAlertTime = 0L;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static class ClosestText {
        String text = null;
        int minDy = Integer.MAX_VALUE;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;

        // 클릭 이벤트만 처리
        if (event.getEventType() != AccessibilityEvent.TYPE_VIEW_CLICKED) {
            return;
        }

        CharSequence pkgCs = event.getPackageName();
        String pkg = pkgCs != null ? pkgCs.toString() : "";

        if (pkg.isEmpty()
                || pkg.equals(getPackageName())
                || pkg.equals("com.android.systemui")) {
            return;
        }

        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);

        String targetPkg = prefs.getString(KEY_TARGET_PKG, "").trim();

        if (!targetPkg.isEmpty()
                && !pkg.toLowerCase(Locale.ROOT)
                .contains(targetPkg.toLowerCase(Locale.ROOT))) {
            return;
        }

        AccessibilityNodeInfo source = event.getSource();
        if (source == null) return;

        try {
            // 최신 체크 상태를 다시 읽음
            source.refresh();

            // 체크 가능한 항목이 체크 해제 상태라면 무시
            if (source.isCheckable() && !source.isChecked()) {
                saveDebugLog(prefs, source, "(체크 안 된 버튼 이벤트 무시)");
                return;
            }

            String rowText = extractExactRowText(source);

            if (rowText != null && isSingleNokOption(rowText)) {
                long now = System.currentTimeMillis();

                // 연속 클릭으로 인한 중복 진동 방지
                if (now - lastAlertTime > 800) {
                    lastAlertTime = now;
                    triggerAlert(prefs, pkg, rowText);
                }
            } else {
                saveDebugLog(prefs, source, rowText);
            }

        } catch (Exception ignored) {
        } finally {
            try {
                source.recycle();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 클릭한 요소 자체 또는 라디오/체크 버튼과 같은 행의 텍스트만 확인합니다.
     * 화면 전체에서 가장 가까운 텍스트를 찾지 않도록 하여,
     * 인접한 NOK 문구 때문에 다른 버튼에서 진동하는 문제를 줄입니다.
     */
    private String extractExactRowText(AccessibilityNodeInfo source) {
        Rect srcRect = new Rect();
        source.getBoundsInScreen(srcRect);

        if (srcRect.isEmpty()) return null;

        float density = getResources().getDisplayMetrics().density;

        String cls = source.getClassName() != null
                ? source.getClassName().toString() : "";

        boolean isRadioOrCheck = source.isCheckable()
                || cls.toLowerCase(Locale.ROOT).contains("radio")
                || cls.toLowerCase(Locale.ROOT).contains("check");

        int maxRowHeightPx = Math.round(110 * density);

        // 1. 클릭한 요소 자체에 텍스트가 있으면 해당 텍스트만 검사
        String selfText = getNodeText(source);

        if (!selfText.isEmpty()) {
            return selfText;
        }

        // 2. 일반 버튼인데 텍스트가 없다면 NOK 판정하지 않음
        if (!isRadioOrCheck) {
            return null;
        }

        // 3. 라디오/체크 버튼인 경우 부모 영역 안에서만 텍스트 검색
        AccessibilityNodeInfo parent = source.getParent();

        if (parent == null) {
            return null;
        }

        try {
            // 버튼과 같은 행에 있는 텍스트만 인정하도록 범위를 축소
            int yTolerancePx = Math.round(18 * density);

            ClosestText best = new ClosestText();

            findClosestRowText(
                    parent,
                    srcRect,
                    yTolerancePx,
                    maxRowHeightPx,
                    0,
                    best
            );

            return best.text;

        } finally {
            try {
                parent.recycle();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 전달받은 부모 노드의 하위 항목에서 버튼과 세로 위치가 가까운
     * 짧은 텍스트를 찾습니다. 전체 화면 루트는 검색하지 않습니다.
     */
    private void findClosestRowText(
            AccessibilityNodeInfo node,
            Rect srcRect,
            int yTolPx,
            int maxRowHeightPx,
            int depth,
            ClosestText best) {

        if (node == null || depth > 15) return;

        String txt = getNodeText(node);

        if (!txt.isEmpty() && txt.length() <= 120) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);

            if (!r.isEmpty() && r.height() <= maxRowHeightPx) {
                int dy = Math.abs(r.centerY() - srcRect.centerY());

                // 라디오/체크 버튼과 같은 높이에 있는 텍스트만 인정
                if (dy <= yTolPx && dy < best.minDy) {
                    best.minDy = dy;
                    best.text = txt;
                }
            }
        }

        int count = node.getChildCount();

        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);

            if (child != null) {
                try {
                    findClosestRowText(
                            child,
                            srcRect,
                            yTolPx,
                            maxRowHeightPx,
                            depth + 1,
                            best
                    );
                } finally {
                    try {
                        child.recycle();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    private String getNodeText(AccessibilityNodeInfo node) {
        if (node == null) return "";

        String t = node.getText() != null
                ? node.getText().toString().trim() : "";

        String d = node.getContentDescription() != null
                ? node.getContentDescription().toString().trim() : "";

        if (!t.isEmpty() && !d.isEmpty() && !t.equals(d)) {
            return t + " " + d;
        }

        return !t.isEmpty() ? t : d;
    }

    private boolean isSingleNokOption(String text) {
        if (text == null) return false;

        String upper = text.toUpperCase(Locale.ROOT);

        if (!upper.contains("NOK")) return false;
        if (text.length() > 120) return false;
        if (upper.contains("1) OK") || upper.contains("1)OK")) return false;

        return true;
    }

    private void saveDebugLog(
            SharedPreferences prefs,
            AccessibilityNodeInfo source,
            String matchedRow) {

        String time = new SimpleDateFormat(
                "HH:mm:ss",
                Locale.getDefault()
        ).format(new Date());

        String info = (matchedRow == null || matchedRow.isEmpty())
                ? "(텍스트없음)" : matchedRow;

        if (info.length() > 35) {
            info = info.substring(0, 35) + "...";
        }

        String msg = "[" + time + "] 통과(NOK 아님)\n→ " + info
                + "\n체크형=" + source.isCheckable()
                + ", 체크됨=" + source.isChecked()
                + "\n" + source.getClassName();

        prefs.edit().putString(KEY_LAST_LOG, msg).apply();
    }

    private void triggerAlert(
            SharedPreferences prefs,
            String pkg,
            String matchedText) {

        vibrateWarning(this);

        String time = new SimpleDateFormat(
                "HH:mm:ss",
                Locale.getDefault()
        ).format(new Date());

        String shortTxt = matchedText.length() > 35
                ? matchedText.substring(0, 35) + "..."
                : matchedText;

        String logLine = "🚨 [" + time + "] NOK 감지!\n→ " + shortTxt;

        prefs.edit().putString(KEY_LAST_LOG, logLine).apply();

        if (prefs.getBoolean(KEY_SHOW_TOAST, true)) {
            mainHandler.post(() ->
                    Toast.makeText(
                            getApplicationContext(),
                            "⚠️ NOK 항목 선택됨!",
                            Toast.LENGTH_SHORT
                    ).show()
            );
        }
    }

    public static void vibrateWarning(Context context) {
        long[] pattern = new long[]{0, 260, 100, 260};

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) context.getSystemService(
                    Context.VIBRATOR_MANAGER_SERVICE
            );

            if (vm != null) {
                Vibrator v = vm.getDefaultVibrator();
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            }
        } else {
            Vibrator v = (Vibrator) context.getSystemService(
                    Context.VIBRATOR_SERVICE
            );

            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            }
        }
    }

    @Override
    public void onInterrupt() {
    }
}
