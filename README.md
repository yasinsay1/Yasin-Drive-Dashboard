# Yasin Drive Dashboard

| Where | What works |
|---|---|
| Phone | Black dashboard: GPS speed, internet radio, podcasts, favourites, Spotify / YouTube Music play controls |
| Android Auto | Official media interface: Favourites, Radio, Podcast |

Android Auto draws the car screen itself, so the dashboard and speedometer do **not** appear there.

## Install
1. Download the `yasin-drive-dashboard` artifact from the latest Actions run and install `app-debug.apk`.
2. Open it once and allow location.
3. In Android Auto settings, tap the version repeatedly to enable developer mode, then turn on
   "Unknown sources" in the developer settings menu.

For Spotify / YouTube Music controls, grant notification access when asked. On Android 13+ a directly
installed APK may first need App info > menu > Allow restricted settings.

## Data sources
Stations: [Radio Browser](https://www.radio-browser.info). Podcast search: Apple's iTunes Search API.
No account or key is needed.

The Gradle wrapper files are from the Gradle project (Apache-2.0).

## Kurulum notu

"Uygulama yüklenmedi" hatası alırsanız önce telefondaki eski Yasin Drive Dashboard sürümünü kaldırın: farklı anahtarla imzalanmış aynı paket, güncellemeyi engeller.
