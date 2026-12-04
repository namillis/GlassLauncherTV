# Changelog

All notable changes to Glass Launcher land here.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and the project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- **Home button on Google TV, without ADB.** An optional accessibility
  service catches the remote's Home key and opens Glass, so Google TV users
  can switch launchers without the one-time ADB setup. Turn it on under
  **Glass settings → Default home → Home button**; a consent screen
  explains it first, and it reads only the Home key, which launcher is in
  front, and the hold-Home bar's keys while it is open, never screen content.
  It doesn't take over Home when Glass is already the default Home, so it
  never fights the ADB setup; with hold-Home off it then leaves key filtering
  off, so other apps' keys and volume holds are untouched.
  Holding the volume key keeps working: a volume press pauses key filtering
  for a few seconds so the hold repeats, and a Home press during that pause
  still comes back to Glass. The decision logic is a pure, unit-tested class
  (`HomeOverridePlan`), the same pattern as the ADB setup.
- **Quick bar (hold Home).** With the Home button service on, holding
  Home in any app shows a bar along the bottom with your home-row favorites
  and Home, Inputs, Bluetooth, Sleep and Control Center buttons, over the
  app, which keeps playing. It works with the ADB setup too. **Remote → Hold
  Home** picks Quick bar or Android recents. Its app cards
  are there even when Glass's home screen isn't running, such as right after
  an update: the service then reads the app list Glass saved.
- **Button shortcuts in any app.** A new **Works in any app** row on the
  Button shortcuts page (off by default) lets assigned color, menu and subtitle
  buttons open their app from any app, through the Home button service.
  Unassigned buttons still reach the app in front, and on Glass's own screen
  the shortcuts work as before. The consent screen and service description
  now say the service reads the assigned buttons when this is on.
