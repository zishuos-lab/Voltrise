# Voltrise

**English** · [简体中文](README.zh-CN.md)

A battery monitor for Android with no ads, no account and no payments. The home page is a lake: it grows and shrinks with the battery, and a waterfall fills it while the phone is charging. If you prefer the sea, choose the tide instead.

![The home page in English, Chinese, Russian, Spanish and Arabic](docs/languages.png)

*All screenshots use sample data.*

## Download

Get the APK from [Releases](../../releases/latest) and open it on your phone. Android asks you to allow the installation, because the app does not come from a store. From version 1.10.0 on, the app can find and install later versions itself.

## What it does

- **Charge records.** Start, end, duration and peak power of every charge, and how long each part took, such as 80% to 90%.
- **Look back.** Slide to any moment of the last 24 hours to see the level, the temperature and whether the phone was plugged in.
- **Daily use.** How much was used and charged on each of the last seven days, with a curve for each day.
- **One plain sentence.** For example, when the phone will be full, or whether today drains faster than usual. The phone is only compared with its own past.
- **Battery health.** Estimated from real charges and marked as an estimate.
- **Alerts** for a charge level and for high temperature.
- **On the lock screen while charging.** Level, power and time left. More bolts mean faster charging. It goes away when you unplug.
- **Updates in the app.** One notification for each new version. Nothing is downloaded or installed until you say so.
- **A guide in large type**, behind the light bulb on the home page.
- **Two pictures to choose from.** A lake, or a beach where the tide rises with the battery. The sky follows the time of day where you are, from dawn to deep night.
- **Home screen widgets.** A round lake, a water bar or a little landscape. Add them under Settings, Home screen widgets.
- **Earbuds and watch.** With your consent, the home page shows the battery of connected Bluetooth devices: left, right and case for earbuds that report them. Three more widgets show the same on the home screen. A device that reports no level says so; nothing is guessed. A Galaxy Watch or another Wear OS watch needs the small watch app, see below.
- **Weather in the picture** (optional). Rain outside means rain on the lake.
- **Five languages.** English, Simplified Chinese, Russian, Spanish and Arabic. The app follows the phone's language, or you can pick one in its settings.
- **Backup.** Export all records to a file and import them on another phone.

![The three home screen widgets](docs/widgets.png)

![The three widgets for earbuds and watch](docs/devices.png)

The pictures below show the Chinese interface.

![Home page at 90%, charging and at 12%: the lake above, the tide below](docs/home.png)

![Looking back, and the parts of one charge](docs/look-back.png)

![Dark mode and weather](docs/weather.png)

## Watch app (optional)

A Wear OS watch does not tell other apps its battery level, so Voltrise needs a small app on the watch. It is the zip file next to the APK in [Releases](../../releases/latest). It has to be installed with `adb install` over wireless debugging, so it is for people who know how to do that. Without it, everything else works, and the watch shows no level. It was tried on a Galaxy Watch7.

## Privacy

- Battery records stay on the phone. They are never uploaded.
- The internet is used for two things only. The first is looking for a new version about once a day, on GitHub and, if needed, on the [download page at pgyer.com](https://www.pgyer.com/voltrise), which also opens in mainland China. Nothing about you or your battery is sent, and you can switch the daily check off.
- The second is the optional weather picture, which is off by default. It sends an approximate position (about 10 km) or a city name that you type to [Open-Meteo](https://open-meteo.com/). On Samsung phones the app can read the phone's own weather widget instead.
- The battery of Bluetooth devices is off until you turn it on, and needs the permission for nearby devices. It is read while the app is open, or every few minutes with the screen on if you use one of its widgets. Names and levels stay in memory. They are neither saved nor sent.
- Backup files are not encrypted. Keep them somewhere you trust.

## Requirements

- Android 14 or later.
- Developed and tested mainly on a Galaxy S25 Ultra, and also tried on an Honor tablet. Other devices should work, but some do not report current or charger type, and then those values are left out.
- [Shizuku](https://shizuku.rikka.app/) is optional and only adds a ranking of battery use by app.

## Build

You need JDK 21 and the Android SDK with API 37. Set `ANDROID_HOME`, then run:

```
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

The watch app is the module `watch`: `./gradlew :watch:assembleRelease`. Phone and watch app must be signed with the same key, or they cannot talk to each other.

The release APK in `app/build/outputs/apk/release` is unsigned, so sign it with your own key. A build signed with a different key cannot be installed over another copy of Voltrise.

## Translations

The Russian, Spanish and Arabic texts have not been checked by native speakers yet. Corrections are welcome as an issue or a pull request. The texts are in `app/src/main/res/values*/strings.xml`.

To add a language, translate `values/strings.xml` into a new folder, then add the language to `res/xml/languages.xml` and to `Language` in `Words.kt`.

## Credits

Weather data by [Open-Meteo](https://open-meteo.com/), CC BY 4.0. Its free service is for non-commercial use.

The link to the watch uses Google's Play services library for Wear OS, which is not open source.

## License

Voltrise is free software under the [GNU General Public License v3.0](LICENSE). If you share a changed version, you must share its source code under the same license.
