# SmartPlus Wear Bridge

This project produces a modified Akuvox SmartPlus phone app and a matching Wear OS unlock app. The phone build retains SmartPlus's normal login, building setup, and door data under a separate Android application ID, `com.ivanmalison.akuvoxwear`. An injected service receives an unlock request from the paired watch and asks SmartPlus's own authenticated request layer to open the first compatible favorite door. If there is no compatible favorite and exactly one remote-unlock door is available, it uses that door automatically.

The watch does not need Wi-Fi or LTE. Its request travels over the Wear OS Data Layer to the paired phone, and the phone uses its Internet connection for the SmartPlus request.

The phone screen may remain locked. The bridge runs headlessly and briefly holds the phone awake while the request is in progress. As with other Android apps, the phone must have been unlocked once after a reboot before SmartPlus's credential-encrypted login data is available.

## Status

The repackaging pipeline has successfully rebuilt SmartPlus 7.50.0003 as a single signed APK with its native-library split merged in. Static verification confirms that:

- the phone package is renamed to `com.ivanmalison.akuvoxwear`;
- the injected Wear listener is present;
- the original login activities remain present;
- the phone and watch APKs use the same signing certificate;
- both APK signatures and phone APK alignment are valid;
- the bridge payload has no duplicate classes with this SmartPlus version; and
- no activity is left portrait-locked or non-resizable.

A real phone/watch/building unlock has succeeded through the tile while the phone was locked and dozing. A modified signature or changed package name can still affect Firebase push notifications, Google-backed features, or other server-side integrity checks.

## Build from the installed phone app

Use APKs pulled from the target phone when possible. This guarantees that the native-library architecture matches the phone.

```sh
nix-shell --run './scripts/pull-installed-smartplus.sh'
nix-shell --run './scripts/repackage.sh vendor/installed-smartplus'
```

An XAPK containing the base APK and a native-library split also works:

```sh
nix-shell --run './scripts/repackage.sh /path/to/SmartPlus.xapk'
```

Outputs:

- `dist/smartplus-wear-phone.apk`
- `dist/smartplus-wear-watch.apk`

For public releases, set `ANDROID_KEYSTORE_FILE` (or
`ANDROID_KEYSTORE_BASE64`), `ANDROID_KEY_ALIAS`,
`ANDROID_KEYSTORE_PASSWORD`, and `ANDROID_KEY_PASSWORD`. Without those values,
the script intentionally falls back to the local Android debug key for device
testing only.

Set `SMARTPLUS_WEAR_VERSION_CODE` and `SMARTPLUS_WEAR_VERSION_NAME` when a
repackaged release must update an existing clone without waiting for a newer
upstream SmartPlus version.
When `SMARTPLUS_WEAR_VERSION_NAME` ends in `-wear.N`, the watch APK gets
versionCode `N`; Wear Updater derives the expected watch version from that tag
suffix, so every release ships a watch APK carrying its own release number.

The proprietary APK and generated decompilation are local build inputs and are deliberately excluded from Git. The script decompiles the entire base APK into a temporary directory, applies the package and bridge changes, merges native libraries, rebuilds it, and removes the temporary source afterward.

## Install and use

1. Install the rebuilt phone APK:

   ```sh
   adb install -r dist/smartplus-wear-phone.apk
   ```

2. Open **SmartPlus Wear** on the phone and log in through the normal SmartPlus UI. This clone has separate app storage, so it cannot reuse the original app's login automatically.
3. If the account has multiple doors, mark the desired remote-unlock relay as a favorite. The bridge selects the first compatible favorite. If the account exposes exactly one compatible door, no favorite is required.
4. Enable ADB debugging on the watch, connect it, and install the watch APK:

   ```sh
   adb -s WATCH_SERIAL install -r dist/smartplus-wear-watch.apk
   ```

5. Keep the watch paired to the phone. Open **Unlock** on the watch and press the button.

   For one-tap access from the watch face, add the **SmartPlus Unlock** tile to
   the Wear OS tile carousel. Its Unlock button opens the companion activity
   and sends the request immediately.

   The same one-tap action is also available as a watch face complication.
   Edit the watch face, pick a complication slot, and choose **SmartPlus
   Unlock** under the app's name. It renders in the short text, long text,
   monochromatic image, and small image slot types, and tapping it opens the
   companion activity and sends the request.

### Reminder pin

