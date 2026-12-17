package com.fieldops.nokalert;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private TextView statusView;
    private TextView lastLogView;
    private EditText pkgInput;
    private Switch toastSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences prefs = getSharedPreferences(NokAccessibilityService.PREF_NAME, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("NOK 오입력 진동 알림");
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.parseColor("#111111"));
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText("체크리스트에서 NOK 글자 또는 오른쪽 라디오 버튼을 누르면 즉시 진동(2회)으로 알려줍니다.");
        desc.setTextSize(14);
        desc.setTextColor(Color.parseColor("#555555"));
        desc.setPadding(0, dp(6), 0, dp(16));
        root.addView(desc);

        statusView = new TextView(this);
        statusView.setTextSize(16);
        statusView.setTypeface(null, Typeface.BOLD);
        statusView.setPadding(dp(14), dp(14), dp(14), dp(14));
        statusView.setBackgroundColor(Color.parseColor("#F2F4F7"));
        root.addView(statusView);

        Button settingBtn = new Button(this);
        settingBtn.setText("접근성 설정 열기 (NOK 진동 알림 켜기)");
        settingBtn.setOnClickListener(v -> {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            Toast.makeText(this, "설치된 앱 > 'NOK 진동 알림'을 켜주세요.", Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(12);
        root.addView(settingBtn, btnLp);

        Button testVibBtn = new Button(this);
        testVibBtn.setText("진동 패턴 테스트 (2회 진동)");
        testVibBtn.setOnClickListener(v -> {
            NokAccessibilityService.vibrateWarning(this);
            Toast.makeText(this, "⚠️ NOK 항목 선택됨! (테스트)", Toast.LENGTH_SHORT).show();
        });
        root.addView(testVibBtn, btnLp);

        toastSwitch = new Switch(this);
        toastSwitch.setText("진동과 함께 화면 하단 경고 문구 표시");
        toastSwitch.setTextSize(14);
        toastSwitch.setChecked(prefs.getBoolean(NokAccessibilityService.KEY_SHOW_TOAST, true));
        toastSwitch.setPadding(0, dp(16), 0, dp(12));
        toastSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(NokAccessibilityService.KEY_SHOW_TOAST, isChecked).apply());
        root.addView(toastSwitch);

        TextView pkgLabel = new TextView(this);
        pkgLabel.setText("특정 앱에서만 작동 (선택 사항)");
        pkgLabel.setTypeface(null, Typeface.BOLD);
        pkgLabel.setPadding(0, dp(12), 0, dp(4));
        root.addView(pkgLabel);

        TextView pkgHint = new TextView(this);
        pkgHint.setText("비워두면 모든 앱에서 작동합니다. 사내 앱 패키지명 일부(예: lguplus)를 입력하면 해당 앱에서만 작동합니다.");
        pkgHint.setTextSize(12);
        pkgHint.setTextColor(Color.parseColor("#666666"));
        root.addView(pkgHint);

        pkgInput = new EditText(this);
        pkgInput.setHint("비워두면 전체 앱 적용");
        pkgInput.setSingleLine(true);
        pkgInput.setText(prefs.getString(NokAccessibilityService.KEY_TARGET_PKG, ""));
        root.addView(pkgInput);

        Button savePkgBtn = new Button(this);
        savePkgBtn.setText("앱 필터 저장");
        savePkgBtn.setOnClickListener(v -> {
            String val = pkgInput.getText().toString().trim();
            prefs.edit().putString(NokAccessibilityService.KEY_TARGET_PKG, val).apply();
            Toast.makeText(this, val.isEmpty() ? "전체 앱 대상으로 저장됨" : "필터 저장됨: " + val, Toast.LENGTH_SHORT).show();
        });
        root.addView(savePkgBtn, btnLp);

        TextView logLabel = new TextView(this);
        logLabel.setText("최근 NOK 감지 기록");
        logLabel.setTypeface(null, Typeface.BOLD);
        logLabel.setPadding(0, dp(20), 0, dp(6));
        root.addView(logLabel);

        lastLogView = new TextView(this);
        lastLogView.setTextSize(13);
        lastLogView.setPadding(dp(12), dp(12), dp(12), dp(12));
        lastLogView.setBackgroundColor(Color.parseColor("#F8F9FA"));
        root.addView(lastLogView);

        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
    }

    private void updateStatus() {
        boolean enabled = isServiceEnabled();
        if (enabled) {
            statusView.setText("🟢 서비스 작동 중 (NOK 누르면 진동)");
            statusView.setTextColor(Color.parseColor("#1A7F37"));
        } else {
            statusView.setText("🔴 서비스 꺼짐 (아래 버튼으로 접근성 허용 필요)");
            statusView.setTextColor(Color.parseColor("#CF222E"));
        }

        SharedPreferences prefs = getSharedPreferences(NokAccessibilityService.PREF_NAME, MODE_PRIVATE);
        String lastLog = prefs.getString(NokAccessibilityService.KEY_LAST_LOG, "아직 감지된 기록이 없습니다.");
        lastLogView.setText(lastLog);
    }

    private boolean isServiceEnabled() {
        String expected = getPackageName() + "/" + NokAccessibilityService.class.getName();
        String enabledServices = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabledServices)) return false;
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabledServices);
        while (splitter.hasNext()) {
            String comp = splitter.next();
            if (comp.equalsIgnoreCase(expected) || comp.endsWith("/.NokAccessibilityService")) {
                return true;
            }
        }
        return false;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
