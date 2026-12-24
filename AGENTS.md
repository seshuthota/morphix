# Agent notes — Morphix

## Device testing (vivo I2401 over ADB)

- **Keep the phone screen awake while testing.** Run `adb shell svc power stayon true` before the
  first interaction and `adb shell svc power stayon false` when the device work is finished. Wake it
  with `adb shell input keyevent KEYCODE_WAKEUP` if it is already asleep.
- Do not change the screen timeout. If a test needs a different value, restore the user's 30,000 ms.
- Leave app settings as the user has them: "Autoplay next" off.
- The Assistant is a modal sheet: press Back (or tap outside it) before checking the screen under it.
- The tabs are a scrolling row at the top (there is no bottom bar) and are definition-driven. Do not hard-code tabs; change them through a validated patch
  and Apply, so Undo and version history keep working.
