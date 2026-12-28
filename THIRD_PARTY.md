# Third party work

## Ava

Room Assistant is a modified version of [Ava](https://github.com/brownard/Ava) by brownard, licensed
under the [Apache License 2.0](LICENSE.md). The Git history shows every change made since.

## elkbledom

The LED strip commands in `app/src/main/java/com/example/ava/leds/LedModel.kt` come from
[elkbledom](https://github.com/dave-code-ruiz/elkbledom):

    MIT License

    Copyright (c) 2019

    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
    in the Software without restriction, including without limitation the rights
    to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
    copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all
    copies or substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
    SOFTWARE.

## Letters of the home screen

`app/src/main/res/font/hub_display.ttf` and `hub_text.ttf` are [Inter](https://github.com/rsms/inter) by the
Inter Project Authors with fewer characters and other widths and heights, under the
[SIL Open Font License 1.1](app/src/main/assets/fonts/LICENSE.txt).

## "Gemini" wake word

`app/src/main/assets/wakeWords/gemini.tflite` was trained for this app with
[microWakeWord](https://github.com/OHF-Voice/micro-wake-word), on speech from
[Piper](https://github.com/rhasspy/piper) voices mixed with recordings from FLEURS, AudioSet, the Free
Music Archive and the MIT room recordings, and on microWakeWord's own speech and noise data.
