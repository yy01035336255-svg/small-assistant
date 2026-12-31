package com.smallassistant.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Floating bubble that lives above every app and talks to the command engine. */
public class OverlayService extends Service implements ResultBus.Listener {

    public static final String CHANNEL_ID = "assistant_overlay";
    private static final int NOTIFICATION_ID = 42;

    private WindowManager windowManager;
    private View bubbleView;
    private View panelView;
    private WindowManager.LayoutParams bubbleParams;
    private EditText input;
    private TextView logView;
    private ScrollView logScroll;
    private CommandEngine engine;

    @Override
    public void onCreate() {
        super.onCreate();
        engine = new CommandEngine(this);
        startForeground(NOTIFICATION_ID, buildNotification());
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "لازم صلاحية الظهور فوق التطبيقات", Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        addBubble();
        ResultBus.register(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        ResultBus.unregister(this);
        try {
            if (panelView != null && panelView.getParent() != null) {
                windowManager.removeView(panelView);
            }
            if (bubbleView != null && bubbleView.getParent() != null) {
                windowManager.removeView(bubbleView);
            }
        } catch (Exception ignored) {
        }
        panelView = null;
        bubbleView = null;
        super.onDestroy();
    }

    @Override
    public void onMessage(String text) {
        append("📷 " + text);
    }

    // ------------------------------------------------------------- bubble

    private void addBubble() {
        bubbleParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = 12;
        bubbleParams.y = 380;

        bubbleView = LayoutInflater.from(this).inflate(R.layout.overlay_bubble, null);
        bubbleView.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private int startX;
            private int startY;
            private boolean dragging;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        startX = bubbleParams.x;
                        startY = bubbleParams.y;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = (int) (event.getRawX() - downX);
                        int dy = (int) (event.getRawY() - downY);
                        if (Math.abs(dx) > 12 || Math.abs(dy) > 12) {
                            dragging = true;
                        }
                        if (dragging) {
                            bubbleParams.x = Math.max(0, startX + dx);
                            bubbleParams.y = Math.max(0, startY + dy);
                            try {
                                windowManager.updateViewLayout(bubbleView, bubbleParams);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!dragging) {
                            togglePanel();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        try {
            windowManager.addView(bubbleView, bubbleParams);
        } catch (Exception e) {
            Toast.makeText(this, "مقدرتش أعرض البكرة", Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    // -------------------------------------------------------------- panel

    private void togglePanel() {
        if (panelView != null) {
            closePanel();
        } else {
            openPanel();
        }
    }

    private void openPanel() {
        panelView = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null);
        input = panelView.findViewById(R.id.panelInput);
        logView = panelView.findViewById(R.id.panelLog);
        logScroll = panelView.findViewById(R.id.panelLogScroll);

        panelView.findViewById(R.id.panelSend).setOnClickListener(v -> sendCommand());
        panelView.findViewById(R.id.panelClose).setOnClickListener(v -> closePanel());
        panelView.findViewById(R.id.panelStop).setOnClickListener(v -> {
            closePanel();
            stopSelf();
        });

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;

        try {
            windowManager.addView(panelView, params);
        } catch (Exception e) {
            panelView = null;
            Toast.makeText(this, "مقدرتش أفتح اللوحة", Toast.LENGTH_SHORT).show();
            return;
        }
        append("قول أمرك.");
        input.requestFocus();
    }

    private void closePanel() {
        if (panelView == null) {
            return;
        }
        try {
            windowManager.removeView(panelView);
        } catch (Exception ignored) {
        }
        panelView = null;
        input = null;
        logView = null;
        logScroll = null;
    }

    private void sendCommand() {
        if (input == null) {
            return;
        }
        String text = input.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        input.setText("");
        append("أنت: " + text);
        engine.execute(text, result -> append(result));
    }

    private void append(String text) {
        if (logView == null || text == null || text.isEmpty()) {
            return;
        }
        logView.append("\n" + text);
        if (logScroll != null) {
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    // ------------------------------------------------------- notification

    private Notification buildNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "المساعد الصغير", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("بكرة المساعد فوق التطبيقات");
            manager.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, flags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setContentTitle("المساعد الصغير شغال")
                .setContentText("دوس على البكرة في أي تطبيق وقول أمرك")
                .setSmallIcon(R.drawable.ic_bubble)
                .setContentIntent(pending)
                .setOngoing(true);
        return builder.build();
    }
}
