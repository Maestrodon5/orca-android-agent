# Train Koshin's custom wake-word model

This directory defines the **Hey Koshin** phrase model for the Android ONNX detector.

## Important distinction

- **My Voice** is the user's supplied voice reference and should be kept as a real-world validation sample.
- `hey_koshin.onnx` is a phrase detector. It is not a voice-cloning model and does not reproduce the user's voice.
- The Android app does **not** substitute Hey Jarvis, Alexa, or Mycroft. It requires the actual custom model.

## Train the model

The openWakeWord project provides an official Google Colab workflow for custom phrase models:

https://colab.research.google.com/drive/1q1oe2zOyZp7UsB3jJiQ1IFn8z5YfjwEb?usp=sharing

1. Open the notebook and set the phrase to exactly `hey koshin`.
2. Use `hey_koshin.yml` as the configuration reference. It requests 100,000 synthetic positive examples, 10,000 validation examples, noise/reverb augmentation, and false-positive validation.
3. Train the model and export the **openWakeWord-compatible ONNX classifier**. Do not export a TFLite model.
4. Test the model against varied speakers, accents, distances, room noise, music, and similar-sounding negative phrases.
5. Copy the final ONNX classifier to `app/src/main/assets/hey_koshin.onnx`.

The Android library supplies the shared mel-spectrogram and speech-embedding ONNX assets. Only the custom phrase classifier belongs at the path above.

## Validate with My Voice

Use the user's **My Voice** recording as a held-out real-world test after the model is trained. Confirm that the recording contains a clear “Hey Koshin” pronunciation, then test the detector score and false-positive behavior. A single recording is not enough to train a robust detector or prove reliability; collect additional positive and negative recordings across different sessions and environments.

Do not commit private voice recordings to this repository. Keep them local/private and use them only with the user's permission.

## Android runtime contract

The app uses `com.github.msnilsen:openwakeword-android:0.1.0` and loads the classifier with `.setModelAsset("hey_koshin.onnx")`. The expected classifier interface is openWakeWord-compatible (96-dimensional embedding sequence input and scalar confidence output). The runtime runs wake detection locally on-device; Android SpeechRecognizer is used only after detection to capture the task command.

Until the model is placed in the Android assets folder and the app is rebuilt, the Voice settings screen intentionally reports that the custom model is missing and will not claim to be listening.
