<div align="center">

<img src="glasslauncher/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="104" alt="Glass Launcher icon" />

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

The home screen shows your wallpaper, clock, and one row of favorite apps. Press Down for the complete app grid. Settings and customization stay out of sight until you need them. There are no ads, recommendations, accounts, or telemetry.

## Screenshots

<sub><i>Click an image to open it at full size.</i></sub>

<div align="center">
<table>
  <tr>
    <td align="center">
      <a href="docs/screenshots/home.png">
        <img src="docs/screenshots/home.png" alt="Glass Launcher home screen with the favorites shelf" width="460" loading="lazy" />
      </a><br/><sub><b>Home</b></sub>
    </td>
    <td align="center">
      <a href="docs/screenshots/app-grid.png">
        <img src="docs/screenshots/app-grid.png" alt="Glass Launcher app grid" width="460" loading="lazy" />
      </a><br/><sub><b>App grid</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/screenshots/app-options.png">
        <img src="docs/screenshots/app-options.png" alt="Glass Launcher app options menu for reordering and managing an app" width="460" loading="lazy" />
      </a><br/><sub><b>Reorder &amp; manage</b></sub>
    </td>
    <td align="center">
      <a href="docs/screenshots/settings-menu.png">
        <img src="docs/screenshots/settings-menu.png" alt="Glass Launcher settings menu" width="460" loading="lazy" />
      </a><br/><sub><b>Settings</b></sub>
    </td>
  </tr>
</table>
</div>

## What it does

