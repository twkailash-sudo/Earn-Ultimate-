# EARN ULTIMATE — Android Build & Unity Ads Guide

## Unity Ads Direct SDK Configuration
- **SDK**: `com.unity3d.ads:unity-ads:4.22.0` (Direct Unity Ads Android SDK — no mediation/LevelPlay)
- **Game ID**: `800490832` (`UnityAdsConfig.GAME_ID`)
- **Rewarded Ad Unit ID**: `BP_Rewarded_Android` (`UnityAdsConfig.REWARDED_AD_UNIT_ID`)
- **Interstitial Ad Unit ID**: `BP_Interstitial_Android` (`UnityAdsConfig.INTERSTITIAL_AD_UNIT_ID`)
- **Live / Test Mode Toggle**: Configured via `UnityAdsConfig.TEST_MODE` in `app/src/main/java/com/example/ads/UnityAdsConfig.kt`. Set `TEST_MODE = true` temporarily during pre-release QA to serve Unity test ads, then set `TEST_MODE = false` for live production ads.

## Build Instructions

### 1. Debug APK
```bash
./gradlew :app:assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

### 2. Release APK
```bash
./gradlew :app:assembleRelease
```
Output: `app/build/outputs/apk/release/app-release.apk`

### 3. Signed Release APK / AAB
1. Generate a keystore (if you do not have one yet):
   ```bash
   keytool -genkey -v -keystore my-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload
   ```
2. Export your signing environment variables before running Gradle:
   ```bash
   export KEYSTORE_PATH=/path/to/my-upload-key.jks
   export STORE_PASSWORD=your_store_password
   export KEY_PASSWORD=your_key_password
   ./gradlew :app:assembleRelease   # Signed Release APK
   ./gradlew :app:bundleRelease     # Signed Android App Bundle (AAB) for Google Play
   ```

## Automatic GitHub APK Releases (GitHub Actions)
This project includes `.github/workflows/build-and-release-apk.yml`:
1. Push this project to GitHub (`main` or `master` branch) using AI Studio's **Settings → Push to GitHub**.
2. GitHub Actions automatically builds `EARN-ULTIMATE-v1.0-debug.apk` and publishes it under your repository's **Releases** tab (and as an **Actions** artifact).
3. You can also trigger a build manually anytime from the **Actions** tab → **Build and Release EARN ULTIMATE APK** → **Run workflow**.
4. *(Optional)* To also build a signed Release APK automatically, add `KEYSTORE_BASE64`, `STORE_PASSWORD`, and `KEY_PASSWORD` in GitHub **Settings → Secrets and variables → Actions**.
