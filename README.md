# Perf X

Lightweight open-source floating performance monitor inspired by Samsung's **Perf Z** (One UI 4.1), rebuilt for modern **One UI / Android** devices (tested on Galaxy S23 Ultra, Snapdragon, One UI 8.5 / Android 16).

**Languages:** English & Русский (auto-selected by system locale).

---

## Features

- **7 metrics with color-coded bars:** `FPS`, `CPU`, `GPU` (Adreno `kgsl`), `TEMP` (battery), `SOCD` (thermal zone, direct read with Shizuku fallback), `RAM`, and `PING` (TCP / HTTP 204).
- **VPN-aware Ping:** `Auto` mode uses lightweight TCP normally and automatically switches to persistent Keep-Alive HTTP `204` when a VPN (`TRANSPORT_VPN`) is active.
- **3 layouts:** Vertical, Horizontal, and Square (2-column grid), saved **per app**.
- **Narrow mode:** Compact labels (`T1`, `T2`, `RTT`) and unitless values.
- **Click-through Pin mode:** Passes 100% of touches straight to your game (`FLAG_NOT_TOUCHABLE`), toggleable from the app, quick menu, or Quick Settings tile.
- **Gestures (unpinned):** 1 tap to collapse/expand (3× wide invisible hitbox on the slim bar), hold & drag within exact physical screen edges (including camera cutout), 2 taps for quick settings overlay.
- **Zero-polling auto-launch:** Uses `AccessibilityService` filtering real `Activity` transitions (ignores gestures like One Hand Operation+, Google Play Games banners, status bar & notification shade) with `UsageStats` fallback.
- **3 control shortcuts / intents:** `ACTION_ENABLE`, `ACTION_DISABLE`, `ACTION_TOGGLE` (compatible with Samsung Modes & Routines).
- **Customizable look:** Separate background and content opacity, full RGB/HEX color picker, optional border, `10%–300%` scale, custom metric order (Drag & Drop), custom polling intervals (`0.01 – 7200 s`).
- **Low overhead:** Classic Android Views, `Canvas`-drawn bars, persistent Shizuku `UserService` with `IBinder.dump()`, `Os.pread()`, byte-level `SurfaceFlinger --timestats` parsing, and dynamic listener lifecycle.

## Color Thresholds

| Metric | Scale | Green | Blue | Yellow | Red |
| :--- | :--- | :---: | :---: | :---: | :---: |
| **FPS** | 0 – 60 / 120 Hz | — | `≥ 30` | — | `< 30` |
| **CPU** | 0 – 100% | `0–35%` | `36–75%` | `76–90%` | `91–100%` |
| **GPU** | 0 – 100% | `0–30%` | `31–80%` | `81–95%` | `96–100%` |
| **TEMP** (battery) | 10 – 45 °C | — | `≤ 36 °C` | `37–39 °C` | `≥ 40 °C` |
| **SOCD** (`T2`) | 0 – 80 °C | — | `0–58 °C` | `59–74 °C` | `≥ 75 °C` |
| **RAM** | 0 – 100% | `0–40%` | `41–75%` | `76–90%` | `91–100%` |
| **PING** (`RTT`) | 0 – 200 ms | `0–50 ms` | `51–130 ms` | `131–199 ms` | `≥ 200 ms` / `--` |

## Requirements & Setup

1. **Android 9.0+ (API 28+)** — tested on Android 16 / One UI 8.5.
2. **Shizuku** (no root) — required for `FPS`, `CPU`, `GPU`, and `SOCD` fallback. (`TEMP`, `RAM`, `PING`, and direct-readable `SOCD` work without Shizuku.)
3. Grant **Display over other apps** and enable **Accessibility → Installed apps → Perf X** (for sideloaded APKs on Android 14+, you may need to allow restricted settings in App info first).
4. Optional: add the **Perf X: Pin** Quick Settings tile and mute Perf X's silent foreground service notification in One UI settings.

## Building

Open in Android Studio (AGP 9.4+, Kotlin built-in, Kotlin DSL), sync Gradle, and build a **release** APK (`app/src/main/keepRules/rules.keep` keeps Shizuku/AIDL classes intact under full R8 optimization).

> **Note:** Do not commit your `.jks` / `.keystore` signing keys or `local.properties`.

---

## Описание (RU)

Лёгкий open-source оверлей мониторинга производительности в стиле **Perf Z** (One UI 4.1), адаптированный для новых **One UI / Android** (проверен на Galaxy S23 Ultra, Snapdragon, One UI 8.5 / Android 16).

- 7 метрик (`FPS`, `CPU`, `GPU`, `TEMP`, `SOCD`, `RAM`, `PING`), 3 макета (вертикальный, горизонтальный, квадрат), `Narrow mode` (`T1`/`T2`/`RTT` без единиц измерения).
- Умный пинг с автоопределением VPN (`Авто`: `TCP` без VPN / `HTTP 204` Keep-Alive с VPN).
- Закрепление сквозь клики (`FLAG_NOT_TOUCHABLE`) + плитка в шторке быстрых настроек One UI.
- Автозапуск по играм через `AccessibilityService` (без опроса в фоне, не прячется от стрелки One Hand Operation+, плашек Google Play Games и строки состояния, остаётся под шторкой уведомлений).
- 3 команды/ярлыка (`Включить` / `Выключить` / `Переключить`), совместимые с «Режимами и сценариями» Samsung.
- Прямое чтение `SOCD` (как в AIDA64) с резервом через Shizuku.
- Раздельная прозрачность фона и элементов, выбор любого цвета, масштаб `10%–300%`, интервалы опроса `0.01–7200 сек`.

## Credits

- Author & Maintainer: Gemini Helium
- Co-Founder: Gemini 4 Hydrogen
- Hype Team: Gemini 3.8 Flash
- The horse: Ryzen3100
- Vibe-focused DJ: Galaxy Buds67 Pro Ultra ещкере
- Best phone ever: Galaxy S23 Ultra 
- Built with [kosukovarseniy-hash](https://github.com/kosukovarseniy-hash)
