package com.example.sonicchat;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Base64;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;

public class MainActivity extends AppCompatActivity {

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_RESULT_CODE = 202;
    private static final String CHANNEL_ID = "WaveChatHighAlerts";
    private long lastBackPressTime = 0;

    private Ringtone defaultRingtone;
    private Vibrator vibrator;

    // Rock-Solid Raw PCM Audio Recorder (Never crashes or conflicts!)
    private final int AUDIO_SAMPLE_RATE = 8000;
    private volatile boolean isRecordingPcm = false;
    private ByteArrayOutputStream pcmOutStream;
    private Thread recordingThread;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.parseColor("#070913"));
        window.setNavigationBarColor(Color.parseColor("#0B0F1F"));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#070913"));

        webView = new WebView(this) {
            @Override
            protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(View.VISIBLE);
            }
        };

        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));
        setContentView(root);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });

        createNotificationChannel();
        requestRequiredPermissions();
        startBackgroundKeepAliveService();

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setTextZoom(100);

        webView.setBackgroundColor(Color.parseColor("#070913"));
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new NativeBridge(), "AndroidNative");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }

            @Override
            public boolean onShowFileChooser(WebView wv, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                startActivityForResult(Intent.createChooser(i, "Select Image"), FILE_CHOOSER_RESULT_CODE);
                return true;
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView != null) {
                    webView.evaluateJavascript("window.handleBackNavigation ? window.handleBackNavigation() : 'EXIT'", result -> {
                        if ("\"EXIT\"".equals(result)) {
                            long now = System.currentTimeMillis();
                            if (now - lastBackPressTime < 2000) {
                                moveTaskToBack(true);
                            } else {
                                lastBackPressTime = now;
                                Toast.makeText(MainActivity.this, "Press back again to minimize WaveChat", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
            }
        });

        webView.loadUrl("file:///android_asset/wavechat.html");
    }

    private void startBackgroundKeepAliveService() {
        try {
            Intent sIntent = new Intent(this, SonicRadarService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(sIntent);
            } else {
                startService(sIntent);
            }
        } catch (Exception ignored) {}
    }

    private void requestRequiredPermissions() {
        ArrayList<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.RECORD_AUDIO);
        perms.add(Manifest.permission.MODIFY_AUDIO_SETTINGS);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        ActivityCompat.requestPermissions(this, perms.toArray(new String[0]), 101);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "WaveChat Popup Alerts", NotificationManager.IMPORTANCE_HIGH
            );
            channel.enableVibration(true);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private void stopPhoneRingtone() {
        try {
            if (defaultRingtone != null && defaultRingtone.isPlaying()) defaultRingtone.stop();
            if (vibrator != null) vibrator.cancel();
        } catch (Exception ignored) {}
    }

    public class NativeBridge {

        // 1. DIRECT RAW PCM MICROPHONE RECORDER (100% Universal Across All Android Devices)
        @JavascriptInterface
        public String startNativeAudioRecord() {
            if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(MainActivity.this, new String[]{Manifest.permission.RECORD_AUDIO}, 101);
                return "NO_PERM";
            }
            if (isRecordingPcm) return "OK";

            try {
                int minBuf = AudioRecord.getMinBufferSize(
                        AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                );
                AudioRecord recorder = new AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        AUDIO_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minBuf, 4096)
                );

                if (recorder.getState() != AudioRecord.STATE_INITIALIZED) return "ERR_INIT";

                pcmOutStream = new ByteArrayOutputStream();
                isRecordingPcm = true;
                recorder.startRecording();

                recordingThread = new Thread(() -> {
                    byte[] buf = new byte[1024];
                    while (isRecordingPcm) {
                        int read = recorder.read(buf, 0, buf.length);
                        if (read > 0 && pcmOutStream.size() < 160000) { // Max ~10 sec per clip
                            pcmOutStream.write(buf, 0, read);
                        }
                    }
                    try {
                        recorder.stop();
                        recorder.release();
                    } catch (Exception ignored) {}
                });
                recordingThread.start();
                return "OK";
            } catch (Exception e) {
                isRecordingPcm = false;
                return "ERR";
            }
        }

        @JavascriptInterface
        public String stopNativeAudioRecord() {
            try {
                if (!isRecordingPcm) return "";
                isRecordingPcm = false;
                if (recordingThread != null) {
                    recordingThread.join(400);
                }
                if (pcmOutStream != null && pcmOutStream.size() > 800) {
                    byte[] rawPcm = pcmOutStream.toByteArray();
                    return Base64.encodeToString(rawPcm, Base64.NO_WRAP);
                }
            } catch (Exception ignored) {}
            return "";
        }

        // 2. DIRECT HARDWARE SPEAKER PCM PLAYER (Plays Voice Stream & Voice Notes Instantly!)
        @JavascriptInterface
        public void playBase64Audio(String base64Pcm) {
            new Thread(() -> {
                try {
                    String clean = base64Pcm.contains(",") ? base64Pcm.split(",")[1] : base64Pcm;
                    byte[] pcmBytes = Base64.decode(clean, Base64.NO_WRAP);
                    if (pcmBytes.length < 100) return;

                    AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) {
                        am.setMode(AudioManager.MODE_NORMAL);
                        am.setSpeakerphoneOn(true);
                    }

                    int minBuf = AudioTrack.getMinBufferSize(
                            AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                    );
                    AudioTrack track = new AudioTrack(
                            AudioManager.STREAM_MUSIC,
                            AUDIO_SAMPLE_RATE,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(minBuf, pcmBytes.length),
                            AudioTrack.MODE_STATIC
                    );
                    track.write(pcmBytes, 0, pcmBytes.length);
                    track.play();

                    long durationMs = (pcmBytes.length * 1000L) / (AUDIO_SAMPLE_RATE * 2);
                    Thread.sleep(durationMs + 150);
                    track.release();
                } catch (Exception ignored) {}
            }).start();
        }

        @JavascriptInterface
        public void showNotification(String title, String message) {
            try {
                Intent openIntent = new Intent(MainActivity.this, MainActivity.class);
                openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                PendingIntent pi = PendingIntent.getActivity(
                        MainActivity.this, 0, openIntent,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                );

                NotificationCompat.Builder builder = new NotificationCompat.Builder(MainActivity.this, CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.stat_notify_chat)
                        .setContentTitle(title)
                        .setContentText(message)
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setDefaults(NotificationCompat.DEFAULT_ALL)
                        .setAutoCancel(true)
                        .setContentIntent(pi);

                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.notify((int) (System.currentTimeMillis() % 100000), builder.build());
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void startRingtone() {
            runOnUiThread(() -> {
                try {
                    stopPhoneRingtone();
                    Uri ringUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                    defaultRingtone = RingtoneManager.getRingtone(getApplicationContext(), ringUri);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && defaultRingtone != null) {
                        defaultRingtone.setLooping(true);
                    }
                    if (defaultRingtone != null) defaultRingtone.play();

                    vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                    if (vibrator != null && vibrator.hasVibrator()) {
                        long[] pattern = {0, 800, 600, 800, 600};
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
                        } else {
                            vibrator.vibrate(pattern, 0);
                        }
                    }
                } catch (Exception ignored) {}
            });
        }

        @JavascriptInterface
        public void stopRingtone() {
            runOnUiThread(MainActivity.this::stopPhoneRingtone);
        }

        @JavascriptInterface
        public void dialPhoneNumber(String phoneNumber) {
            try {
                Intent intent = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phoneNumber));
                startActivity(intent);
            } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_RESULT_CODE) {
            if (filePathCallback == null) return;
            Uri[] res = (resultCode == RESULT_OK && data != null && data.getDataString() != null)
                    ? new Uri[]{Uri.parse(data.getDataString())} : null;
            filePathCallback.onReceiveValue(res);
            filePathCallback = null;
        }
    }
}