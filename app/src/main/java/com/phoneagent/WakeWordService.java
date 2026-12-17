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
import android.util.Log;

import com.openwakeword.OpenWakeWord;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Koshin hands-free voice service.
 *
 * Wake phrase detection is performed locally by the ONNX openWakeWord pipeline.
 * Android SpeechRecognizer is started only AFTER the local detector hears the
 * wake phrase, to capture the user's command. It is never used as the wake detector.
 */
public final class WakeWordService extends Service {
    private static final String TAG = "KoshinWakeWord";
    private static final String CHANNEL = "koshin_wake_word";
    private static final int NOTIFICATION_ID = 7318;
    private static final String ACTION_STOP = "com.phoneagent.action.STOP_KOSHIN_LISTENING";
    private static final String MODEL_ASSET = "hey_koshin.onnx";
    private static final float DETECTION_THRESHOLD = 0.62f;
    private static final long COMMAND_TIMEOUT_MS = 12000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static volatile boolean active = false;
    private static volatile WakeWordService instance;

    private OpenWakeWord detector;
    private SpeechRecognizer commandRecognizer;
    private TextToSpeech tts;
    private boolean destroyed;
    private boolean awaitingCommand;
    private boolean commandListening;
    private boolean speaking;
    private boolean ttsReady;
    private String queuedSpeech;
    private Runnable afterSpeech;
    private int commandRetries;

    private final Runnable commandTimeout = () -> {
        if (!awaitingCommand) return;
        updateNotification("No command heard. Returning to Hey Koshin listening.");
        resumeWakeListening();
    };

