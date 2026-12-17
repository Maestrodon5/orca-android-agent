package com.phoneagent;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Persistent voice entry point for Koshin.
 *
 * Android's installed speech recognizer is used in short, restarted recognition windows.
 * Prefer the on-device recognizer when available; request offline recognition on the
 * system fallback. The microphone is active only while this user-started foreground
 * service is running and can always be stopped from its notification.
 */
public final class WakeWordService extends Service {
    private static final String CHANNEL = "koshin_wake_word";
    private static final int NOTIFICATION_ID = 7318;
    private static final String ACTION_STOP = "com.phoneagent.action.STOP_KOSHIN_LISTENING";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static volatile boolean active = false;
    private static volatile WakeWordService instance;
    private SpeechRecognizer recognizer;
    private boolean awaitingCommand = false;
    private boolean usingOnDevice = false;
    private boolean listening = false;
    private boolean destroyed = false;
    private boolean speaking = false;
    private boolean ttsReady = false;
    private TextToSpeech tts;
    private String queuedSpeech;
    private Runnable afterSpeech;
    private final Runnable commandTimeout = () -> {
        awaitingCommand = false;
        updateNotification("Listening for “Hey Koshin”");
    };

    public static void start(Context context) {
        Intent i = new Intent(context, WakeWordService.class);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
        else context.startService(i);
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, WakeWordService.class));
    }

    public static boolean isRunning() { return active; }

    @Override public void onCreate() {
        super.onCreate();
        active = true;
        instance = this;
        createChannel();
        Notification n = notification("Listening for “Hey Koshin”");
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (SecurityException e) {
            active = false;
            stopSelf();
            return;
        }
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                ttsReady = true;
                tts.setLanguage(Locale.getDefault());
                tts.setSpeechRate(1.08f);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) {
                        MAIN.post(() -> {
                            speaking = false;
                            Runnable next = afterSpeech;
                            afterSpeech = null;
                            if (next != null) next.run();
                            else startListeningSoon(150);
                        });
                    }
                    @Override public void onError(String id) {
                        MAIN.post(() -> {
                            speaking = false;
                            Runnable next = afterSpeech;
                            afterSpeech = null;
                            if (next != null) next.run();
                            else startListeningSoon(150);
                        });
                    }
                });
                if (queuedSpeech != null) {
                    String say = queuedSpeech;
                    queuedSpeech = null;
                    speakThen(say, afterSpeech);
                }
            }
        });
        createRecognizer();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (recognizer == null && !destroyed) createRecognizer();
        AgentService agent = AgentService.instance;
        if (agent != null) agent.ensureAssistantBubble();
        startListeningSoon(250);
        return START_NOT_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CHANNEL, "Koshin voice assistant",
                    NotificationManager.IMPORTANCE_LOW);
            c.setDescription("Shows when Koshin is listening for its wake phrase.");
            c.setSound(null, null);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(c);
        }
    }

    private Notification notification(String text) {
        Intent stop = new Intent(this, WakeWordService.class).setAction(ACTION_STOP);
        PendingIntent pi = PendingIntent.getService(this, 7319, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Koshin is active")
                .setContentText(text)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(R.drawable.ic_mic, "Stop listening", pi).build())
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && active) nm.notify(NOTIFICATION_ID, notification(text));
    }

    private void createRecognizer() {
        if (destroyed) return;
        try {
            if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
                usingOnDevice = true;
            } else {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this);
                usingOnDevice = false;
            }
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(android.os.Bundle params) { listening = true; }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { listening = false; }
                @Override public void onError(int error) {
                    listening = false;
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        updateNotification("Microphone permission was removed. Open Koshin settings.");
                        stopSelf();
                    } else {
                        startListeningSoon(error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ? 1000 : 650);
                    }
                }
                @Override public void onResults(android.os.Bundle results) {
                    listening = false;
                    ArrayList<String> matches = results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches != null && !matches.isEmpty()) handleRecognized(matches.get(0));
                    startListeningSoon(450);
                }
                @Override public void onPartialResults(android.os.Bundle partialResults) { }
                @Override public void onEvent(int eventType, android.os.Bundle params) { }
            });
            updateNotification(usingOnDevice
                    ? "Listening locally for “Hey Koshin”"
                    : "Listening for “Hey Koshin” using your phone's speech service");
            startListeningSoon(350);
        } catch (Exception e) {
            updateNotification("Speech recognition is unavailable on this phone.");
            stopSelf();
        }
    }

    private void startListeningSoon(long delayMs) {
        MAIN.removeCallbacks(startListening);
        MAIN.postDelayed(startListening, delayMs);
    }

    private final Runnable startListening = () -> {
        if (destroyed || !active || recognizer == null || listening || speaking) return;
        if (AgentService.running) { startListeningSoon(1200); return; }
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            recognizer.startListening(i);
        } catch (Exception e) {
            listening = false;
            startListeningSoon(1200);
        }
    };

    private void handleRecognized(String spoken) {
        String text = spoken == null ? "" : spoken.trim();
        if (text.isEmpty()) return;
        String normalized = text.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim();
        int wake = normalized.indexOf("hey koshin");
        if (wake < 0 && awaitingCommand) {
            if (normalized.equals("koshin") || normalized.equals("hey koshin")) {
                MAIN.removeCallbacks(commandTimeout);
                MAIN.postDelayed(commandTimeout, 8000);
                updateNotification("Koshin heard you. Say your command.");
                return;
            }
            dispatchCommand(text);
            return;
        }
        if (wake < 0) return;

        String command = normalized.substring(wake + "hey koshin".length()).trim();
        if (command.isEmpty()) {
            awaitingCommand = true;
            MAIN.removeCallbacks(commandTimeout);
            updateNotification("Koshin heard you. Say your command.");
            speakThen("Yes, I'm listening.", () -> {
                MAIN.removeCallbacks(commandTimeout);
                MAIN.postDelayed(commandTimeout, 10000);
                startListeningSoon(150);
            });
        } else {
            awaitingCommand = false;
            dispatchCommand(command);
        }
    }

    private void dispatchCommand(String command) {
        MAIN.removeCallbacks(commandTimeout);
        awaitingCommand = false;
        AgentService agent = AgentService.instance;
        if (agent == null) {
            updateNotification("Enable Orca's Accessibility service to run commands.");
            return;
        }
        if (AgentService.running) {
            updateNotification("Koshin is busy. Wait for the current task to finish.");
            return;
        }
        updateNotification("Command received. Executing with Orca.");
        if (recognizer != null) { try { recognizer.cancel(); } catch (Exception ignored) { } listening = false; }
        agent.ensureAssistantBubble();
        speakThen("Okay. I'm working on it.", () ->
                agent.send(null, command, "koshin_voice", null));
    }

    private void speakThen(String words, Runnable next) {
        if (destroyed || !active) { if (next != null) next.run(); return; }
        if (!ttsReady || tts == null) {
            queuedSpeech = words;
            afterSpeech = next;
            if (tts == null) {
                if (next != null) next.run();
                startListeningSoon(250);
            }
            return;
        }
        speaking = true;
        afterSpeech = next;
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception ignored) { }
            listening = false;
        }
        int result = tts.speak(words, TextToSpeech.QUEUE_FLUSH, null, "koshin-" + System.currentTimeMillis());
        if (result == TextToSpeech.ERROR) {
            speaking = false;
            Runnable callback = afterSpeech;
            afterSpeech = null;
            if (callback != null) callback.run();
            else startListeningSoon(150);
        }
    }

    public static void onTaskFinished() {
        WakeWordService s = instance;
        if (s != null && active) {
            s.updateNotification("Task finished. Koshin is ready.");
            s.speakThen("I'm ready for your next command.", () -> {
                s.updateNotification("Listening for “Hey Koshin”");
                s.startListeningSoon(150);
            });
        }
    }

    @Override public void onDestroy() {
        destroyed = true;
        active = false;
        if (instance == this) instance = null;
        MAIN.removeCallbacks(startListening);
        MAIN.removeCallbacks(commandTimeout);
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception ignored) { }
            try { recognizer.destroy(); } catch (Exception ignored) { }
            recognizer = null;
        }
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Exception ignored) { }
            tts = null;
        }
        ttsReady = false;
        speaking = false;
        listening = false;
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
