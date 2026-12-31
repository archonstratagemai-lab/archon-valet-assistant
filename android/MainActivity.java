package com.archonix.valet;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.WindowInsets;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Calendar;

/**
 * ARCHON VALET ASSISTANT — fully offline WebView shell.
 * No INTERNET permission. Only POST_NOTIFICATIONS (Android 13+ runtime),
 * for local notifications: daily brief, appointment reminders,
 * approvals waiting, overdue quotes/invoices. Alarms are inexact
 * (setAndAllowWhileIdle) so no SCHEDULE_EXACT_ALARM is needed, and no
 * RECEIVE_BOOT_COMPLETED: after a phone reboot, opening the app once
 * re-arms every alarm from the last synced book.
 */
public class MainActivity extends Activity {

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private static final int FILE_REQ = 77;
    private static final int NOTIFY_REQ = 79;
    private static final String PREFS = "archon_valet_notify";
    private static final String CHANNEL = "archon_valet";
    private static final int DAILY_CODE = 1001;
    private static final int APPT_CODE_BASE = 2000;
    private static final int APPT_MAX = 10;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        web = new WebView(this);
        // Edge-to-edge (targetSdk 35): pad WebView by system bars so tabs/content
        // sit clear of status + gesture bars and stay tappable (v1.2 fix).
        web.setOnApplyWindowInsetsListener(new android.view.View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(android.view.View v, WindowInsets insets) {
                int top, bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                    top = bars.top; bottom = bars.bottom;
                } else {
                    top = insets.getSystemWindowInsetTop(); bottom = insets.getSystemWindowInsetBottom();
                }
                v.setPadding(0, top, 0, bottom);
                return insets;
            }
        });
        setContentView(web);

        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setBlockNetworkLoads(true);
        if (Build.VERSION.SDK_INT >= 21) {
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl() == null ? "" : request.getUrl().toString();
                // Offline law: only the bundled asset may load.
                return !url.startsWith("file:///android_asset/");
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                fileCallback = callback;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                try {
                    startActivityForResult(intent, FILE_REQ);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        web.loadUrl("file:///android_asset/index.html");

        ensureChannel(this);
        scheduleAll(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_REQ && fileCallback != null) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) {
                    result = new Uri[clip.getItemCount()];
                    for (int i = 0; i < clip.getItemCount(); i++) {
                        result[i] = clip.getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NOTIFY_REQ) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            Toast.makeText(this,
                    granted ? "Notifications on — daily brief, reminders, approvals, overdue."
                            : "Notifications blocked. Allow them in Settings > Apps > ARCHON VALET > Notifications.",
                    Toast.LENGTH_LONG).show();
            scheduleAll(this);
            if (web != null) {
                web.evaluateJavascript(
                        "window.updateNotifyStatus && updateNotifyStatus()", null);
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    /* ================= notifications ================= */

    static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL, "ARCHON VALET", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("Daily brief, appointment reminders, approvals waiting, overdue quotes/invoices. Local only.");
                nm.createNotificationChannel(ch);
            }
        }
    }

    static boolean notificationsAllowed(Context ctx) {
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 33) {
            return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    static void postNotification(Context ctx, int id, String title, String body) {
        ensureChannel(ctx);
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent tap = PendingIntent.getActivity(ctx, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(ctx, CHANNEL)
                : new Notification.Builder(ctx);
        b.setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(tap)
                .setAutoCancel(true);
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(id, b.build());
    }

    private static PendingIntent alarmIntent(Context ctx, int code, String kind,
                                             String title, String body) {
        Intent i = new Intent(ctx, NotifyReceiver.class);
        i.putExtra("kind", kind);
        i.putExtra("title", title);
        i.putExtra("body", body);
        i.putExtra("id", code);
        return PendingIntent.getBroadcast(ctx, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** (Re)arm daily-brief + appointment alarms from the last synced book. */
    static void scheduleAll(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        // Cancel everything first so stale alarms never survive a book change.
        am.cancel(alarmIntent(ctx, DAILY_CODE, "daily", "", ""));
        for (int i = 0; i < APPT_MAX; i++) {
            am.cancel(alarmIntent(ctx, APPT_CODE_BASE + i, "appt", "", ""));
        }
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!p.getBoolean("enabled", true)) return;

        // Daily brief at next 9:00 AM local. Inexact: no exact-alarm permission.
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 9);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(),
                alarmIntent(ctx, DAILY_CODE, "daily", "", ""));

        // Appointment reminders (times computed by the page from reminderLeadHours).
        try {
            JSONArray appts = new JSONArray(p.getString("appts", "[]"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < Math.min(appts.length(), APPT_MAX); i++) {
                JSONObject a = appts.getJSONObject(i);
                long at = a.optLong("at", 0);
                long start = a.optLong("start", 0);
                if (start <= now) continue;
                if (at <= now) at = now + 60000; // booked inside the lead window
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at,
                        alarmIntent(ctx, APPT_CODE_BASE + i, "appt",
                                a.optString("title", "Appointment reminder"),
                                a.optString("body", "")));
            }
        } catch (Exception ignored) {
            // Bad stored JSON: daily brief still armed; next page sync rewrites it.
        }
    }

    public static class NotifyReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            String kind = intent.getStringExtra("kind");
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (!p.getBoolean("enabled", true)) return;
            if ("daily".equals(kind)) {
                int pending = p.getInt("pending", 0);
                int exceptions = p.getInt("exceptions", 0);
                int overdue = p.getInt("overdueQuotes", 0) + p.getInt("overdueInvoices", 0);
                String body = "Approvals waiting: " + pending
                        + " · Exceptions needing you: " + exceptions
                        + " · Overdue quotes/invoices: " + overdue
                        + ". Open VALET for the brief — nothing sends without your approval.";
                postNotification(ctx, DAILY_CODE, "ARCHON VALET — daily brief", body);
                scheduleAll(ctx); // arm tomorrow
            } else {
                postNotification(ctx, intent.getIntExtra("id", APPT_CODE_BASE),
                        intent.getStringExtra("title"),
                        intent.getStringExtra("body"));
            }
        }
    }

    /* ================= JS bridge ================= */

    public class Bridge {
        @JavascriptInterface
        public void saveFile(final String name, final String mime, final String base64) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                        String safe = name.replaceAll("[^A-Za-z0-9._-]", "-");
                        if (Build.VERSION.SDK_INT >= 29) {
                            ContentValues cv = new ContentValues();
                            cv.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                            cv.put(MediaStore.Downloads.RELATIVE_PATH,
                                    Environment.DIRECTORY_DOWNLOADS + "/ARCHON-Valet");
                            Uri uri = getContentResolver().insert(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                            if (uri == null) throw new Exception("MediaStore insert failed");
                            OutputStream out = getContentResolver().openOutputStream(uri);
                            out.write(bytes);
                            out.close();
                        } else {
                            File dir = new File(getExternalFilesDir(
                                    Environment.DIRECTORY_DOWNLOADS), "ARCHON-Valet");
                            if (!dir.exists()) dir.mkdirs();
                            FileOutputStream out = new FileOutputStream(new File(dir, safe));
                            out.write(bytes);
                            out.close();
                        }
                        Toast.makeText(MainActivity.this,
                                "Saved: Downloads/ARCHON-Valet/" + safe,
                                Toast.LENGTH_LONG).show();
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this,
                                "Save failed: " + e.getMessage(),
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void syncNotifications(final String json) {
            try {
                JSONObject o = new JSONObject(json);
                getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putBoolean("enabled", o.optBoolean("enabled", true))
                        .putInt("pending", o.optInt("pending", 0))
                        .putInt("exceptions", o.optInt("exceptions", 0))
                        .putInt("overdueQuotes", o.optInt("overdueQuotes", 0))
                        .putInt("overdueInvoices", o.optInt("overdueInvoices", 0))
                        .putString("appts", o.optJSONArray("appts") == null
                                ? "[]" : o.optJSONArray("appts").toString())
                        .apply();
                scheduleAll(MainActivity.this);
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void requestNotifications() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                    != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(
                                new String[]{Manifest.permission.POST_NOTIFICATIONS},
                                NOTIFY_REQ);
                    } else {
                        Toast.makeText(MainActivity.this,
                                notificationsAllowed(MainActivity.this)
                                        ? "Notifications already allowed."
                                        : "Notifications are off for this app — allow them in Settings > Apps > ARCHON VALET > Notifications.",
                                Toast.LENGTH_LONG).show();
                        scheduleAll(MainActivity.this);
                        if (web != null) {
                            web.evaluateJavascript(
                                    "window.updateNotifyStatus && updateNotifyStatus()", null);
                        }
                    }
                }
            });
        }

        @JavascriptInterface
        public void testNotification(final String title, final String body) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (!notificationsAllowed(MainActivity.this)) {
                        Toast.makeText(MainActivity.this,
                                "Notifications not allowed yet — tap Enable notifications first.",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    postNotification(MainActivity.this, 9001, title, body);
                    Toast.makeText(MainActivity.this,
                            "Test notification posted.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public String notificationStatus() {
            SharedPreferences p = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (!p.getBoolean("enabled", true)) return "Notifications OFF in VALET.";
            if (notificationsAllowed(MainActivity.this)) {
                return "Phone notifications ALLOWED — alarms armed on this device.";
            }
            return "Phone permission not granted yet — tap Enable notifications.";
        }
    }
}
