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

---

## Setup & How to Grant Permissions (EN)

Because Android 13–16 restricts sideloaded APKs and isolates hardware stats, follow these steps once after installation:

### 1. Install Perf X & Shizuku
1. Download the signed `app-release.apk` from **Releases** and install it.
2. Install **Shizuku** (required without root for `FPS`, `CPU`, `GPU`, and `SOCD` fallback; `TEMP`, `RAM`, `PING`, and direct-readable `SOCD` work even without Shizuku).
   - Enable **Developer options** → **Wireless debugging** → pair & start Shizuku (or start it via PC ADB).
   - *Tip:* Newer Shizuku versions / forks (e.g., Shizuku+) support automatic start on trusted Wi-Fi after reboot. Without root, standard Shizuku stops on reboot and needs to be started again.
3. Open **Perf X** → in **PERMISSIONS**, tap **Request** next to **Shizuku** → choose **Allow all the time**.

### 2. Grant "Display over other apps"
1. In **Perf X**, tap **Grant** next to **Display over other apps**.
2. Find **Perf X** in the list and toggle it **On**.

### 3. Enable Accessibility (Recommended for 0%-polling auto-launch)
> **Important (Android 13–16 "Restricted setting" fix):**  
> When you install an APK outside Google Play, Android blocks Accessibility by default.
1. In **Perf X**, tap **Enable** next to **Accessibility (auto-start)** → **Installed apps** → tap **Perf X**.
2. If Android shows a **"Restricted setting"** popup:
   - Press OK/Back, then open **Phone Settings → Apps → Perf X** *(or long-press the Perf X icon → `ⓘ`)*.
   - Tap the **three dots (`⋮`)** in the top-right corner → **Allow restricted settings** → confirm with your PIN/fingerprint.  
     *(Note: On One UI / Android 14+, the `⋮` menu often only appears AFTER you try opening Perf X in Accessibility once!)*
3. Return to **Settings → Accessibility → Installed apps → Perf X**, turn it **On**, and tap **Allow**.

*(Optional fallback: If you prefer not to use Accessibility, tap **Grant** next to **App detection (fallback)** and enable Usage Access instead — it also uses the Restricted Settings unlock above if blocked.)*

### 4. Prevent One UI from killing the overlay in heavy games
1. Go to **Phone Settings → Apps → Perf X → Battery**.
2. Select **Unrestricted**.

### 5. Hide the persistent service notification (Optional)
Android requires foreground services to stay visible as a notification, though Perf X itself sends no alerts or status popups:
- Go to **Phone Settings → Apps → Perf X → Notifications** and switch **Allow notifications** to **Off** (or disable the `Background service` category).

### 6. Start using Perf X
- **Auto-launch in games:** Scroll down to **AUTO-LAUNCH APPS**, search for your games, and toggle them **On**. Each app remembers its own widget position and layout!
- **Pin / Unpin while gaming:** Pull down the Quick Settings panel → tap the pencil icon (Edit) → add the **Perf X: Pin** tile. When pinned, **100% of touches pass straight through** the widget into your game.
- **Gestures (when unpinned):**
  - **1 tap:** collapse into a slim indicator bar / expand back.
  - **Hold & drag:** move anywhere on screen (including over the status bar & camera cutout).
  - **2 taps:** open quick overlay menu (toggle metrics, opacity, background color, layout, Narrow mode, pin).
- **Shortcuts & Samsung Modes & Routines:** Long-press the Perf X icon on your home screen for **Enable / Disable / Toggle**, or trigger actions `com.perfx.monitor.ACTION_ENABLE`, `ACTION_DISABLE`, `ACTION_TOGGLE`.

---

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

---

## Building

Open in Android Studio (AGP 9.4+, Kotlin built-in, Kotlin DSL), sync Gradle, and build a **release** APK (`app/src/main/keepRules/rules.keep` keeps Shizuku/AIDL classes intact under full R8 optimization).

---

## Описание и подробная инструкция по запуску (RU)

Лёгкий open-source оверлей мониторинга производительности в стиле **Perf Z** (One UI 4.1), адаптированный для новых **One UI / Android** (проверен на Galaxy S23 Ultra, Snapdragon, One UI 8.5 / Android 16).

- 7 метрик (`FPS`, `CPU`, `GPU`, `TEMP`, `SOCD`, `RAM`, `PING`), 3 макета (вертикальный, горизонтальный, квадрат), `Narrow mode` (`T1`/`T2`/`RTT` без единиц измерения).
- Умный пинг с автоопределением VPN (`Авто`: `TCP` без VPN / `HTTP 204` Keep-Alive с VPN).
- Закрепление сквозь клики (`FLAG_NOT_TOUCHABLE`) + плитка в шторке быстрых настроек One UI.
- Автозапуск по играм через `AccessibilityService` (без опроса в фоне, не прячется от стрелки One Hand Operation+, плашек Google Play Games и строки состояния, остаётся под шторкой уведомлений).
- 3 команды/ярлыка (`Включить` / `Выключить` / `Переключить`), совместимые с «Режимами и сценариями» Samsung.
- Прямое чтение `SOCD` (как в AIDA64) с резервом через Shizuku.
- Раздельная прозрачность фона и элементов, выбор любого цвета, масштаб `10%–300%`, интервалы опроса `0.01–7200 сек`.

