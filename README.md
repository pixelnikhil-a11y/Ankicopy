# AnkiCopy — standalone gamepad-driven Anki + AI bridge

This replaces MacroDroid/Tasker/AutoInput entirely. It's a single Android
Accessibility Service that listens for your gamepad's button presses
directly and drives everything itself: reading the card, switching apps,
pasting, sending, scrolling, and split-screening.

## Why this avoids the old problems
- **No screen-scraping/OCR** - reads the actual view hierarchy, filtered to
  AnkiDroid's WebView node only, so toolbar/timer/chapter text can't leak in.
- **No fixed delays** - waits for the target app's window to actually be in
  the foreground before pasting, instead of guessing a sleep duration.
- **No third-party automation app** - the accessibility service intercepts
  `KEYCODE_BUTTON_A/B/X/Y/START/SELECT` itself via `onKeyEvent`, so there's
  nothing else installed or running to glitch.

## RAM/behavior at rest
This is a single bound `AccessibilityService`. It does not run a background
thread, foreground service notification, or polling loop while idle - it is
purely event-driven, woken by the system only when a key event or window
change arrives. The only time it runs a short-lived timer is for the ~4
second window while actively completing a triggered copy-and-send action.
This is the same resource model as any other accessibility service (a
screen reader, a password manager's autofill, etc.) - a few MB resident,
not scheduled work.

## Default button mapping (edit in `AnkiAccessibilityService.onKeyEvent`)
| Button | Action |
|---|---|
| A | Copy current card -> switch to your AI app -> paste -> send |
| B | Controlled smooth scroll down (long-duration gesture, not a jump) |
| X | Cycle AI target: ChatGPT -> Claude -> Gemini -> back to ChatGPT |
| Y | Launch AnkiDroid + your AI app in split screen |
| Start | Close to home screen |
| Select | Toggle a tiny corner overlay showing which AI is active |

## Build & install
1. Install Android Studio.
2. Open the `AnkiCopy/` folder as a project, let Gradle sync.
3. `Build -> Build Bundle(s)/APK(s) -> Build APK(s)`, install the APK on
   your phone (no root needed - standard sideload install).

## One-time on-phone setup
1. Open the AnkiCopy app.
2. Tap **Open Accessibility Settings** -> find AnkiCopy -> turn it **ON**.
3. (Optional) Tap **Allow Display Over Other Apps** if you want the Select
   button's status overlay.
4. Pick your default AI app from the dropdown (ChatGPT / Claude / Gemini).
5. Optionally set a suffix line that gets appended to every copied card
   (e.g. "Explain the educational content only.").
6. That's it - plug in your controller, open AnkiDroid, and press A.

## Important limitations, stated plainly
- **Paste + Send targeting is heuristic.** Each AI app's message box and
  send button are found by matching common resource-id/text patterns (see
  `AiTarget.kt` — `inputHints` / `sendHints`). App UI updates can break this
  matching. When that happens you get a toast telling you exactly what
  failed (input box not found / send button not found), and the card
  **stays on your clipboard**, so worst case you paste manually - it never
  fails silently.
- **Split screen is best-effort.** `FLAG_ACTIVITY_LAUNCH_ADJACENT` reliably
  triggers split screen on tablets, foldables, and some manufacturer
  skins (Samsung DeX-style multi-window), but plain phone Android doesn't
  guarantee an automatic split-screen entry from a background service -
  some devices will just open the AI app fullscreen on top. If that
  happens on your device, you'll still need one manual drag-in from
  Recents the first time; there's no non-root way around a manufacturer
  that doesn't support programmatic split screen.
- **Package names assumed:** `com.openai.chatgpt`, `com.anthropic.claude`,
  `com.google.android.apps.bard` (Gemini). If your installed app uses a
  different package (regional variant, different release channel), update
  it in `AiTarget.kt`. You can check the real package name via Settings ->
  Apps -> [app] -> Advanced -> "App details" or any package-name-viewer app.

## Tuning the scroll feel
In `controlledScroll()`, the `duration` value (default `550L` ms) controls
how "floaty" vs "snappy" the scroll feels - raise it for a slower glide,
lower it for a quicker but still smooth motion. The start/end Y positions
(`0.75f`/`0.35f` of screen height) control how far one press scrolls;
narrow that gap for smaller scroll steps.

## Customizing button mapping
All six actions are plain function calls in `onKeyEvent()` in
`AnkiAccessibilityService.kt` - reassign any `KeyEvent.KEYCODE_BUTTON_*` to
any function, or add more (e.g. `KEYCODE_BUTTON_L1`/`R1`/`THUMBL` etc. are
all available the same way) if your controller has more mappable inputs.

## Getting the APK via GitHub Actions (no Android Studio needed)
1. Create a new GitHub repo (public or private, either works).
2. Upload the entire contents of this folder to that repo (including the
   `.github/workflows/build.yml` file — GitHub Desktop, the GitHub web
   "upload files" button, or `git push` all work).
3. Go to the repo's **Actions** tab. A workflow run should start
   automatically (or click **Run workflow** if it didn't).
4. Wait for the green checkmark (first run takes ~5-8 minutes since it
   downloads the Android SDK and Gradle fresh).
5. Click into the finished run → scroll to **Artifacts** → download
   **AnkiCopy-debug-apk** (a zip containing `app-debug.apk`).
6. Unzip that on your phone (or transfer the zip to your phone and unzip
   with any file manager) to get `app-debug.apk`.

## Installing the APK on your phone
1. Transfer `app-debug.apk` to your phone (Google Drive, USB cable, email
   to yourself, whatever's easiest).
2. Tap the file in your phone's file manager. Android will prompt
   **"Install unknown apps"** the first time — allow it just for the app
   you're installing from (e.g. Files, Chrome, or Drive), this is normal
   for any sideloaded APK and doesn't require root.
3. Tap **Install**. Once installed, follow the "One-time on-phone setup"
   steps earlier in this README (enable Accessibility, pick your AI app).

Note: this is a **debug** build (unsigned release-wise, but Android signs
debug builds automatically with a debug key so they install fine). It's
meant for your own personal use — don't distribute it further, since debug
builds aren't optimized or hardened for public release.