    public static void start(Context context) {
        Intent intent = new Intent(context, WakeWordService.class);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
        else context.startService(intent);
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, WakeWordService.class));
    }

    public static boolean isRunning() { return active; }

    public static boolean isModelInstalled(Context context) {
        try (InputStream input = context.getAssets().open(MODEL_ASSET)) {
            return input.read() >= 0;
        } catch (Exception missing) {
            return false;
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        active = true;
        instance = this;
        createChannel();
        try {
            Notification n = notification("Starting local Hey Koshin detector");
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
                int languageResult = tts.setLanguage(Locale.getDefault());
                if (languageResult == TextToSpeech.LANG_MISSING_DATA
                        || languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.US);
                }
                tts.setSpeechRate(1.05f);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) {
                        MAIN.post(() -> finishSpeech());
                    }
                    @Override public void onError(String id) {
                        MAIN.post(() -> finishSpeech());
                    }
                });
                if (queuedSpeech != null) {
                    String text = queuedSpeech;
                    queuedSpeech = null;
                    speakThen(text, afterSpeech);
                }
            } else {
                // Voice output is optional: continue the interaction if this phone has no TTS voice.
                Runnable next = afterSpeech;
                afterSpeech = null;
                queuedSpeech = null;
                if (next != null) MAIN.post(next);
                else MAIN.post(WakeWordService.this::startWakeDetector);
            }
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        AgentService agent = AgentService.instance;
        if (agent != null) agent.ensureAssistantBubble();

        if (!isModelInstalled(this)) {
            updateNotification("Missing hey_koshin.onnx. Add the trained model to app/src/main/assets.");
            Log.e(TAG, "Cannot start: app/src/main/assets/hey_koshin.onnx is not installed.");
            stopSelf();
            return START_NOT_STICKY;
        }
        startWakeDetector();
        return START_NOT_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, "Koshin voice assistant", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Shows when Koshin's local wake-word detector is active.");
            channel.setSound(null, null);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private Notification notification(String message) {
        Intent stop = new Intent(this, WakeWordService.class).setAction(ACTION_STOP);
        PendingIntent pending = PendingIntent.getService(this, 7319, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return builder.setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Koshin is active")
                .setContentText(message)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_mic, "Stop listening", pending).build())
                .build();
    }

    private void updateNotification(String message) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && active) manager.notify(NOTIFICATION_ID, notification(message));
    }

    private void startWakeDetector() {
        if (destroyed || !active || awaitingCommand || speaking) return;
        if (AgentService.running) {
            MAIN.postDelayed(this::startWakeDetector, 1000);
            return;
        }
        try {
            if (detector == null) {
                detector = new OpenWakeWord.Builder(getApplicationContext())
                        .setModelAsset(MODEL_ASSET)
                        .setThreshold(DETECTION_THRESHOLD)
                        .setDebounceMs(2500L)
                        .build();
            }
            updateNotification("Listening locally for “Hey Koshin” · ONNX");
            detector.start(score -> {
                if (destroyed || !active || awaitingCommand || speaking || AgentService.running) return;
                Log.i(TAG, "Hey Koshin detected, confidence=" + score);
                onWakeDetected();
            });
        } catch (Exception e) {
            Log.e(TAG, "Unable to start local wake detector", e);
            updateNotification("Local wake detector failed to start. Check the model and microphone permission.");
            stopSelf();
        }
    }

    private void onWakeDetected() {
        if (awaitingCommand || destroyed) return;
        awaitingCommand = true;
        commandRetries = 0;
        MAIN.removeCallbacks(commandTimeout);
        stopDetector();
        updateNotification("Hey Koshin heard. Waiting for your command.");
        speakThen("Yes, I'm listening.", () -> {
            if (!awaitingCommand || destroyed) return;
            startCommandRecognition();
            MAIN.removeCallbacks(commandTimeout);
            MAIN.postDelayed(commandTimeout, COMMAND_TIMEOUT_MS);
        });
    }

    private void createCommandRecognizer() {
        if (commandRecognizer != null || destroyed) return;
        try {
            if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                commandRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
            } else {
                commandRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            }
            commandRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(android.os.Bundle params) {
                    commandListening = true;
                    updateNotification("Listening to your command.");
                }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { commandListening = false; }
                @Override public void onError(int error) {
                    commandListening = false;
                    if (!awaitingCommand || destroyed) return;
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        updateNotification("Microphone permission was removed.");
                        stopSelf();
                    } else if (commandRetries++ < 1) {
                        MAIN.postDelayed(WakeWordService.this::startCommandRecognition, 450);
                    } else {
                        updateNotification("I couldn't hear the command. Try “Hey Koshin” again.");
                        resumeWakeListening();
                    }
                }
                @Override public void onResults(android.os.Bundle results) {
                    commandListening = false;
                    ArrayList<String> matches = results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String command = matches == null || matches.isEmpty() ? "" : matches.get(0).trim();
                    if (command.isEmpty()) {
                        resumeWakeListening();
                    } else {
                        dispatchCommand(command);
                    }
                }
                @Override public void onPartialResults(android.os.Bundle partialResults) { }
                @Override public void onEvent(int eventType, android.os.Bundle params) { }
            });
        } catch (Exception e) {
            Log.e(TAG, "Could not create command recognizer", e);
            updateNotification("Phone speech recognition is unavailable for commands.");
            resumeWakeListening();
        }
    }

    private void startCommandRecognition() {
        if (!awaitingCommand || destroyed || speaking) return;
        createCommandRecognizer();
        if (commandRecognizer == null) return;
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            commandRecognizer.startListening(intent);
        } catch (Exception e) {
            Log.e(TAG, "Could not start command recognition", e);
            if (commandRetries++ < 1) MAIN.postDelayed(this::startCommandRecognition, 500);
            else resumeWakeListening();
        }
    }

    private void dispatchCommand(String command) {
        MAIN.removeCallbacks(commandTimeout);
        awaitingCommand = false;
        stopCommandRecognizer();

        AgentService agent = AgentService.instance;
        if (agent == null) {
            updateNotification("Enable Orca's Accessibility service before giving Koshin tasks.");
            speakThen("Please enable the accessibility service first.", this::resumeWakeListening);
            return;
        }
        if (AgentService.running) {
            updateNotification("Koshin is busy. Please wait for the current task to finish.");
            resumeWakeListening();
            return;
        }

        updateNotification("Command received. Executing with Orca.");
        agent.ensureAssistantBubble();
        speakThen("Okay. I'm working on it.", () -> {
            try {
                agent.send(null, command, "koshin_voice", null);
            } catch (Exception e) {
                Log.e(TAG, "Could not send voice command to Orca", e);
                updateNotification("I couldn't start that task. Say Hey Koshin to try again.");
                resumeWakeListening();
            }
        });
    }

    private void stopDetector() {
        if (detector != null) {
            try { detector.stop(); } catch (Exception e) { Log.w(TAG, "Detector stop failed", e); }
        }
    }

    private void stopCommandRecognizer() {
        if (commandRecognizer != null) {
            try { commandRecognizer.cancel(); } catch (Exception ignored) { }
            try { commandRecognizer.destroy(); } catch (Exception ignored) { }
            commandRecognizer = null;
        }
        commandListening = false;
    }

    private void resumeWakeListening() {
        MAIN.removeCallbacks(commandTimeout);
        awaitingCommand = false;
        stopCommandRecognizer();
        if (!destroyed && active) MAIN.postDelayed(this::startWakeDetector, 250);
    }

    private void speakThen(String words, Runnable next) {
        if (destroyed || !active) {
            if (next != null) next.run();
            return;
        }
        if (!ttsReady || tts == null) {
            queuedSpeech = words;
            afterSpeech = next;
            return;
        }
        speaking = true;
        afterSpeech = next;
        int result = tts.speak(words, TextToSpeech.QUEUE_FLUSH, null,
                "koshin-" + System.currentTimeMillis());
        if (result == TextToSpeech.ERROR) finishSpeech();
    }

    private void finishSpeech() {
        speaking = false;
        Runnable callback = afterSpeech;
        afterSpeech = null;
        if (callback != null) callback.run();
        else if (!awaitingCommand) startWakeDetector();
    }

    public static void onTaskFinished() {
        WakeWordService service = instance;
        if (service != null && active) {
            MAIN.post(() -> {
                service.updateNotification("Task finished. Koshin is ready.");
                service.speakThen("I'm ready for your next command.", () -> {
                    service.updateNotification("Listening locally for “Hey Koshin”");
                    service.startWakeDetector();
                });
            });
        }
    }

    @Override public void onDestroy() {
        destroyed = true;
        active = false;
        if (instance == this) instance = null;
        MAIN.removeCallbacks(commandTimeout);
        stopDetector();
        if (detector != null) {
            try { detector.release(); } catch (Exception e) { Log.w(TAG, "Detector release failed", e); }
            detector = null;
        }
        stopCommandRecognizer();
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Exception ignored) { }
            tts = null;
        }
        ttsReady = false;
        speaking = false;
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
