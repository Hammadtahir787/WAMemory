# WAMemory — Local WhatsApp Notification & Media Archiver

**WAMemory** is a privacy-first Android application built with Kotlin, Jetpack Compose, Material 3, and Room that archives WhatsApp and WhatsApp Business notification messages and accessible media locally on the user's device.

---

## 🛡️ Privacy Guarantee & Architecture Principles

* **Zero Network Permissions (`INTERNET` NOT requested)**: The Android Manifest does not declare `android.permission.INTERNET`. Messages and media cannot leave your device over the network.
* **Non-Invasive Notification Capture**: Uses Android's official `NotificationListenerService`. WAMemory **never** attempts to reverse-engineer WhatsApp's proprietary encrypted databases (`msgstore.db.crypt14`), bypass WhatsApp encryption, or intercept network traffic.
* **Truthful Archival Status**: All captured records are explicitly labeled with their exact captured status (`Previously Captured Notification`, `Edited Notification`, `WhatsApp Deleted Notice`, `Hidden Preview`). WAMemory never fabricates deleted events.
* **Local Storage & Hardware-Backed Encryption**: Notification records reside in an offline Room SQLite database. Backups are encrypted with **AES-256-GCM** using PBKDF2 passphrase key derivation and hardware-backed Android Keystore keys.
* **Storage Access Framework (SAF)**: Indexes accessible WhatsApp media files from standard directories (`Android/media/com.whatsapp/WhatsApp/Media`) and duplicates them safely into app-private storage to preserve copies before external deletion.

---

## 🏗️ Tech Stack

* **Language**: Kotlin 2.0.21
* **UI**: Jetpack Compose (BOM 2024.10.01) with Material 3 & Material Icons Extended
* **Architecture**: MVVM with Kotlin Coroutines & StateFlow / SharedFlow
* **Database**: Room 2.6.1 with KSP (Kotlin Symbol Processing)
* **Background Processing**: AndroidX WorkManager 2.9.1
* **System Hooks**: Android `NotificationListenerService`, Storage Access Framework (`DocumentFile`), `FileObserver`
* **Media Playback**: AndroidX Media3 (ExoPlayer 1.4.1) & Coil Compose 2.7.0
* **Security**: AndroidX Biometric 1.2.0, Android Keystore, AES-256-GCM

---

## 📱 Core Features

1. **WhatsApp & WhatsApp Business Notification Capture**:
   * Captures sender name, message preview text, timestamp, conversation title, and group chat indicators.
   * Handles bundled notifications, messaging style messages (`NotificationCompat.MessagingStyle`), and updates.
   * Suppresses generic summary lines (e.g. "3 new messages") to prevent duplicate clutter.
   * Flags hidden previews (e.g. lock screen content hiding).
2. **Smart Deduplication & Edit Tracking**:
   * Identifies rapid re-deliveries within a time window to prevent duplicate records.
   * Tracks message edits via notification keys: records original vs edited text.
3. **Search & Filter Archive**:
   * Full-text search across messages, contacts, and conversations.
   * Filter by app source (`WhatsApp` vs `WhatsApp Business`).
   * Date range filtering (`Today`, `Past 7 Days`, `Past 30 Days`, `All Time`).
4. **Media Indexing & Automatic Archiving**:
   * Storage Access Framework (SAF) folder picker for WhatsApp media folders.
   * SHA-256 deduplication ensures media is only copied once.
   * Automatic background periodic scanning via `WorkManager`.
5. **In-App Media Viewers**:
   * In-app image viewer with full zoom and system share intent.
   * In-app video player powered by AndroidX Media3 ExoPlayer.
   * Storage usage visualizer with categorized size breakdowns.
6. **Encrypted Backup & Restore**:
   * Export database and media index to an AES-256-GCM encrypted `.wambak` file.
   * Passphrase-protected import & restoration.
7. **Biometric Security & Privacy**:
   * Optional biometric app lock (Fingerprint / Face / Device PIN).
   * Storage management with auto-retention rules (30/60/90/180 days or forever).
   * Selective clearing: Clear messages only, clear media only, or factory reset.
8. **OEM Troubleshooting**:
   * Step-by-step guidance for Xiaomi, Samsung, OnePlus, and Huawei battery optimization exemptions.
   * "Show notification previews" check for WhatsApp settings.

---

## 🚀 Setup & Build Instructions

### Prerequisites
* **Java/JDK**: JDK 17 (Java 17 Temurin or compatible)
* **Android SDK**: Compile SDK 35, Min SDK 26
* **Gradle**: Gradle 8.13 (via included wrapper `./gradlew`)

### Build Commands
* Run unit tests:
  ```bash
  ./gradlew testDebugUnitTest
  ```
* Assemble debug APK:
  ```bash
  ./gradlew assembleDebug
  ```
* APK Output Path:
  ```
  app/build/outputs/apk/debug/app-debug.apk
  ```

---

## 📋 Manual Real-Device Testing Checklist

| Step | Action | Expected Result |
|---|---|---|
| **1. First Launch** | Open WAMemory after fresh installation | Onboarding wizard opens explaining local privacy, zero network usage, and steps. |
| **2. Permission Setup** | Tap "Grant Notification Access" | System Settings opens `NotificationListenerSettings`. Enable toggle for WAMemory. Status updates to "Granted". |
| **3. Media Folder Grant** | Tap "Select WhatsApp Media Folder" | Android document tree picker opens. Navigate to `Android/media/com.whatsapp/WhatsApp/Media` and tap "Use this folder". WAMemory indexes existing photos and videos. |
| **4. Notification Ingestion** | Receive a message on WhatsApp from a contact | Notification is detected. App appears on Dashboard under "Today's Messages" and in Chats list. |
| **5. Message Deletion Truthfulness** | Sender deletes the message ("This message was deleted") | WAMemory retains the previously captured message with status `Previously Captured`. If WhatsApp sends a deleted notice notification, it is labeled `WhatsApp Deleted Notice`. |
| **6. Message Edit Detection** | Sender edits a previously sent message | Both versions or edited status badge appears with toggle to view original text before the edit. |
| **7. Group Chat Parsing** | Receive message in a WhatsApp group | Group title and sender name are correctly separated. |
| **8. Video Playback** | Open Media Gallery -> tap a video tile | AndroidX Media3 ExoPlayer opens in-app with playback controls. |
| **9. Encrypted Backup Export** | Go to Settings > Backup > Export | Prompts for passphrase, creates `.wambak` file with AES-256-GCM. |
| **10. Biometric Lock** | Enable Biometric Lock in Settings -> Close app -> Reopen | Lock screen appears requesting fingerprint or device PIN before opening archive. |
| **11. Battery Optimization** | Open Troubleshooting screen -> Disable Battery Optimization | Prompt opens to exempt WAMemory from Android OEM aggressive task killers. |
