# Skydive Agent (Android)

A pure on-device Android screen-control agent inspired by ChatGPT Skydive. It runs with **no backend server**: your phone calls the Gemini API directly using an API key stored locally with `EncryptedSharedPreferences`.

## What's included
- **Accessibility screen control** (`SkydiveAccessibilityService`): reads the visible UI tree with exact pixel coordinates, captures screenshots on Android 11+ (`takeScreenshot()`), and performs taps, swipes, text input, Back, and Home.
- **Direct Gemini agent loop** (`GeminiClient` + `AgentLoop`): sends the UI tree + optional downscaled JPEG screenshot to Gemini, parses a single structured JSON action per turn, highlights the target, and executes it.
- **Floating overlay & voice input** (`SkydiveOverlayService` + `HighlightView`): draggable control pill with text input, push-to-talk Android `SpeechRecognizer`, tap/swipe highlight canvas, instant **Stop** button, and inline confirmation prompt for risky actions (Send, Pay, Delete, etc.).
- **Compose setup screen** (`MainActivity`): guides you through granting Accessibility, Overlay, and Microphone permissions, saving your Gemini API key, and launching the overlay.

## Requirements
- **Android Studio** (Ladybug or newer) with **JDK 17** and **Android SDK 35**
- An Android phone running **Android 8.0+ (API 26+)** — **Android 11+ (API 30+)** recommended so screenshot capture works alongside the UI tree
- A **Gemini API key** (from Google AI Studio)

## Build & Sideload
1. Open the `skydive-android` folder in **Android Studio**.
2. Let Gradle sync (it will download dependencies automatically).
3. Connect your Android phone with **USB debugging** enabled (or build an APK via **Build → Build Bundle(s) / APK(s) → Build APK(s)** and install it on your phone).
4. Press **Run** to install the debug app.

## First-Time Setup on Your Phone
1. Open **Skydive Agent**.
2. Enable **Accessibility Service → Skydive Screen Control**.
   - On Android 13+, if sideloaded APK settings are greyed out, go to **App info → ⋮ → Allow restricted settings** first, then return to Accessibility settings.
3. Grant **Display Over Other Apps**.
4. Grant **Microphone** (and Notifications on Android 13+).
5. Paste your **Gemini API key**, choose your model (default: `gemini-2.5-flash`), and tap **Save Settings**.
6. Tap **Start Overlay**, then switch to any app and use the floating pill's **Mic** or text field.

## Notes & Limitations
- Apps using `FLAG_SECURE` (banking, password managers, DRM) will block screenshots; the agent falls back to the UI tree or asks you to take over.
- Always keep **Confirm risky actions** enabled so the agent pauses before sending messages, deleting data, or paying.