- **Remote buttons.** Button shortcuts is now **Your buttons** on the
  **Remote** page, and it takes
  any button on the remote, not just the color, menu and subtitle buttons:
  **Add a button**, press it, then choose Not changed, Do nothing, Glass home,
  All apps, Control Center, Quick bar, Inputs, Sleep or an app. The arrows, OK, Back,
  Home, volume, mute, power, search and the mic keep their jobs. TCL's own
  buttons show by name on TCL TVs. With the Home button service on, Glass also
  catches buttons the TV handles itself (such as TCL's app buttons) while
  Glass is in front. Buttons now work in Settings too, so a new one can be
  tried right away. Existing button shortcuts carry over.
- **Sleep timer.** A Control Center tile puts the TV to sleep after 15, 30
  or 45 minutes, 1, 1.5 or 2 hours, and shows the minutes left while it
  runs. It runs in the Home button service, so it keeps counting while
  other apps play, and it stops if the TV goes to sleep first. Without the
  service the tile is faded and opens the Home button page.
- **Screensaver and Picture in Control Center.** Screensaver starts the
  TV's screensaver (Ambient mode on Google TV). Picture opens the TV's own
  picture menu, and shows only on TVs that have one, such as TCL's.
- **Sleep in Control Center.** A Sleep button puts the TV to sleep through
  the Home button service; without it the button is faded and opens the
  Home button page.
- **Recent and Most used.** The hold-Home bar now shows your most recent
  apps by default, with Favorites and Most used (the last 30 days) as
  options under **Quick bar apps**. **Sort all apps** on the Apps page lists
  the app grid by Recent or Most used under the favorites row, and Custom
  (the default) shows your own order, which a usage sort never changes. Move
  is off while a usage sort is on. Both read Android's Usage access, which
  the ADB setup now turns on; otherwise OK on either setting opens the
  system screen. The numbers stay in memory on the TV.
- **Sort all apps in single-row mode.** The setting is no longer grayed out
  with a single row: Recent and Most used sort the whole row, which has no
  separate favorites. The row only reorders when you come back to Glass,
  before your first key press, or when you change the setting, and focus
  stays on the same app. Move is off while the row is sorted, as in the grid.
  Renaming an app in a sorted grid or row now puts focus back on that app.
- **Inter font.** The whole launcher uses Inter (Light, Regular, Medium and
  SemiBold), the closest free match to tvOS's type. It is bundled under the
  SIL Open Font License 1.1 (`Inter-LICENSE.txt`).
- **Glow under the selected app.** The selected app on the home row casts a
  soft glow in its own color, like tvOS.
- **Short messages at the top right.** The launcher's messages now appear
  as a small glass bubble under the clock instead of Android's toast at the
  bottom, with a green dot, or a red one when something failed. Longer
  ones wrap, and TalkBack reads each one. Outside the launcher they still
  use Android's toast.

### Changed

- **tvOS Liquid Glass look.** The app row, clock bubble, Control Center
  and long-press menu use glass measured against tvOS 27: the glass takes
  the wallpaper's color, its edge is one thin line brightest at the top,
  and its top edge picks up the picture's color. Text on glass stays white
  or gray and keeps at least 4.5:1 contrast on any wallpaper, including
  white. Android 12 and newer draw the same glass as Android 11.
- **App row at tvOS's size.** The home row is 1819 x 230 px with 250 x 150
  tiles, and it stretches slightly toward the first or last app when you
  select it.
- **5, 6 or 7 icons per row, each laid out on purpose.** The favorites bar
  keeps the same width at every count, and the icons, gaps and padding
  grow or shrink together: 300 x 180 icons at 5, tvOS's 250 x 150 at 6
  (unchanged), 212 x 127 at 7. The padding is the same on all four sides
  of the bar, a selected icon stays inside it, and All apps follows the
  same sizes. In the single-row layout the row keeps today's spacing at
  6 and scales it with the gap at 5 and 7. 4 per row is gone; a saved 4
  opens as 5.
- **Clock bubble with one gear.** The top-right bubble holds the time
  (without AM/PM, as on tvOS) and the settings gear. The Wi-Fi and
  Bluetooth buttons are gone; an amber network badge appears in the bubble
  when the TV has no connection. With the big clock on, the bubble holds
  only the gear, and the big clock also drops AM/PM and shows the full
  date ("Monday, November 23" in US English) in white under the time.
- **Your clock choice moves to the bubble once.** If you used the big
  clock in 1.0.9, the update switches you to the clock bubble one time,
  because the launcher can't tell a big clock you picked from the old
  default. Turn it back on in Glass settings -> Home screen -> Clock.
- **All apps at tvOS sizes.** Tiles are 250 x 150 at tvOS's spacing, and
  the grid starts at the top.
- **All apps scrolls and looks like the tvOS grid.** Moving down keeps the
  selected row between the top and the lower part of the screen, as tvOS
  does; going back up to the first row shows the whole favorites plate
  (tvOS leaves it cut off). The favorites plate is lifted a little above
  the background with its own thin rim, which takes the picture's color.
  The background behind the grid is a softer, more colorful blur of the
  wallpaper. App names are Inter Medium, 23 px under the tile, and get a
  soft dark patch only where the picture behind them is too bright for
  white text (4.5:1 or more); over dark pictures nothing is drawn.
- **Names on see-through banners stay readable.** A banner that is mostly
  transparent with light text (its name drawn by the app itself) gets the
  same soft dark patch behind its text in All apps. tvOS puts such banners
  on a solid black tile instead. Opaque banners and dark text get nothing.
  The patch is redrawn while the grid scrolls, so it matches wherever the
  row comes to rest.
- **Control Center shows names only.** The card is narrower (624 px, was
  816) with shorter tiles and rows, and the second lines are gone, except
  one status word on the network tile (Connected / Not connected), on
  Bluetooth (On / Off / Audio connected) and on the Sleep timer (Off or the
  minutes left). The details now live on each
  page, and TalkBack still reads them with each name. With no network the
  network glyph turns red; the text stays white.
- **Control Center and full-screen settings pages.** Settings opens on
  Control Center: separate glass tiles over a blur of your wallpaper for
  Wi-Fi or Ethernet, Bluetooth, TV inputs and the TV's picture menu (on TVs
  that have them), Sleep timer and Screensaver, then **Glass settings** (the
  Glass icon drawn in white like the other icons) and **TV settings**
  (Android's gear), then Sleep and
  Accessibility buttons (#40). With Use system wallpaper
  on it keeps the solid dark look (#58). Every settings page, and
  Bluetooth, opens as a full-screen list with values in gray. On Android
  12 and newer, Bluetooth searches for devices inside the list, with
  Search again always at hand; on older Android, Pair new device still
  opens the system pairing screen.
- **Glass settings, one page with everything Glass owns.** Glass settings
  lists Wallpaper, Home screen, Apps, Remote, Default home and Backup &
  restore, each with its current value, then TV settings and the version.
  The big tile shows the selected category's icon, and its text lists the
  settings inside by name. Appearance is now **Home screen** (Layout, Icons
  per row and Wrap around, then a LOOK section). Focus border and Focus
  color are one **Focus outline** row (Off, White, Cyan and the other
  colors); backups keep the same two settings. Favorites background is
  **Favorites bar**, the clock choices are Small, Large with date, Large and
  Off, and Hide UI when idle is **Hide apps when idle: After 1 min**. Apps &
  shortcuts is **Apps** (Hidden apps, Sort all apps). The new **Remote**
  page holds Home on the home screen (All apps or Nothing), Hold Home
  (Quick bar or Android recents), Quick bar apps and your buttons. Default
  home & backup is two pages, **Default home** and **Backup & restore**.
- **Quick bar and Control Center are two names.** The hold-Home bar is now
  the **Quick bar**, and **Control Center** means only the corner panel. A
  remote button set to Control Center before keeps opening the Quick bar;
  the new Control Center action opens the panel, from any app with Works in
  any app on, and a second press closes it.
- **Layout changes apply when settings close.** Back from Home screen
  returns to Glass settings instead of closing settings; a changed home
  layout is applied when you close settings.
- **Long-press menu.** Flat darker glass; Uninstall keeps white text with a
  red icon.
- **Bluetooth lives in Settings.** The Bluetooth tile opens a Bluetooth
  page with your devices, Connect and Disconnect for audio, pairing and
  Bluetooth settings. It replaces the dropdown under the old Bluetooth
  pill.
- **Hidden apps open from settings.** On the Hidden apps page, OK now opens
  the app and leaves it hidden. Hold OK to unhide it.

### Fixed

- **7 icons per row no longer runs off the home bar.** The row used to
  start too far right, so its last icon ran past the bar's edge, and after
  All apps it sat flat against the left edge. It is now centered.
- **The Home button keeps working on TCL TVs after Glass updates.** TCL's
  system blocks Android from restarting the Home button service unless TCL
  Guard's Auto Launch Permission allows Glass, so after an update, or when
  the TV closed Glass to free memory, the service stayed off while still
  switched on. The ADB setup now allows Auto Launch for Glass, and the Home
  button page shows a TCL Auto Launch row with the steps when it isn't
  allowed. A service that Android stopped now shows as Stopped, with a
  Restart Home button row, instead of On.
- **No empty space in the clock bubble in idle mode.** Idle mode hides the
  settings gear, which left an empty end on the bubble next to the time.
  The bubble now closes around the time (and the network-lost badge) as
  the gear fades, and opens again when you press a button. With the big
  clock, the bubble held only the gear, so it now fades out instead of
  staying as an empty circle.
- **Accessibility opens on TCL TVs.** The Control Center's Accessibility
  button said "You don't have an app that can do that" on TCL Google TVs,
  where the standard accessibility link goes to a Google placeholder. It now
  opens TV Settings' own Accessibility page first. The Home button's turn-on
  step, which falls back to the same screen, is fixed with it.

## [1.0.9] — 2026-11-20

### Added

- **Wrap around setting.** Appearance -> Wrap around -> Off stops LEFT and
  RIGHT at the ends of the home row instead of jumping to the other end
  (#57).
- **Custom icon background setting.** Appearance -> Custom icon background
  -> Off draws custom icons that have transparency on their own, with no
  dark tile and no shadow box when selected (#49).
- **Pinned shortcuts.** Shortcuts other apps pin to the home screen, such
  as ones made in Shortcut Maker, now appear at the end of the home row (or
  first in the grid when the row is full). They launch, move, hide, rename
  and take custom icons like apps, and the long-press menu's Remove unpins
  them. Glass Launcher has to be the default Home app (#53).
- **Home opens all apps.** Apps -> Home opens all apps -> On makes the
  remote's Home button open the app grid when you're already on the home
  screen. Off by default, and not available in the single-row layout (#54).

### Changed

- **Slideshow folders include their subfolders.** The folder list now shows
  parent folders too, with a count that covers everything under them, and
  the slideshow cycles through all of it. A folder you picked before this
  update keeps working as it did until you pick it again (#50).

## [1.0.8] — 2026-11-03

### Added

- **Single-row home layout.** Appearance -> Home layout -> Single row puts
  every app that isn't hidden on one scrolling row, with no app grid. Hide
  apps you don't want from the long-press menu. Switching back to Row and
  grid restores your favorites row exactly as it was.

## [1.0.7] — 2026-11-02

### Changed

- **Settings is a full-height sheet.** The gear opens a sheet on the right
  edge of the screen with a short description under every setting, room to
  scroll, and a header showing where you are. Back returns to the row you
  came from. Hidden apps, button shortcuts and the slideshow folder list now
  open inside the sheet instead of separate menus.
- **Simpler wallpaper settings.** One Source setting picks a picture, a
  slideshow folder or the system wallpaper, and only the options for that
  source are shown. Slideshow duration and Change each restart are one
  Change picture setting.
- **Every value changes with Left and Right.** Clock and the slideshow timer
  now respond to Left and Right like the other settings, and every value
  shows < > arrows.
- **Backup is one level up.** Back up settings and Restore settings sit
  directly on the Default home & backup page.
- The slideshow folder row shows the folder's name, and the main settings
  page shows the app version.

## [1.0.6] — 2026-10-19

### Added

- **Use system wallpaper.** A new Wallpaper setting lets Android draw the
  system wallpaper behind the launcher, so live wallpapers and wallpaper apps
  show on the home screen. The launcher's own wallpaper and slideshow pause
  while it is on, and picking a wallpaper or slideshow folder turns it off.
  The glass panels are tinted but not blurred in this mode.
- **Favorites background.** A new Appearance setting turns off the glass
  plate behind the favorites row, on the home screen and in the app drawer.
  It is on by default and is included in backups.

### Changed

- **Backups include custom icons.** Back up settings now saves a .zip file
  with the settings and every custom app and input icon, and restoring it
  brings the icons back. Older .txt backups still restore.

### Fixed

- **UP from the home row lands on Settings.** Pressing UP from an app on the
  home row now selects the Settings (gear) pill instead of the Wi-Fi pill.

## [1.0.5] — 2026-10-19

### Fixed

- **Bluetooth menu no longer crashes the launcher.** Closing the Bluetooth
  menu (Open Settings, Bluetooth settings, Rename or unpair, or Back) could
  crash the launcher on Android 14 when a headset-profile device was
  connected. The launcher restarted instead of opening Settings, and the
  crash could also clear Glass Launcher as the default home app.

## [1.0.4] — 2026-10-18

### Changed

- **Moving an app inserts it instead of swapping.** In the app drawer, a
  moved app is placed at its new spot and the apps in between shift over by
  one, instead of trading places with the app above or below it.
- **Moves wrap between rows.** LEFT at the start of a row moves the app to
  the end of the row above, and RIGHT at the end moves it to the start of the
  next row.
- **Favorites follow the same rules.** Moving a favorite down drops it into
  the grid under the same column. Moving an app up into favorites inserts it
  at that spot; if favorites are full, the last favorite moves down to the
  start of the grid.
- **Favorites can move into the grid from the home screen.** While moving a
  favorite on the home screen, press DOWN to open the app drawer and keep
  moving it there.
- **The app options menu wraps.** Pressing UP on the top option jumps to the
  bottom one, and DOWN on the bottom option jumps to the top.

## [1.0.3] — 2026-10-18

### Fixed

- **The Bluetooth pill hides with the rest of the toolbar again.** It stayed
  on screen in idle mode and in the app drawer, including drawer edit mode,
  while the Wi-Fi and Settings pills hid. The 2.8.1 fix for this was lost
  when the launcher was renamed.

## [1.0.2] — 2026-10-18

### Changed

- **The slideshow shuffles.** Images play in a random order instead of by
  file name. Every image shows once before the order reshuffles, and a
  restart carries on where the slideshow left off.

### Fixed

- **The slideshow folder picker finds newly copied images.** Images copied to
  the TV with `adb push` or a file manager used to stay hidden until the next
  reboot, so the picker said "No image folders found". Opening the picker now
  has Android index the TV's storage first.
- **Photo access means full access.** On Android 14 and later, the launcher
  no longer accepts "selected photos only" access, which left the folder list
  empty. It asks for full photo access instead.

## [1.0.1] — 2026-10-09

### Changed

- **The app shows its full name, Glass Launcher.** The label under the app
  tile and the TV banner now say Glass Launcher instead of Glass.

## [1.0.0] — 2026-10-09

### Changed

- **New name and app ID.** The launcher is now Glass Launcher, with the app ID
  `tv.glass.launcher`. It installs as a new app next to the old one. Set Glass
  Launcher as the Home app, then uninstall the old launcher.
- **New icon and TV banner.** A frosted-glass card over a sea-glass orb,
  matching the launcher's glass menus.
- **Settings start fresh.** Backups made with the old app use a different
  format and can't be restored. The Google TV Home setup asks for the one-time
  debugging authorization again.

Entries below are from before the rename.

## [2.8.0] — 2026-10-02

### What's new

- **Bluetooth panel.** Selecting the Bluetooth pill now opens a menu right
  under it instead of jumping to system settings. It lists your paired
  devices, with the connected ones first, and updates live as they connect
  and disconnect. **Pair new device** searches for nearby devices in the same
  menu; pick one to pair, and the TV shows its usual PIN or confirmation
  prompt. On Android 11 and older, Pair new device opens the TV's pairing
  screen, since searching from an app there needs location access.
- **Device view.** Select any paired device in the panel to open its own
  view. Headphones, speakers and soundbars get **Connect** or **Disconnect**.
  On Android TV, **Rename or unpair** opens the TV's own settings page for that
  device. Remotes, keyboards, mice and controllers reconnect on their own when
  you press a button, and the view says so.
- The bottom of the panel always has a way into system settings. Devices with
  their own Bluetooth settings screen get **Bluetooth settings**. Android TV
  doesn't have one, so on TVs it reads **Open Settings** and opens the Settings
  home page, where Remotes & accessories lives.

### Fixed

- **Bluetooth settings opened the main Settings page on Android TV.** Android
  TV's Settings app has no standard Bluetooth screen, so the shortcut fell back
  to the Settings home page. It now opens the TV's Bluetooth pairing screen.

## [2.7.0] — 2026-10-01

### What's new

- **Clearer network icon, now with Ethernet.** The network pill uses the
  standard Wi-Fi icon when you're connected and the crossed-out Wi-Fi icon when
  you're not, instead of a filled-vs-outline shape. On a wired connection it
  shows an Ethernet icon, so you can tell wired from wireless at a glance.
  Updates live as the connection changes.
- **Bluetooth status in the top bar.** On TVs and boxes with Bluetooth, a new
  pill sits next to Wi-Fi and shows whether a device (soundbar, headphones,
  speaker, remote) is connected, Bluetooth is on with nothing connected, or
  Bluetooth is off. Select it to open the system Bluetooth screen to see
  connected devices and pair new ones. On Android 12 and newer, the first
  press asks for the Nearby devices permission, which the pill needs to see
  connected devices. Remotes and controllers don't count as connected, so a TV
  that pairs its remote over Bluetooth doesn't show "connected" all the time.
  On devices without Bluetooth the pill never appears and the toolbar is
  unchanged.
- The Wi-Fi, Ethernet and Bluetooth icons are
  [Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0).

## [2.6.2] — 2026-09-24

### Changed

- **Settings and app-options menus now use an edge-glass slate style.** Both
  menus share a dark slate panel with a subtle upper sheen and fading rim that
  matches the favorites bar, a unified 14dp corner radius, consistent row
  spacing, and a slightly smoother opening animation. The app-options menu now
  sizes to its content. No additional live blur is used.

## [2.6.1] — 2026-09-22

### Changed

- **Settings now open into a compact category hub.** Appearance, wallpaper and
  idle behavior, apps and shortcuts, default Home and backup, and system
  settings are grouped into predictable pages with titles, state summaries,
  drill-through chevrons, D-pad hints, and consistent control alignment.
- **The Orange focus-border option is now true orange.** Existing selections of
  the previous red-orange color migrate automatically to the new value.

### Removed

- **Removed the in-app About, QR, Ko-fi, downloader-code, and external-link
  screens.** System Settings now stays easy to reach as the final top-level
  settings row.

## [2.6.0] — 2026-09-22

### Added

- **One-time Google TV Home setup.** From Settings, Glass Launcher can connect
  to the TV's local ADB daemon, select itself as the system Home app, and
  disable both Google TV launcher packages so the remote Home button keeps
  returning to Glass Launcher after normal restarts. The same page includes a
  restore action that re-enables Google TV Home.

## [2.5.4] — 2026-09-22

### Fixed

- **Idle slideshow mode now hides the entire favorites surface.** The Liquid
  Edge wallpaper-blur layer fades with the app shelf, leaving only the
  wallpaper and clock/date visible until the next remote input.

## [2.5.3] — 2026-09-22

### Changed

- **Moving between the favorites bar and app grid now follows one continuous
  path.** The selected grid surface glides from the favorites position over a
  short 220 ms eased transition and reverses the same path when returning home.
- **Wallpaper blur now fades with the grid transition.** Older TVs fade the
  cached low-resolution blur preview; Android 12+ briefly crossfades a
  GPU-blurred wallpaper copy, then returns to the existing single-layer render.
- **Grid cards stay fixed while focus changes.** Selection eases only scale and
  shadow on the card's layout position, removing the directional translation
  that made icons appear to shake. Held navigation still snaps immediately.

## [2.5.2] — 2026-09-22

### Changed

- **Favorites now sit on a Liquid Edge glass surface.** Home uses a stronger
  wallpaper blur, translucent vertical tint, and layered reflective rim; the
  mirrored favorites row in the app grid keeps the same shape with quieter
  opacity over the already-blurred wallpaper. API 26–30 uses a tiny cached
  software-blurred wallpaper preview while Android 12+ keeps live GPU blur.

### Fixed

- **App cards dim together when their context menu opens.** Reorder mode now
  commits card opacity through compositor properties in one UI transaction,
  preventing five-column and other layouts from visibly repainting cards in
  sequence while keeping the selected card bright.

## [2.5.1] — 2026-09-21

### Added

- **Focus borders are optional and customizable.** Layout settings includes a
  default-off Focus border toggle and a named high-contrast Focus color selector,
  so users can add an unmistakable remote cursor without decoding hex values.
- **Focus borders align with every app card.** The outline follows the actual
  artwork center in both the favorites bar and lower app grid.

### Changed

- **Selected app cards expand to 1.10x.** The stronger scale cue combines with
  the existing drop shadow and optional border on both favorites and the grid.

## [2.4.9] — 2026-09-21

### Fixed

- **API 26 device tests wait for the launcher's final landscape activity.**
  ActivityScenario setup now follows the portrait-to-landscape recreation before
  keeping view or dialog references, so release checks cannot act on an activity
  Android has already replaced.

## [2.4.8] — 2026-09-21

### Fixed

- **The app drawer still opens when an older TV compositor stalls blur capture.**
  Legacy PixelCopy preparation now has a bounded fallback that continues without
  blur and discards any late callback, so optional wallpaper polish cannot block
  D-pad navigation.

## [2.4.7] — 2026-09-21

### Fixed

- **Cold-emulator release checks wait for the launcher to be ready.** Device-test
  setup now establishes home-cell focus only after the shelf can accept it, and
  smoke tests wait for non-zero content dimensions instead of treating an idle
  looper as proof that the first layout finished.

## [2.4.6] — 2026-09-21

### Fixed

- **Save, Cancel, and Reset are always reachable with a TV remote.** Rename now
  marks each action explicitly focusable in touch mode when the dialog opens,
  avoiding API 26 and ROM-specific AlertDialog defaults.

## [2.4.5] — 2026-09-21

### Fixed

- **Rename Save, Reset, Cancel, and Back restore launcher focus after the dialog
  closes.** Waiting for `OnDismiss` prevents the dialog window from reclaiming
  focus after the shelf or app grid has already received it.
- **Rename-dialog device tests no longer depend on context-menu animation.** The
  menu action keeps separate coverage while dialog behavior is tested directly.

## [2.4.4] — 2026-09-21

### Fixed

- **D-pad Up reliably returns focus from the app grid to favorites.** Glass Launcher
  restores the matching favorite immediately and reasserts it after the drawer
  fade, preventing the still-visible drawer from reclaiming focus on slower TVs.
- **Release device tests synchronize with real UI state.** Layout-settings checks
  wait for the panel, page, and persisted values, while navigation tests send the
  complete app-scoped key-event pair before checking final state.

## [2.4.3] — 2026-09-20

### Fixed

- **API 26 release validation no longer races Rename-dialog focus.** The device
  tests now wait for the dialog and actions first, then explicitly establish
  the input-focus precondition required by the keyboard tests. App behavior is
  unchanged.

## [2.4.2] — 2026-09-20

### Fixed

- **App cards now use the correct tvOS 5:3 proportions.** Favorites and the
  lower app grid render at the same 400:240 shape used by Apple TV artwork,
  across every 4–7 column layout. Existing custom artwork and layout settings
  continue to work without migration.

## [2.4.1] — 2026-09-20

### Added

- **Focused app tiles now cast a soft drop shadow.** The shadow rises with the
  existing scale animation on both the favorites bar and app grid, then clears
  completely when focus moves away.

## [2.3.3] — 2026-09-20

### Fixed

- **The on-screen keyboard closes after submitting an app or input name.**
  Pressing Done/Enter now hides the keyboard and moves focus to Save, so the
  dialog actions remain fully visible and ready for D-pad navigation.
- **The rename field has balanced spacing.** Its 24 dp horizontal margins keep
  the text box from touching the full width of the dialog on any TV density.

## [2.3.1] — 2026-09-19

### Fixed

- **Custom artwork keeps its real shape and fills the tile correctly.**
  Selected images are no longer converted into square source bitmaps.
  Transparent logos keep their alpha outline and render at nearly the full
  tile height without a white or square plate. Opaque images render
  edge-to-edge across the 5:3 tile with rounded tile corners.

## [2.3.0] — 2026-09-18

### Added

- **Custom names.** Rename any app or TV input locally from its long-press
  menu, or reset it to the name supplied by Android or the TV. Names are
  included in settings backups.
- **Custom TV-input icons.** HDMI, AV, tuner, and other input tiles now
  support Change icon and Reset icon just like installed apps.

### Fixed

- **Custom icons now fill their intended area.** Landscape and portrait
  images are center-cropped instead of being placed inside a transparent
  square, and excess transparent padding around PNG artwork is trimmed.
- **The app drawer keeps control after choosing an icon.** Refreshing one
  tile no longer rebinds the hidden favorites shelf and steals D-pad focus
  while the drawer remains visible.

## [2.2.0] — 2026-06-26

### Added

- **Custom app icons.** Long-press any app to choose a local PNG, JPEG,
  or WebP image. Glass Launcher keeps a private optimized copy, applies it
  to both launcher tiles and shortcut chips, and provides a Reset icon
  action to restore the app-provided artwork.

### What's new

- **Back up and restore your setup.** Save your layout — app order, home
  favourites, hidden apps, button shortcuts and clock style — to a file,
  and load it back later or on another TV. Find it under Settings →
  Backup & restore.
- **Wallpaper slideshow.** Under Settings → Wallpaper / Slideshow, pick a
  folder of images and have your wallpaper change on its own — every 30
  seconds up to 10 minutes, and/or a fresh one each time the TV starts.
  Picking a single wallpaper turns the slideshow off again. (Choosing a
  folder asks once for permission to read your photos.) It only runs while
  you're on the home screen, so it never slows anything down or drains
  power in the background, and your home screen still appears instantly on
  startup.
