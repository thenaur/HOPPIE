<p align="center">
  <img src="app/src/main/res/drawable/hoppie_face.png" alt="HOPPIE bunny mascot" width="100" align="middle">
  <img src="app/src/main/res/drawable/hoppie_text.png" alt="HOPPIE" width="240" align="middle">
</p>

<p align="center">₍ᐢ. .ᐢ₎ Offline file sharing for nearby Android devices</p>

HOPPIE is a native Android app for sending files directly between nearby devices without internet access. It uses two peer-to-peer transfer modes, Google Nearby Connections and Wi-Fi Direct.

## Features

- **Send and receive multiple files.** Select files through Android’s built-in file picker, discover a nearby device, and follow transfer progress in the app.
- **Approve the connection and the files.** Both users compare verification digits and approve the connection. The receiver then reviews the file offer and can accept or decline it.
- **Verify file integrity.** HOPPIE computes a SHA-256 hash for each outgoing file and checks it against the saved file on the receiving device.
- **Handle duplicates and filename collisions.** HOPPIE compares file sizes and SHA-256 hashes to detect duplicates at the destination. The receiver can skip duplicates or save copies. Incoming files with conflicting names receive distinct filenames to avoid overwrites.
- **Browse received files.** Search and sort the local library, view supported previews, and open files in compatible Android apps.
- **Manage local preferences.** Customize the device name, save location, and duplicate handling in the profile. Transfer history and notifications help users review past activity.

## Tech stack and APIs

| Area | Technologies and APIs | Role |
| --- | --- | --- |
| Android UI | Kotlin, Jetpack Compose, Material 3, Navigation Compose | Renders screens and manages navigation. |
| State and concurrency | AndroidX ViewModel, Kotlin Coroutines, StateFlow | Publishes discovery and transfer state for the UI to observe and handles asynchronous work. |
| Peer-to-peer transfer | Google Nearby Connections API, Android Wi-Fi P2P API, TCP sockets | Discovers and connects devices. The Wi-Fi Direct mode carries file data over TCP. |
| File access and sharing | Activity Result API, Storage Access Framework, ContentResolver, MediaStore, FileProvider, Android intents | Selects, reads, saves, and opens files through Android. |
| Previews and thumbnails | PdfRenderer, BitmapFactory, MediaMetadataRetriever | Renders PDFs, decodes images, and extracts video frames. |
| Local persistence | Room (SQLite), SharedPreferences | Stores structured library metadata in Room and saves preferences such as device name and duplicate handling in SharedPreferences. File contents are stored on the device. |
| File integrity | Java MessageDigest with SHA-256 | Computes and compares content hashes. |
| Permissions and notifications | Android runtime permissions and notification APIs | Requests permissions and displays system notifications. |

## Setup

1. Get a local copy of the HOPPIE source and open the project root in Android Studio.
2. Let Android Studio sync Gradle. Install the Android SDK version and build components requested by the project.
3. Connect two compatible physical Android devices with USB debugging enabled. Select each device in Android Studio and run the app on both.
4. Open HOPPIE on both devices. Enable Wi-Fi and, for Nearby Connections, enable Bluetooth when prompted. Grant the permissions Android requests for the selected transfer mode.

## Try a transfer

1. Open **Send** on one device, choose the files, and open **Receive** on the other device. Use the same transfer mode on both devices.
2. Connect to the nearby peer. Compare the verification digits and approve the connection on both devices.
3. On the receiving device, review and accept the file offer. Resolve any duplicates if prompted.
4. Follow the transfer progress, then open the received files from the **Library**.

## Team ૮ ˶ᵔ ᵕ ᵔ˶ ა

- Athena Ashley R. Punzalan
- Susan Marie R. Estil
- Haidie N. Fanoga
