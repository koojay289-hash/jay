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

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_VIEW_CLICKED && type != AccessibilityEvent.TYPE_VIEW_SELECTED) {
            return;
        }

        CharSequence pkgCs = event.getPackageName();
        String pkg = pkgCs != null ? pkgCs.toString() : "";
        if (pkg.isEmpty() || pkg.equals(getPackageName()) || pkg.equals("com.android.systemui")) {
            return;
        }

        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        String targetPkg = prefs.getString(KEY_TARGET_PKG, "").trim();
        if (!targetPkg.isEmpty() && !pkg.toLowerCase(Locale.ROOT).contains(targetPkg.toLowerCase(Locale.ROOT))) {
            return;
        }

        AccessibilityNodeInfo source = event.getSource();
        if (source == null) return;

        try {
            String detectedText = extractClickedRowText(source);
            if (detectedText != null && isSingleNokOption(detectedText)) {
                long now = System.currentTimeMillis();
                if (now - lastAlertTime > 800) {
                    lastAlertTime = now;
                    triggerAlert(prefs, pkg, detectedText);
                }
            } else {
                saveDebugLog(prefs, source);
            }
        } catch (Exception ignored) {
        } finally {
            try {
                source.recycle();
            } catch (Exception ignored) {
            }
        }
    }

    private String extractClickedRowText(AccessibilityNodeInfo source) {
        Rect srcRect = new Rect();
        source.getBoundsInScreen(srcRect);
        if (srcRect.isEmpty()) return null;

        float density = getResources().getDisplayMetrics().density;
        String cls = source.getClassName() != null ? source.getClassName().toString() : "";
        boolean isRadioOrCheck = source.isCheckable()
                || cls.toLowerCase(Locale.ROOT).contains("radio")
                || cls.toLowerCase(Locale.ROOT).contains("check");

        int maxRowHeightPx = Math.round((isRadioOrCheck ? 160 : 120) * density);

        // 1. 클릭된 요소 자체의 텍스트 확인
        String selfText = getNodeText(source);
        if (!selfText.isEmpty() && isSingleNokOption(selfText)) {
            return selfText;
        }

        // 2. 세로가 너무 큰 카드/배경 클릭은 무시 (라디오 버튼 자체는 예외)
        if (!isRadioOrCheck && srcRect.height() > maxRowHeightPx) {
            return null;
        }

        // 3. 바로 위 부모(1단계)가 한 줄 크기면 그 안의 텍스트 확인
        AccessibilityNodeInfo parent = source.getParent();
        if (parent != null) {
            try {
                Rect pRect = new Rect();
                parent.getBoundsInScreen(pRect);
                if (!pRect.isEmpty() && pRect.height() <= maxRowHeightPx) {
                    String pText = collectChildText(parent, 0, 2);
                    if (isSingleNokOption(pText)) {
                        return pText;
                    }
                }
            } finally {
                try {
                    parent.recycle();
                } catch (Exception ignored) {
                }
            }
        }

        // 4. 화면상 같은 줄(±45dp)에 있는 NOK 텍스트 탐색
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            try {
                int yTolerancePx = Math.round(45 * density);
                String sameRowText = findSameRowNokText(root, srcRect, yTolerancePx, maxRowHeightPx, 0);
                if (sameRowText != null) {
                    return sameRowText;
                }
            } finally {
                try {
                    root.recycle();
                } catch (Exception ignored) {
                }
            }
        }

        return null;
    }

    private String findSameRowNokText(AccessibilityNodeInfo node, Rect srcRect, int yTolPx, int maxRowHeightPx, int depth) {
        if (node == null || depth > 22) return null;

        String txt = getNodeText(node);
        if (!txt.isEmpty() && isSingleNokOption(txt)) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (!r.isEmpty() && r.height() <= maxRowHeightPx) {
                int srcCy = srcRect.centerY();
                int nodeCy = r.centerY();
                if (Math.abs(nodeCy - srcCy) <= yTolPx) {
                    return txt;
                }
            }
        }

        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    String found = findSameRowNokText(child, srcRect, yTolPx, maxRowHeightPx, depth + 1);
                    if (found != null) return found;
                } finally {
                    try {
                        child.recycle();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return null;
    }

    private String collectChildText(AccessibilityNodeInfo node, int depth, int maxDepth) {
        if (node == null || depth > maxDepth) return "";
        StringBuilder sb = new StringBuilder();
        String self = getNodeText(node);
        if (!self.isEmpty()) {
            sb.append(self).append(" ");
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    String sub = collectChildText(child, depth + 1, maxDepth);
                    if (!sub.isEmpty()) {
                        sb.append(sub).append(" ");
                    }
                } finally {
                    try {
                        child.recycle();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return sb.toString().trim();
    }

    private String getNodeText(AccessibilityNodeInfo node) {
        if (node == null) return "";
        String t = node.getText() != null ? node.getText().toString().trim() : "";
        String d = node.getContentDescription() != null ? node.getContentDescription().toString().trim() : "";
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

    private void saveDebugLog(SharedPreferences prefs, AccessibilityNodeInfo source) {
        Rect r = new Rect();
        source.getBoundsInScreen(r);
        float density = getResources().getDisplayMetrics().density;
        int hDp = Math.round(r.height() / density);
        String cls = source.getClassName() != null ? source.getClassName().toString() : "unknown";
        int dot = cls.lastIndexOf('.');
        if (dot >= 0) cls = cls.substring(dot + 1);
        String txt = getNodeText(source);
        if (txt.length() > 30) txt = txt.substring(0, 30) + "...";
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String msg = "[" + time + "] 일반클릭(" + cls + ", 높이" + hDp + "dp)\n→ " + (txt.isEmpty() ? "(텍스트없음)" : txt);
        prefs.edit().putString(KEY_LAST_LOG, msg).apply();
    }

    private void triggerAlert(SharedPreferences prefs, String pkg, String matchedText) {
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