- **Favorites and app grid:** Keep the apps you use most on the home screen and open the full grid with one press (or with the Home button), or switch to a single row that holds every app. Reorder or hide entries with the remote. The grid can also list apps by Recent or Most used (see [Recent and Most used](#recent-and-most-used)).
- **App customization:** Long-press an app to rename it, choose custom artwork, move it, hide it, open App info, or uninstall it.
- **Home screen controls:** Choose 5, 6 or 7 icons per row (the favorites bar keeps its width; icons grow at 5 and shrink at 7), icon roundness, a focus outline (off or a color), whether the favorites bar has its glass background, whether the home row wraps around, whether custom icons with transparency get a tile behind them, and whether the clock is small, large with the date, large, or off.
- **Wallpapers and slideshows:** Use a single wallpaper, rotate through an image folder and its subfolders, or show the system wallpaper, including live wallpapers set by another app. Configure idle mode to hide the launcher UI and leave the wallpaper and clock visible.
- **Control Center:** Settings opens on Control Center: glass tiles over your wallpaper for the network, Bluetooth devices, TV inputs and the TV's picture menu (on TVs that have them), a sleep timer and the screensaver, then **Glass settings** and **TV settings**, then Sleep and Accessibility buttons. The tiles show names only, plus one status word for the network, Bluetooth and the sleep timer. **Glass settings** opens one full-screen list of everything Glass owns (Wallpaper, Home screen, Apps, Remote, Default home, Backup & restore); **TV settings** opens Android's own settings. Sleep and the sleep timer need the [Home button service](#home-button-without-adb-google-tv).
- **Remote and TV controls:** Add supported HDMI and other TV inputs to the grid. Give any remote button an app or a Glass or TV action, and with the Home button service on, have it work in any app (see [Remote buttons](#remote-buttons)).
- **Pinned shortcuts:** Shortcuts made in other apps, such as Shortcut Maker, land on the home row when Glass Launcher is the default Home app. Remove them from the long-press menu.
- **Backup and restore:** Export the launcher layout, settings, and custom icons to a zip file, then restore them after reinstalling or moving to another device. Older .txt backups still restore.
- **Persistent Google TV Home:** An optional one-time local ADB setup makes Glass Launcher the Home app and includes a restore action for Google TV Home.

## Privacy and size

Normal launcher use makes no network requests. Glass Launcher has no analytics, advertising, account system, or background update service. Custom names, artwork, shortcuts, and settings stay on the device.

The APK includes the `INTERNET` permission only for the explicit Google TV Home setup. That flow connects to the TV's own ADB daemon at `127.0.0.1:5555` and runs a fixed set of setup or restore commands. Photo access is requested only when you choose a slideshow folder.

Recent and Most used read Android's Usage access, which you switch on (or the ADB setup does). Glass keeps those numbers in memory only to order its own lists; they are not saved or sent anywhere, and nothing is read while Custom and Favorites are chosen.

The UI uses the Android SDK directly, with programmatic layouts and custom recycling views. It has no runtime AndroidX dependency or native code. R8 minifies each release. The only direct production dependency is `dadb`, which is loaded for the local ADB setup and restore flow.

## Compatibility

Glass Launcher requires Android 8.0 (API 26) or newer. It is intended for:

- Android TV and Google TV devices
- Fire TV Stick and Fire TV Cube
- Mi Box, Mi Stick, and other Android TV boxes

TV input tiles depend on the device exposing inputs through Android's TV Input Framework. Pinned shortcuts only work while Glass Launcher is the default Home app, because Android sends them to that app alone. The built-in persistent Home setup is for Google TV devices with local ADB available on port 5555. Other devices use their system launcher-selection flow.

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

The setup selects Glass Launcher as the system Home app and disables the Google TV launcher packages. The change survives normal restarts.

Disabling Google TV Home also removes its quick-settings sidebar. Before uninstalling Glass Launcher, use **Restore Google TV Home** from the same screen. If Glass Launcher has already been removed, reconnect with ADB and run:

```shell
adb shell pm enable --user 0 com.google.android.apps.tv.launcherx
adb shell pm enable --user 0 com.google.android.tungsten.setupwraith
```

## Home button without ADB (Google TV)

If you would rather not use the ADB setup, Glass Launcher can open from the
remote's Home key through an optional accessibility service.

1. Open **Glass settings → Default home → Home button** in Glass Launcher.
2. Read the consent screen and choose **Continue**.
3. On the accessibility screen, switch on **Glass Launcher – Home button**.

Now a short Home press opens Glass. The service reads only the Home key,
which launcher is in the foreground, the arrow, OK and Back keys while the
hold-Home bar is open, the remote buttons you gave new jobs (in any app only if
you set them to work there), and the button you press on **Add a button**. It
never reads screen content or your activity in other apps, and you can turn it
off any time on the same accessibility screen.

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

Sideloaded builds on Android 13+ may show the accessibility toggle greyed out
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
bar. Set **Hold Home** on the Remote page to **Android recents** to turn it
off; long-press Home then opens Recents, and with the ADB setup the service
stops seeing keys at all, unless you gave remote buttons new jobs.

### Remote buttons

**Glass settings → Remote**, under **Your buttons**, gives any button on your
remote a new job. Choose **Add a button**, press the button, then pick what it
does:

- **Not changed**: the button does its usual thing (this removes it from the
  list).
- **Do nothing**: Glass takes the press and ignores it.
- **Glass**: Glass home, All apps (not in Single row), Control Center (the
  corner panel; a second press closes it) or Quick bar (the hold-Home bar,
  needs the Home button service). A button set to Control Center before this
  version opens the Quick bar, as it did then.
- **TV**: Inputs (on TVs with inputs) or Sleep (Android 9+, needs the Home
  button service).
- **Apps**: open any app.

The arrows, OK, Back, Home, volume, mute, power and the mic or search button
keep their jobs, and Add a button ignores them. On TCL TVs, TCL's own buttons
(Netflix, Prime Video, YouTube, TCL Channel, 123 and others) show by name;
other buttons Android has no name for show by number, such as "Button 4062".

Normally a button does its new job only on Glass's own screens, Settings
included, so you can try it as soon as you add it. Turn on
**Works in any app** under your buttons, and with the Home button
service on, it does it from any app. Buttons you didn't add still reach the
app you are in. Works in any app is off by default and isn't part of a
settings backup, like the other Home button settings; the buttons themselves
are.

Some TVs handle certain buttons themselves before Glass's screen sees them
(TCL's app buttons, for example). With the Home button service on, Glass still
catches them while it is in front; without the service, those buttons keep
their TV's job.

## Recent and Most used

Two settings can order apps by how you use them:

- **Sort all apps** (Glass settings → Apps): Custom (your order, the
  default), Recent (last opened first) or Most used (most time in the last 30
  days). The top row of the grid always shows your favorites as they are, and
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
before this version, running **Set up as Home** again adds it);
otherwise press OK on either setting to open the Usage access screen and
switch on Glass Launcher. Until then, the grid keeps your order and the bar shows favorites.

## License

Glass Launcher is available under the **PolyForm Noncommercial License 1.0.0** for personal and non-commercial use. See [LICENSE](./LICENSE) and [NOTICE.md](./NOTICE.md).
