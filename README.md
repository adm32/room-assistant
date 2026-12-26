# Room Assistant

Turns an old Android phone into an always-on voice assistant for one room, connected to your own
[Home Assistant](https://www.home-assistant.io). It is a modified version of
[Ava](https://github.com/brownard/Ava) and adds:

- **LED strips:** controls cheap Bluetooth LED strips near the phone and shows them in Home Assistant
  as a light with on/off, colour and brightness. No separate Bluetooth bridge is needed.
- **TV remote:** controls a Samsung TV with the phone's infrared sender, if it has one, for example
  volume and mute.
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
- **Microphone Mode:** phones differ in which one works best. Try **Camcorder** or **Unprocessed** if
  you are far away.
- **Mute TV While Listening:** a TV that is on makes commands much harder to understand. This mutes a
  Samsung TV with infrared as soon as you say the wake word, and turns the sound on again afterwards.
  Try the **TV Mute** button first, it has to work from where the phone is.
- **Wake Word Score** shows how much the last sound that was a bit like the wake word was like it.
  Say the wake word a few times from where you normally are. If the scores are mostly just below the
  limit, choose a higher sensitivity. For "Gemini", the limit is 93% for normal, 80% for high and 70%
  for very high.

## LED strips

1. Turn on the strips, and close their own app on all phones. They accept one connection at a time.
2. In the app, open **Settings > LED strips** and tap your strip. It should turn red, green, blue,
   white and then off. If it doesn't, press **No, try others** until it does, then **Yes**. Strips
   with the same name can need different commands. Repeat this for each strip.
3. Press **Stop** and **Start** on the home screen. The lights then show up in Home Assistant as
   LED Strip, LED Strip 2 and so on, and you can rename them there.

The phone stays connected to the strips, so they react at once. To use their own app, press **Stop**
first.

A computer in the same network can make the strips follow the colours of its screen. It sends them
straight to the phone, on the port after the one for Home Assistant (normally UDP 6054).
`leds/ScreenColors.kt` describes the messages. Choosing a colour in Home Assistant ends it.

Supported are strips with a Bluetooth name that starts with `ELK-BLE`, `ELK-BTC`, `ELK-BULB`,
`ELK-LAMPL`, `MELK`, `LEDBLE`, `LED-`, `JACKYLED` or `XROCKER`. They usually come with the apps Lotus
Lantern, duoCo Strip or similar. The app also lists the names of strips it doesn't support.

## TV remote

If your phone has an infrared sender, like many Xiaomi phones, Home Assistant shows buttons for a
Samsung TV: power, volume, mute, source and channel. There is nothing to set up in the app, but the
phone must be in the same room, with its top edge towards the TV. Use the buttons in automations, for
example one that presses **TV Volume Up** when you say "turn up the TV". Other brands aren't
supported.

### Your own wake words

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
`tv/`, `updates/`, `esphome/entities/` and `services/RestartHelper.kt`, all under
`app/src/main/java/com/example/ava/`.

## License

[Apache License 2.0](LICENSE.md), like Ava. See [THIRD_PARTY.md](THIRD_PARTY.md) for the work it
builds on.