An unlock can also pin a persistent reminder notification directly in SmartPlus
Wear, with no dependency on Mova or another app. The reminder is posted the
moment the phone receives the request, before SmartPlus answers, and it stays
even if the unlock fails. It alerts right away on the phone and the watch, so it
can be cleared with **Done** immediately. Otherwise it alerts again every 10
minutes until you tap **Done** (or snooze it for 5 or 30 minutes). By default it
is titled "Bring scooter in". Unlocking with the pin again restarts the reminder
instead of adding a second one, and active reminders survive swipes and phone
reboots.

Every entry point offers three choices:

- **Unlock** follows the phone's "Pin a reminder by default" setting (on unless
  you turn it off). This is the watch app's and the tile's big button, the
  **SmartPlus Unlock** complication, and the phone's **Unlock door** shortcut.
- **+ Pin** always pins: the watch app and tile button, the **SmartPlus Unlock
  + Pin** complication, and the **Unlock + pin** shortcut.
- **No pin** never pins: the watch app and tile button, the **SmartPlus Unlock
  (no pin)** complication, and the **Unlock, no pin** shortcut.

The default, the reminder title, and the alert interval are set on the phone
under the **Unlock settings** launcher shortcut, which also includes **Test
reminder** and **Mark done** buttons to verify reminders without opening the
door.

SmartPlus Wear needs its own notifications allowed for the reminder to appear.
If notifications or either reminder channel are off, the door still opens and
the watch reports "Door opened; turn on SmartPlus Wear notifications" with the
failure vibration.

### Phone shortcuts

Long-press the SmartPlus Wear launcher icon for **Unlock door**, **Unlock +
pin**, **Unlock, no pin**, and **Unlock settings**, or drag any of them to the
home screen. The unlock shortcuts run the same unlock as the watch and report
the result in a toast.

The original Play Store SmartPlus app and the clone can coexist because they have different package IDs. Their sessions and local settings are independent.

## Large screens

The repackaging step relaxes the orientation and sizing restrictions that make
SmartPlus behave like a phone-only app on a foldable's inner display or a
tablet. In SmartPlus 7.50.0003 that means:

- ten activities carry `android:screenOrientation="portrait"` — the QR scanner,
  the Aliyun country pickers, and the Tiandy log and network-diagnostic screens;
- no component declares `android:resizeableActivity`, so the application is
  marked resizable explicitly; and
- twenty-two `setRequestedOrientation` calls re-lock orientation at runtime,
  from Akuvox's call, monitor, and web activities as well as the bundled
  permission, Flutter, and screen-utility libraries.

SmartPlus's own layouts were drawn for phone widths, so a wide window shows
those layouts stretched to fit rather than a tablet-specific design.

## How it works

```text
Wear button, tile, or complication tap
    -> encrypted Wear Data Layer message
    -> injected service in the cloned SmartPlus phone process
       (phone launcher shortcuts start here, through an injected activity)
    -> if the pin choice or the phone's default says so, SmartPlus Wear posts a
       local reminder notification and schedules its escalation alarm
    -> first compatible favorite, or the sole available relay
    -> SmartPlus's existing authenticated open-door request
    -> result returned to the watch
```

No SmartPlus username, password, token, server address, door MAC, or relay configuration is stored by this project. Login and token refresh remain SmartPlus's responsibility.

## Limitations

- The bridge currently targets the reverse-engineered internals of SmartPlus 7.50.0003. Future versions may rename or change those classes.
- Only native architectures present in the supplied APK splits can be included. Pulling the installed APK set from the target phone is the safest input.
- Only conventional remote-unlock relays are supported, not Bluetooth-only or third-party smart locks. When multiple compatible relays exist, one must be marked as a favorite; the bridge will not choose a physical door at random.
- Rebuilding on another machine uses that machine's Android debug key. Phone and watch builds must always be signed by the same key, and updates must reuse the original build key.
- Akuvox's original signing key is unavailable, so features restricted to its certificate cannot be preserved.

Use this only with a building and account you are authorized to access.

## F-Droid repository

Production-signed phone releases are published through a self-hosted F-Droid
repository at `https://colonelpanic8.github.io/akuvox-wear/fdroid/repo`. See
[`docs/fdroid.md`](docs/fdroid.md) for the release, signing, and GitHub Pages
setup. This is not an official F-Droid.org package and contains the non-free
components described above.
