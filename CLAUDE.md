@README.md

## Working on this app

- `main` holds what is released. Work on a branch, push it, and wait until GitHub has built and tested it. There is no
  Android SDK on the owner's computer, so GitHub is the only place where it is built.
- To release: bring `main` up to the tested commit (never force-push), then push a tag like `v1.2.3`. Phones install it
  within half a day. The app restarts for that, and the LED strips get back the colour they had.
- The signing key is a secret of the GitHub repository. Without it, phones refuse updates.
- The device tests run on emulators that sometimes stumble. If one fails that has nothing to do with the change, let it
  run again before looking for a reason in the code, but never release on a red run.
- A phone answers only one Home Assistant at a time on port 6053. Don't connect to one that is in use.
- The message with the screen's colours (`leds/ScreenColors.kt`) is shared with the program on the PC that sends it.
  Change both or neither. The same goes for what the home screen gets and sends (`hub/HubLink.kt`, `hub/HubData.kt`).
- The home screen's look (`hub/ui`) only uses Compose, not Android, so that it can be drawn on a computer. The drop of
  glass is a program for the graphics chip in `hub/ui/HubLight.kt`.
- Code from Ava stays close to the original, so that its updates can still be taken over.
- The branch `wake-word-training` has the training of the general "Gemini" model. Models trained on someone's own voice
  don't belong in this public repository.
