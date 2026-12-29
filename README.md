# Room Assistant

Turns an old Android phone into an always-on voice assistant for one room, connected to your own
[Home Assistant](https://www.home-assistant.io). It is a modified version of
[Ava](https://github.com/brownard/Ava) and adds:

- **LED strips:** controls cheap Bluetooth LED strips near the phone and shows them in Home Assistant
  as a light with on/off, colour and brightness. No separate Bluetooth bridge is needed.
- **A home screen** for a phone that is always on: lamps, batteries, the weather, your apps, and a drop of glass that
  moves with your voice while you talk to the assistant.
- **PC Remote:** the phone as a trackpad and keyboard for a computer in the same network.
- **Restarting by itself** after a reboot, or if Android stops the app.

After a command like turning on a lamp, the phone stays quiet. It still speaks answers, questions and
problems. To hear every reply, turn off **Quiet after commands** in the settings.

Say the wake word and the command in one go, like "Gemini, turn on the lamp". If you pause after the
wake word, you hear a sound and can speak then.

Wake words, for example "Gemini", are detected on the phone. After the wake word, your speech goes to your Home Assistant,
and what happens to it from there depends on the speech service you set up in it.

> **Only use this at home on a Wi-Fi you trust.** Home Assistant connects to the phone without a
> password, so anyone on the same network could too.

## Install

Needs Android 8 or newer.

1. On the phone, download the `.apk` from [Releases](../../releases) and open it. Android asks you to
   allow installing apps from the browser.
2. Open Room Assistant and allow the microphone. It starts listening by itself.
3. The app leads you through the switches that it needs to run all the time. They are also in its
   **Settings**.
4. Leave the phone on a charger, without a PIN. With a PIN, Android only starts apps after a reboot
   once you unlock it.
5. In Home Assistant, the phone shows up under **Settings > Devices & services**. Add it and follow
   the voice assistant setup. If it doesn't show up, add the **ESPHome** integration with the phone's
   IP address and port 6053.

## Updates

The phone looks on this GitHub page twice a day and installs new versions by itself while nobody uses
the assistant. Better versions of the "Gemini" wake word arrive the same way. Android wants you to
allow this and coming back by itself once: when you open the app, it leads you through the switches
that are still missing. Turn off **Automatic updates** in the settings to stop both kinds of updates.
Android only installs versions that are signed with the same key.

Some phones ask you to confirm an update, then a notification appears. **App** in Home Assistant,
under the phone's settings, also shows new versions and installs them.

## If it doesn't hear you well

You can change these in Home Assistant on the phone's device page, without touching the phone:

- **Wake Word Sensitivity:** higher hears you from farther away, but wakes by mistake more often.
  Low is for films and music: Home Assistant can choose it while something plays.
- **Microphone Mode:** phones differ in which one works best. Try **Camcorder** or **Unprocessed** if
  you are far away.
- **Wake Word Score** shows how much the last sound that was a bit like the wake word was like it.
  Say the wake word a few times from where you normally are. If the scores are mostly just below the
  limit, choose a higher sensitivity. For "Gemini", the limit is 97% for low, 93% for normal, 80% for
  high and 70% for very high.

## LED strips

1. Turn on the strips, and close their own app on all phones. They accept one connection at a time.
2. In the app, open **Settings > LED strips** and tap your strip. It should turn red, green, blue,
   white and then off. If it doesn't, press **No, try others** until it does, then **Yes**. Strips
   with the same name can need different commands. Repeat this for each strip.
3. Press **Stop** and **Start** on the home screen. The lights then show up in Home Assistant as
   LED Strip, LED Strip 2 and so on, and you can rename them there.

Each strip also has a text called **Changing Colors**. Write two to twelve colours and a time into it,
like `7A00FF 0050FF 00FFC8 8s`, and the strip goes smoothly from one to the next, here in 8 seconds
each, and starts again. The brightness stays yours to choose. It ends when you choose a colour for the
light or empty the text.

The app remembers what the strips showed and goes back to that after it or the phone was restarted.

The phone stays connected to the strips, so they react at once. To use their own app, press **Stop**
first.

A computer in the same network can make the strips follow the colours of its screen. It sends them
straight to the phone, on the port after the one for Home Assistant (normally UDP 6054).
`leds/ScreenColors.kt` describes the messages. Choosing a colour in Home Assistant ends it.

Supported are strips with a Bluetooth name that starts with `ELK-BLE`, `ELK-BTC`, `ELK-BULB`,
`ELK-LAMPL`, `MELK`, `LEDBLE`, `LED-`, `JACKYLED` or `XROCKER`. They usually come with the apps Lotus
Lantern, duoCo Strip or similar. The app also lists the names of strips it doesn't support.

## Home screen

Open it with **Settings > Home screen**. With **Use as the phone's home screen** the home button leads there, and it comes
back after a restart. To go back, choose your old home app in Android's settings under **Default apps**.

Hold a lamp for its colour and brightness, an app to take it away, or the time for the settings. Swipe up for all apps.
The screen stays on while the phone is charging or has enough battery. It gets darker when nobody touches it, and from
23:00 to 7:00 there is only a faint clock. Swipe down for the notifications.

**Always-on display.** Press the power button, and the home screen stays as thin lines on black. A tap or the power button
shows everything again, and pressing the button twice turns the screen off completely. It only does this while Room
Assistant is the phone's home screen, and not below 15% without a charger. Android doesn't let apps draw while the screen
sleeps, so the phone stays awake for it and uses a bit more battery. Turn off the phone's own always-on display.
On a Xiaomi it also needs *Show on Lock screen* and *Open new windows while running in the background*. If something is
missing, its line in the settings of the home screen says so and leads there.

**Dynamic island.** The black shape around the camera shows the song on the computer, voice timers, the charger and a muted
microphone. For songs that play on the phone, turn on **Music on this phone** in the settings of the home screen. Android
calls this notification access; the app doesn't look at your notifications. Tap the island for the buttons, or pull it down to talk to the assistant. It is also there above other apps, but there
it can only be looked at, because Android's status bar gets the touches.

**The light of your voice.** While you talk, the light in the drop of glass has the colours that your LED strips show at that
moment, the first strip on the left and the second one on the right, also while they change or follow a film.

**The lock screen** is the same home screen with a small lock, at the place of the thin lines. Swipe up to unlock.

What it shows comes from a computer at home. The computer connects to the phone on TCP port 6055 and sends one JSON object
per line, see `hub/HubData.kt` and `scripts/home-screen.py`. Home Assistant keeps the lamps, batteries and weather up to
date, also when the computer is off. Allow the phone's device to perform actions in Home Assistant and make an automation
for the event `esphome.room_assistant_hub` to switch lamps from the phone without the computer.

## PC Remote

A second icon, **PC Remote**, is in the list of apps. Slide to move the pointer, tap to click, tap with two fingers to
right-click. Two fingers scroll, and a flick goes on by itself like on a phone; pinch to zoom. Tap, then hold and move to
drag. Three fingers up show all windows, down the desktop. Below are the volume, the keyboard, and closing a game.

It uses the connection that the computer already has to the phone for the home screen, so there is no address to type and
nothing else to install on the phone. The first time, the computer asks whether this phone may be its mouse and both show the
same number. After that, everything the phone sends is encrypted with a key that only the two know, and
nothing can be repeated by somebody else in the network. The phone's part is in `hub/PcMouse.kt` and `hub/MouseSecret.kt`.
What fingers mean is in `hub/ui/Touchpad.kt`.

## Your own wake words

Put a microWakeWord model like `gemini.tflite` with its `gemini.json` into the folder `custom_wake_words` next to
Home Assistant's `configuration.yaml` and restart Home Assistant. The phone takes it over when it connects. One that is
called like a wake word of the app replaces it, so that a "Gemini" tuned to your voice can stay in your home. Delete the
files and restart Home Assistant to go back.

## Development

GitHub builds and tests every push, including on an emulator that kills the app, reboots and updates it, see
`scripts/device-test.sh`. Pushing a tag like `v1.2.3` also publishes a release, which phones then install.
Versions below 1 are published as pre-releases, which phones ignore.

To update a wake word on all phones, replace its model in `app/src/main/assets/wakeWords/` and raise
the `version` and change the `sha256` in its `.json` file on the main branch.

The original documentation is in [docs/AVA.md](docs/AVA.md). Our additions are mostly in `leds/`,
`updates/`, `hub/`, `esphome/entities/` and `services/RestartHelper.kt`, all under
`app/src/main/java/com/example/ava/`.

## License

[Apache License 2.0](LICENSE.md), like Ava. See [THIRD_PARTY.md](THIRD_PARTY.md) for the work it
builds on.
