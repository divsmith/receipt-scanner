# Receipt Scanner for YNAB

Photograph a receipt, check the pre-filled form, submit it to YNAB. For personal use.

## Setup
1. Build: `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew testDebugUnitTest assembleDebug`
2. Install: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
3. In the app, paste a YNAB personal access token (Account Settings, Developer Settings).
4. Only credit card accounts are listed. End each account's name (or note) with the card's last 4 digits so
   it can be picked automatically. Sync, the reader and its API key are under the gear icon.

## Comparing the two capture buttons
"Scan receipt (auto-crop)" uses Google's ML Kit document scanner; "Take receipt photo" uses the plain camera.
Try both on the same receipts and keep whichever reads better.

## Receipt readers
In Settings, choose who reads receipts: this phone only (ML Kit), Groq or Claude. The cloud
choices need your own API key and send each receipt photo to that company. If the call fails, the
phone reads it instead. To add a provider, implement `ReceiptReader` and list it in `CloudProvider`.

## Notes
- Photos from the camera button are deleted after reading.
- Each transaction's memo ends in a short reference such as `[rs-1a2b3c4d]`, used to avoid sending it twice.
- Receipt images are not attached: the YNAB API has no way to upload them.
