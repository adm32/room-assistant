"""Runs whole voice commands with the app on localhost like Home Assistant does: the app listens, gets a
reply and plays it. Commands start with an announcement, because nobody can speak to an emulator.
Fails if the app drops the connection, doesn't listen or never finishes a reply.
Needs the number of rounds. --sound-failure first restarts the phone's sound system."""

import asyncio
import functools
import http.server
import math
import struct
import subprocess
import sys
import tempfile
import threading
import time
import wave
from pathlib import Path

from aioesphomeapi import APIClient, LightInfo, VoiceAssistantEventType as Event

COMPUTER = "http://10.0.2.2:8001"  # This computer, for an emulator
SOUNDS = {"question": 0.5, "short": 1.5, "long": 15}  # Seconds


def serve_sounds() -> None:
    folder = Path(tempfile.mkdtemp())
    for name, seconds in SOUNDS.items():
        with wave.open(str(folder / f"{name}.wav"), "wb") as file:
            file.setparams((1, 2, 16000, 0, "NONE", ""))
            samples = (int(3000 * math.sin(i / 8)) for i in range(int(seconds * 16000)))
            file.writeframes(b"".join(struct.pack("<h", sample) for sample in samples))

    class Handler(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *_) -> None:
            pass

    server = http.server.ThreadingHTTPServer(("", 8001), functools.partial(Handler, directory=folder))
    threading.Thread(target=server.serve_forever, daemon=True).start()


class Home:
    def __init__(self) -> None:
        self.client = APIClient("127.0.0.1", 6053, None)
        self.started: asyncio.Queue = asyncio.Queue()
        self.finished: asyncio.Queue = asyncio.Queue()
        self.dropped = asyncio.Event()
        self.audio = 0

    async def connect(self) -> None:
        async def on_stop(expected: bool) -> None:
            self.dropped.set()

        async def on_start(*_) -> int:
            self.started.put_nowait(True)
            return 0

        async def on_abort(*_) -> None:
            pass

        async def on_audio(data: bytes, *_) -> None:
            self.audio += len(data)

        async def on_finished(*_) -> None:
            self.finished.put_nowait(True)

        await self.client.connect(on_stop=on_stop, login=True)
        entities, _ = await self.client.list_entities_services()
        self.lights = [entity.key for entity in entities if isinstance(entity, LightInfo)]
        self.client.subscribe_states(lambda _: None)
        self.client.subscribe_voice_assistant(
            handle_start=on_start, handle_stop=on_abort, handle_audio=on_audio,
            handle_announcement_finished=on_finished)

    async def wait(self, what: str, event, seconds: float) -> None:
        """Waits for something that the app does, but not longer than the connection lasts."""
        done = asyncio.ensure_future(event)
        dropped = asyncio.ensure_future(self.dropped.wait())
        await asyncio.wait({done, dropped}, timeout=seconds, return_when=asyncio.FIRST_COMPLETED)
        dropped.cancel()
        if self.dropped.is_set():
            raise SystemExit(f"The app dropped the connection, expected: {what}")
        if not done.done():
            raise SystemExit(f"Not within {seconds} s: {what}")

    def send(self, event: Event, **data: str) -> None:
        self.client.send_voice_assistant_event(event, data)

    async def ask(self) -> None:
        """Makes the app listen."""
        asyncio.ensure_future(self.client.send_voice_assistant_announcement_await_response(
            f"{COMPUTER}/question.wav", 30, start_conversation=True))
        await self.wait("the end of the question", self.finished.get(), 15)
        await self.wait("the start of a command", self.started.get(), 15)

    async def listen(self, reply: str) -> None:
        self.audio = 0
        self.send(Event.VOICE_ASSISTANT_RUN_START, url=f"{COMPUTER}/{reply}.wav")
        self.send(Event.VOICE_ASSISTANT_STT_START)

        async def one_second() -> None:
            while self.audio < 32000:
                await asyncio.sleep(0.05)

        await self.wait("one second of audio", one_second(), 15)

    async def command(self, reply: str, text: str, streams: bool = False, asks_back: bool = False) -> None:
        await self.listen(reply)
        self.send(Event.VOICE_ASSISTANT_STT_VAD_END)
        self.send(Event.VOICE_ASSISTANT_STT_END, text="turn on the light")
        self.send(Event.VOICE_ASSISTANT_INTENT_START)
        for light in self.lights:
            self.client.light_command(light, state=True, brightness=0.5)
        if streams:
            self.send(Event.VOICE_ASSISTANT_INTENT_PROGRESS, tts_start_streaming="1")
        self.send(Event.VOICE_ASSISTANT_INTENT_END, conversation_id="1",
                  continue_conversation=str(int(asks_back)))
        self.send(Event.VOICE_ASSISTANT_TTS_START, text=text)
        self.send(Event.VOICE_ASSISTANT_TTS_END, url=f"{COMPUTER}/{reply}.wav")
        self.send(Event.VOICE_ASSISTANT_RUN_END)


async def main() -> None:
    serve_sounds()
    home = Home()
    await home.connect()
    answer = "Budapest is the capital of Hungary, it lies on both sides of the Danube."

    def step(name: str) -> None:
        print(f"{time.strftime('%X')} {name}", flush=True)

    if "--sound-failure" in sys.argv:
        step("The phone's sound system fails while the app listens")
        await home.ask()
        subprocess.run(["adb", "shell", "kill -9 $(pidof audioserver)"], check=True)
        await asyncio.sleep(5)
        await home.command("short", answer)
        await home.wait("the end of the answer", home.finished.get(), 15)

    for number in range(1, int(sys.argv[1]) + 1):
        step(f"Round {number}: an answer")
        await home.ask()
        await home.command("short", answer)
        await home.wait("the end of the answer", home.finished.get(), 15)

        step("A streamed answer that asks back, then a confirmation")
        await home.ask()
        await home.command("short", answer, streams=True, asks_back=True)
        await home.wait("the end of the question", home.finished.get(), 15)
        await home.wait("listening again", home.started.get(), 15)
        await home.command("short", "Turned on the light")
        await home.wait("the end of the confirmation", home.finished.get(), 15)

        step("Nothing understood")
        await home.ask()
        await home.listen("short")
        home.send(Event.VOICE_ASSISTANT_ERROR, code="stt-no-text-recognized", message="No text recognized")
        home.send(Event.VOICE_ASSISTANT_RUN_END)
        await asyncio.sleep(3)

        step("A long answer, then one that is interrupted")
        await home.ask()
        await home.command("long", answer)
        await home.wait("the end of the long answer", home.finished.get(), 30)
        await home.ask()
        await home.command("long", answer, streams=True)
        await asyncio.sleep(4)
        for light in home.lights:
            home.client.light_command(light, state=False)
        await home.ask()  # Its first "finished" is the one of the interrupted answer
        await home.command("short", answer)
        while not home.finished.empty():
            home.finished.get_nowait()
        await home.wait("the end of the answer after that", home.finished.get(), 15)

    for light in home.lights:
        home.client.light_command(light, state=False)
    await asyncio.sleep(2)
    if home.dropped.is_set():
        raise SystemExit("The app dropped the connection at the end")
    await home.client.disconnect()
    step("All commands worked")


if __name__ == "__main__":
    asyncio.run(main())
