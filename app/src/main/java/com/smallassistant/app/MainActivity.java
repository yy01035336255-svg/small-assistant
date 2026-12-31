package com.smallassistant.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

/** Setup screen: permissions, starting the bubble, and the optional model key. */
public class MainActivity extends AppCompatActivity {

    private TextView statusText;
    private EditText commandInput;
    private TextView commandResult;
    private EditText apiKey;
    private EditText endpoint;
    private EditText model;
    private SettingsStore settings;
    private CommandEngine engine;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        settings = new SettingsStore(this);
        engine = new CommandEngine(this);

        statusText = findViewById(R.id.statusText);
        commandInput = findViewById(R.id.commandInput);
        commandResult = findViewById(R.id.commandResult);
        apiKey = findViewById(R.id.apiKey);
        endpoint = findViewById(R.id.endpoint);
        model = findViewById(R.id.model);

        endpoint.setText(settings.getEndpoint());
        model.setText(settings.getModel());
        if (settings.hasKey()) {
            apiKey.setHint("المفتاح محفوظ (اكتب مفتاح جديد لتغييره)");
        }

        findViewById(R.id.btnAccessibility).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                Toast.makeText(this, "اختار «المساعد الصغير» وفعّلها", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "افتح الإعدادات يدويًا: إمكانية الوصول", Toast.LENGTH_LONG).show();
            }
        });

        findViewById(R.id.btnOverlay).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                try {
                    startActivity(intent);
                } catch (Exception e) {
                    Toast.makeText(this, "افتح الإعدادات يدويًا: التطبيقات > خصائص خاصة", Toast.LENGTH_LONG).show();
                }
            }
        });

        findViewById(R.id.btnStart).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "فعّل «الظهور فوق التطبيقات» الأول", Toast.LENGTH_LONG).show();
                return;
            }
            Intent service = new Intent(this, OverlayService.class);
            ContextCompat.startForegroundService(this, service);
            Toast.makeText(this, "المساعد اشتغل — البكرة ظهرت", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnStop).setOnClickListener(v -> {
            stopService(new Intent(this, OverlayService.class));
            Toast.makeText(this, "المساعد وقف", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnRun).setOnClickListener(v -> {
            String text = commandInput.getText().toString().trim();
            if (text.isEmpty()) {
                return;
            }
            commandResult.setText("…");
            engine.execute(text, result -> commandResult.setText(result));
        });

        findViewById(R.id.btnSaveKey).setOnClickListener(v -> {
            String key = apiKey.getText().toString().trim();
            if (!key.isEmpty()) {
                settings.setApiKey(key);
                apiKey.setText("");
                apiKey.setHint("المفتاح محفوظ (اكتب مفتاح جديد لتغييره)");
            }
            settings.setEndpoint(endpoint.getText().toString());
            settings.setModel(model.getText().toString());
            Toast.makeText(this, "تم الحفظ", Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean access = AssistantAccessibilityService.isReady() || accessibilityEnabledInSettings();
        boolean overlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        statusText.setText("صلاحية الوصول: " + (access ? "شغالة ✅" : "مقفولة ❌")
                + "\nالظهور فوق التطبيقات: " + (overlay ? "مسموح ✅" : "مرفوض ❌")
                + "\nالفهم العميق: " + (settings.hasKey() ? "مفتاح محفوظ ✅" : "من غير مفتاح (الأوامر المحلية شغالة)"));
    }

    private boolean accessibilityEnabledInSettings() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName() + "/");
    }
}
