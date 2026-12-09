# ShortStop

ShortStop is a native Android app for reducing time spent on YouTube Shorts and Instagram Reels. It can close either short-form player, track time spent in the two apps, and send reminders when you reach your daily limits.

## Features

| Feature | How it works |
| --- | --- |
| Shorts and Reels blocking | Independent switches on Home tell ShortStop to go back when it detects the dedicated player in the native YouTube or Instagram app. |
| Usage and limits | Android Usage Access measures foreground time across the full YouTube and Instagram apps. You can set a daily limit for each app and receive optional warnings and reminders. |
| Weekly insights | Compare combined usage this week and last week. Weeks start on Sunday. |
| Streaks | A verified, completed day below the combined daily limit extends your streak. A verified zero-use day counts. |
| Friends leaderboard | Find friends by username, accept requests, and compare this week's combined usage. The lowest total ranks first. Removing a friend ends sharing in both directions. |

Blocking relies on the player controls exposed by each app to Android Accessibility. YouTube and Instagram updates can change which player layouts ShortStop recognizes.

## Set up ShortStop on Android

1. Sign in or create an account.
2. To block short-form players, switch on **YouTube Shorts** or **Instagram Reels** on Home. Tap **Enable ShortStop in Accessibility settings** and enable **ShortStop blocking**.
3. To measure usage and enable limit checks, open **Insights** and follow the **Usage Access** prompt. Select ShortStop in Android settings and allow usage access.
4. Allow notifications to receive limit alerts. Adjust limits, advance warnings, and reminders in **Settings**.

Accessibility powers player blocking. Usage Access powers tracking, and notification permission lets Android show the alerts.

## Build and test

- Android Studio with **Android SDK Platform 37** installed.
- **JDK 25** for the Gradle daemon. The repository includes the Gradle wrapper.
- An emulator or Android device running **Android 8.0 (API 26)** or later.
- Firebase Authentication and Cloud Firestore configured for the Android application ID `com.example.shortformblocker`.

Open the repository in Android Studio and let Gradle sync. To use a separate Firebase project, register the Android app with that application ID, place the project's `google-services.json` in `app/`, and enable **Email/Password** under Firebase Authentication. Create a Cloud Firestore database and publish rules that support the app's owner-only usage records and accepted-friend leaderboard access. The Firestore Console manages the live rules separately from the Android build.

From the repository root:

```sh
./gradlew :app:installDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

Use `gradlew.bat` in place of `./gradlew` on Windows. Connect a device or start an emulator before running `:app:installDebug`.

## Usage data and sharing

ShortStop keeps the per-app breakdown in private Firestore records. Accepted friends can read the separate daily totals used by the leaderboard. The accessibility service checks for the player on the device, and accessibility screen contents stay on the device.

While the monitoring service is running, ShortStop syncs increased usage to Firestore at most once a minute. It also checks recent device history at startup and after midnight so recent totals can catch up.
