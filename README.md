# Training the "Gemini" wake word

The code that made `app/src/main/assets/wakeWords/gemini.tflite` on `main`. It is not part of the app.

- `names.py`: the ways to say the name, and similar words it must ignore
- `speak.py`: speaks them with many Piper voices
- `sounds.py`, `features.py`: mix the speech with rooms, noise and music
- `config.py`: the settings for microWakeWord
- `check.py`: counts missed calls and wrong wakes, next to Alexa and Hey Jarvis

To train again, change `start.txt` and push. It takes about 1.5 hours on GitHub. Each job prints its
results and the model, as `MODEL64` lines with a checksum. The model in the app is the one from
"all (large)", with a cutoff of 0.93.