### Пошаговая настройка (первый запуск)

Из-за ограничений безопасности Android 13–16 стороннему APK нужно выдать права в правильном порядке — сделай это один раз:

1. **Установи APK и Shizuku:**
   - Скачай `app-release.apk` из раздела **Releases** и установи.
   - Установи и запусти **Shizuku** (через *Параметры разработчика → Отладка по Wi-Fi* или с ПК; без Shizuku не работают `FPS`, `CPU`, `GPU` и резерв `SOCD`, а `TEMP`, `RAM`, `PING` и открытый `SOCD` работают всегда).
   - *Совет:* свежие форки вроде Shizuku+ умеют сами стартовать при подключении к доверенному Wi-Fi после перезагрузки телефона. Без Root обычный Shizuku после перезагрузки нужно запускать заново.
   - В **Perf X** нажми **Запросить** напротив **Shizuku** → выбери **Разрешить всегда**.

2. **Поверх других окон:**
   - В **Perf X** нажми **Выдать** напротив **Поверх других окон** → найди **Perf X** и включи тумблер.

3. **Спец. возможности (автозапуск в играх без нагрузки на фон):**
   > **Важно (если Android пишет «Ограниченная настройка» / «Настройка запрещена»):**  
   > Это стандартная защита Android 13–16 для приложений, установленных не из Google Play.
   - Нажми в **Perf X** кнопку **Включить** напротив **Спец. возможности (авто)** → **Установленные приложения** → нажми на **Perf X**.
   - Если тумблер не включается и вылезает предупреждение об ограниченной настройке:
     1. Нажми «Ок» и открой **Настройки телефона → Приложения → Perf X** *(либо зажми иконку Perf X и нажми `ⓘ`)*.
     2. В правом верхнем углу нажми **три точки (`⋮`)** → **Разрешить ограниченные настройки** → подтверди паролем/отпечатком.  
        *(Пункт `⋮` на One UI / Android 14+ появляется именно ПОСЛЕ того, как ты хотя бы раз попробовал открыть Perf X в «Спец. возможностях»!)*
     3. Вернись в **Спец. возможности → Установленные приложения → Perf X**, включи тумблер и нажми **Разрешить**.
   - *(Резервный пункт «Определение игр (резерв)» можно не трогать, если включены «Спец. возможности».)*

4. **Чтобы One UI не выгружал виджет в тяжёлых играх:**
   - Открой **Настройки → Приложения → Perf X → Батарея** → выбери **Без ограничений** (*Не ограничено*).

5. **Убрать постоянное системное уведомление сервиса (по желанию):**
   - Само приложение не шлёт никаких пушей, но Android требует уведомление для фонового сервиса. Открой **Настройки → Приложения → Perf X → Уведомления** и выключи уведомления для Perf X.

6. **Как пользоваться:**
   - Внизу **Perf X** в разделе **ПРИЛОЖЕНИЯ ДЛЯ АВТОЗАПУСКА** отметь нужные игры (для каждой отдельно запоминаются позиция и компоновка).
   - Добавь плитку **«Perf X: Закреп.»** в шторку быстрых настроек One UI — так удобно закреплять/откреплять виджет прямо во время игры (в закреплённом виде 100% нажатий проходят сквозь него).
   - **Жесты (когда откреплён):** 1 тап — свернуть/развернуть, зажать и тянуть — переместить (можно ставить прямо под вырез камеры), 2 тапа — быстрое меню.
   - **Ярлыки и сценарии Samsung:** зажми иконку **Perf X** на рабочем столе для быстрого **Вкл / Выкл / Перекл.**, либо используй действия `com.perfx.monitor.ACTION_ENABLE` / `ACTION_DISABLE` / `ACTION_TOGGLE` в «Режимах и сценариях».

---

P.s. Никогда не читал ридми и начинать не планирую. Писал гидроген, все претензии к нему.

---
## Credits

- Author & Maintainer: Gemini Helium
- Co-Founder: Gemini 4 Hydrogen
- Hype Team: Gemini 3.8 Flash
- The horse: Ryzen3100
- Vibe-focused DJ: Galaxy Buds67 Pro Ultra ещкере
- Best phone ever: Galaxy S23 Ultra
- Built with [kosukovarseniy-hash](https://github.com/kosukovarseniy-hash)
