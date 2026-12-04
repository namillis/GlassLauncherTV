<div align="center">

<img src="docs/icon.png" width="104" alt="Glass Launcher icon" />

# Glass Launcher

**A small, local-first home screen for Android TV, Google TV, and Fire TV.**

[![Latest release](https://img.shields.io/gitea/v/release/namillis/GlassLauncherTV?gitea_url=https%3A%2F%2Fgit.namillis.me&style=for-the-badge&color=22c55e&label=latest)](https://git.namillis.me/namillis/GlassLauncherTV/releases/latest)
[![Download APK](https://img.shields.io/badge/Download-APK-09090b?style=for-the-badge&logo=android&logoColor=22c55e)](https://git.namillis.me/namillis/GlassLauncherTV/releases/download/latest/GlassLauncher.apk)
[![Downloader code 5226436](https://img.shields.io/badge/Downloader-5226436-FF6B2C?style=for-the-badge&logo=amazonfiretv&logoColor=white)](http://aftv.news/5226436)
[![Website](https://img.shields.io/badge/Website-glass.namillis.me-6ee7da?style=for-the-badge)](https://glass.namillis.me)
[![License](https://img.shields.io/badge/License-PolyForm%20NC%201.0-8b5cf6?style=for-the-badge)](./LICENSE)

</div>

## Why Glass Launcher

Stock TV home screens mix app launching with content feeds and storefronts. Glass Launcher focuses on one job: press Home, choose an app, and get out of the way.

The home screen shows your wallpaper, the clock, and one row of favorite apps on a see-through glass panel tinted by the wallpaper. Press Down for All apps. Settings stay out of sight in Control Center, behind the gear next to the clock, until you need them. There are no ads, recommendations, accounts, or telemetry.

## Screenshots

<sub><i>Click an image to open it at full size.</i></sub>

<div align="center">
<table>
  <tr>
    <td align="center">
      <a href="docs/screenshots/home.jpg">
        <img src="docs/screenshots/home.jpg" alt="Glass Launcher home screen: the favorites row on glass over a mountain valley wallpaper" width="460" loading="lazy" />
      </a><br/><sub><b>Home</b></sub>
    </td>
    <td align="center">
      <a href="docs/screenshots/all-apps.jpg">
        <img src="docs/screenshots/all-apps.jpg" alt="All apps: the favorites row above a grid of every app" width="460" loading="lazy" />
      </a><br/><sub><b>All apps</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/screenshots/control-center.jpg">
        <img src="docs/screenshots/control-center.jpg" alt="Control Center: tiles for Ethernet, Bluetooth, Sleep timer and Screensaver, then Glass settings, TV settings, Sleep and Accessibility" width="460" loading="lazy" />
      </a><br/><sub><b>Control Center</b></sub>
    </td>
    <td align="center">
      <a href="docs/screenshots/quick-bar.jpg">
        <img src="docs/screenshots/quick-bar.jpg" alt="The Quick bar over Big Buck Bunny playing in VLC: seven recent apps, then Home, Bluetooth, Sleep and Control Center buttons" width="460" loading="lazy" />
      </a><br/><sub><b>Quick bar (hold Home in any app)</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/screenshots/app-menu.jpg">
        <img src="docs/screenshots/app-menu.jpg" alt="The Hold OK menu on VLC: Hide, Change icon, Rename, App info, Uninstall and Move" width="460" loading="lazy" />
      </a><br/><sub><b>Hold OK on an app</b></sub>
    </td>
    <td align="center">
      <a href="docs/screenshots/remote.jpg">
        <img src="docs/screenshots/remote.jpg" alt="Glass settings, Remote page: Home button options and four remote buttons with new jobs" width="460" loading="lazy" />
      </a><br/><sub><b>Remote buttons</b></sub>
    </td>
  </tr>
</table>
</div>

<sub><i>Shown on the Android TV emulator with YouTube, the Play Store and 16 open-source TV apps. Big Buck Bunny © Blender Foundation, <a href="https://peach.blender.org">peach.blender.org</a>, CC BY 3.0.</i></sub>

## What it does

- **Favorites and All apps:** Keep the apps you use most on the home screen and open All apps with one press (or by pressing Home on the home screen), or switch to a single row that holds every app. Reorder or hide entries with the remote. All apps can also list apps by Recent or Most used (see [Recent and Most used](#recent-and-most-used)).
- **App customization:** Hold OK on an app to rename it, choose custom artwork, move it, hide it, open App info, or uninstall it.
- **Home screen controls:** Choose the layout (row and grid, or a single row), 5, 6 or 7 icons per row, icon roundness, focus outline, favorites bar, wrap around, custom icon background and clock style. The favorites bar keeps its width, so icons grow at 5 and shrink at 7.
- **Wallpapers and slideshows:** Use a single wallpaper, rotate through an image folder and its subfolders, or show the system wallpaper, including live wallpapers set by another app. **Hide apps when idle** leaves just the wallpaper and clock after a while.
- **Control Center:** the gear next to the clock opens tiles for the network, Bluetooth, TV inputs, picture, sleep timer and screensaver, plus Glass settings and TV settings. The Bluetooth page connects and disconnects your audio devices, and pairs new ones on Android 12 and newer. Sleep and the sleep timer need the optional [Home button service](#home-button-without-adb-google-tv).
- **Home button service and Quick bar:** On Google TV, an optional accessibility service, called Home button in the app, opens Glass from the remote's Home button without ADB. With it on, holding Home in any app shows the [Quick bar](#quick-bar-hold-home) with your recent apps while the app keeps playing.
- **Remote and TV controls:** HDMI and other TV inputs appear in All apps, and Control Center's Inputs page switches between them. Give any remote button a new job: an app, a Glass screen (Glass home, All apps, Control Center or the Quick bar) or a TV action (Inputs or Sleep). With the Home button service on, your buttons can work in any app (see [Remote buttons](#remote-buttons)).
- **Pinned shortcuts:** Shortcuts made in other apps, such as Shortcut Maker, land on the home row when Glass Launcher is the default Home app. Remove them by holding OK on them.
- **Backup and restore:** Export the launcher layout, settings, and custom icons to a zip file, then restore them after reinstalling or moving to another device. Older .txt backups still restore.
- **Replace Google TV Home:** An optional one-time local ADB setup makes Glass Launcher the Home app for good and includes a restore action for Google TV Home.

## Privacy and size

Normal launcher use makes no network requests. Glass Launcher has no analytics, advertising, account system, or background update service. Custom names, artwork, shortcuts, and settings stay on the device.

The APK includes the `INTERNET` permission only for the explicit Google TV Home setup. That flow connects to the TV's own ADB daemon at `127.0.0.1:5555` and runs a fixed set of setup or restore commands. Photo access is requested only when you choose a slideshow folder. Bluetooth access is used only to list, connect and pair your devices on the Bluetooth page.

Recent and Most used read Android's Usage access, which you switch on (or the ADB setup does). Glass keeps those numbers in memory only to order its own lists; they are not saved or sent anywhere, and nothing is read while **Sort all apps** is Custom and **Quick bar apps** is Favorites.

The release APK is under 700 KB. The UI uses the Android SDK directly, with programmatic layouts and custom recycling views. It has no runtime AndroidX dependency or native code. R8 minifies each release. The bundled Inter font is cut down to Latin, Greek and Cyrillic. The only direct production dependency is `dadb`, which is loaded for the local ADB setup and restore flow.

## Compatibility

Glass Launcher requires Android 8.0 (API 26) or newer. It is intended for:

- Android TV and Google TV devices
- Fire TV Stick and Fire TV Cube
- Mi Box, Mi Stick, and other Android TV boxes

TV inputs depend on the device exposing them through Android's TV Input Framework. The Home button service, and the Quick bar, Sleep and Works in any app that need it, are made and tested for Google TV. Pinned shortcuts only work while Glass Launcher is the default Home app, because Android sends them to that app alone. The built-in persistent Home setup is for Google TV devices with local ADB available on port 5555. Other devices use their system launcher-selection flow.

## Install

Glass Launcher is sideload-only. It is not published on the Google Play Store or Amazon Appstore.

### Downloader

Install the **Downloader** app by AFTVnews and enter code **5226436**. The code points to the latest Glass Launcher release.

### Direct APK

1. Download [`GlassLauncher.apk`](https://git.namillis.me/namillis/GlassLauncherTV/releases/download/latest/GlassLauncher.apk) from the latest release.
2. Move it to the TV with a USB drive, network share, or file-transfer app.
3. Allow installation from unknown sources when Android asks.
4. Open the APK and install it.

## Use Glass Launcher as Home on Google TV

After Network debugging is enabled, Glass Launcher configures the TV without a second device:

1. Enable **Developer options**, then enable **Network debugging**.
2. Open **Glass settings → Default home** in Glass Launcher.
3. Select **Set up as Home**.
4. Accept Android's one-time debugging authorization prompt.

The setup selects Glass Launcher as the system Home app and disables the Google TV launcher packages. It also turns on Usage access (for [Recent and Most used](#recent-and-most-used)) and, on TCL TVs, allows Auto Launch. The change stays after a restart.

Disabling Google TV Home also removes its quick-settings sidebar. Before uninstalling Glass Launcher, use **Restore Google TV Home** from the same screen. If Glass Launcher has already been removed, reconnect with ADB and run:

```shell
adb shell pm enable --user 0 com.google.android.apps.tv.launcherx
adb shell pm enable --user 0 com.google.android.tungsten.setupwraith
```

## Home button without ADB (Google TV)

If you would rather not use the ADB setup, Glass Launcher can open from the
remote's Home button through an optional accessibility service.

1. Open **Glass settings → Default home → Home button** in Glass Launcher.
2. Read the consent screen and choose **Continue**.
3. On the accessibility screen, switch on **Glass Launcher – Home button**.

Now a short Home press opens Glass. The service reads only:

- the Home button, and which launcher is in the foreground
- the arrow, OK and Back keys while the Quick bar is open
- the remote buttons you gave new jobs (in any app only if you set them to
  work there)
- the button you press on **Add a button**

It never reads screen content or your activity in other apps, and you can
turn it off any time on the same accessibility screen.

Trade-offs compared with the ADB setup:

- Google TV Home keeps running in the background, so there is no memory saving.
- Glass is not the system default Home, so the system wallpaper and pinned
  shortcuts do not apply, and Google TV may flash briefly on boot or wake.
- Some TVs turn accessibility services off after a reboot; re-enable it on the
  same screen if that happens.
- If Android stops the service while it is still switched on, the Home button
  page shows **Status: Stopped** and a **Restart Home button** row that opens
  the accessibility screen, where you turn it off and on again.
- On TCL TVs, TCL Guard's **Auto Launch Permission** has to allow Glass, or
  the service stops after every Glass update and whenever the TV closes Glass
  to free memory. The Home button page then shows a **TCL Auto Launch** row
  that explains the steps and opens TCL's page: set **Auto manager** to
  **Closed**, then allow Glass Launcher. The ADB setup allows it for you.

Sideloaded builds on Android 13+ may show the accessibility toggle grayed out
until you allow restricted settings for Glass Launcher (**Apps → Glass Launcher
→ ⋮ → Allow restricted settings**).

### Quick bar (hold Home)

With the service on, holding Home for half a second in any app shows the
Quick bar along the bottom of the screen: up to seven apps, then Home, Inputs
(on TVs with inputs), Bluetooth, Sleep (Android 9+) and Control Center. The
apps are your most recent ones by default; **Quick bar apps** on the Remote
page switches them to your home-row favorites or Most used.
The app keeps playing behind it. Left and Right move, OK opens, and Back or
Home closes it; volume and play/pause still reach the app. It closes by itself
after 15 seconds without a key press.

It works with the ADB setup too: there the service is only needed for this
bar. Set **Hold Home** on the Remote page to **Android recents** to turn the
bar off; holding Home then opens Android's recent apps. If you use the ADB
setup and have given no remote buttons new jobs, the service then reads no
keys at all.

### Remote buttons

**Glass settings → Remote**, under **Your buttons**, gives any button on your
remote a new job. Choose **Add a button**, press the button, then pick what it
does:

- **Not changed**: the button does its usual thing (this removes it from the
  list).
- **Do nothing**: Glass takes the press and ignores it.
- **Glass**: Glass home, All apps (not in the single-row layout), Control
  Center (the corner panel; a second press closes it) or Quick bar (needs the
  Home button service).
- **TV**: Inputs (on TVs with inputs) or Sleep (Android 9+, needs the Home
  button service).
- **Apps**: open any app.

The arrows, OK, Back, Home, volume, mute, power and the mic or search button
keep their jobs, and Add a button ignores them. On TCL TVs, TCL's own buttons
(Netflix, Prime Video, YouTube, TCL Channel, 123 and others) show by name;
other buttons Android has no name for show by number, such as "Button 285".

Normally a button does its new job only on Glass's own screens, Glass settings
included, so you can try it as soon as you add it. Turn on **Works in any
app** under your buttons (it needs the Home button service), and your buttons
do their new jobs in every app. Buttons you didn't add still reach the app you
are in. Works in any app is off by default. A settings backup keeps your
buttons, Works in any app, Hold Home and Quick bar apps, but not whether the
Home button service is on, which is an Android setting.

Some TVs handle certain buttons themselves before Glass's screen sees them
(TCL's app buttons, for example). With the Home button service on, Glass still
catches them while it is in front; without it, those buttons keep
their TV's job.

## Recent and Most used

Two settings can order apps by how you use them:

- **Sort all apps** (Glass settings → Apps): Custom (your order, the
  default), Recent (last opened first) or Most used (most time in the last 30
  days). The top row of All apps always shows your favorites as they are, and
  apps with no recent use (TV inputs and pinned shortcuts included) follow in
  your order. Move is off while Recent or Most used is chosen, so your custom
  order is never overwritten; switching back to Custom shows it unchanged.
  In single-row mode there are no separate favorites, so the whole row is
  sorted. The row never reorders while you move along it: it takes new usage
  when you come back to Glass, before your first key press, and an app opened
  from the row is already at the front under Recent when you return. Focus
  comes back to the app you left.
- **Quick bar apps** (Glass settings → Remote): Recent
  (the default), Favorites or Most used.

Both need Android's Usage access. The ADB setup turns it on (if you ran it
before 2.0, run **Set up as Home** again to add it);
otherwise press OK on either setting to open the Usage access screen and
switch on Glass Launcher. Until then, All apps keeps your order and the Quick bar shows favorites.

## License

Glass Launcher is available under the **PolyForm Noncommercial License 1.0.0** for personal and non-commercial use. See [LICENSE](./LICENSE) and [NOTICE.md](./NOTICE.md).
