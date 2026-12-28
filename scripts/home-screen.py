"""Uses the home screen of the app on an emulator like its owner does. This script plays the computer that
sends what the home screen shows, and Home Assistant. Leaves pictures in device-test/. Needs Pillow."""

import asyncio
import base64
import importlib
import io
import json
import re
import subprocess
import sys
import time

from aioesphomeapi import APIClient, HomeassistantServiceCall
from PIL import Image, ImageDraw

runs = importlib.import_module("voice-runs")
APP = "io.github.adm32.roomassistant"
LAMP = "light.strip"
SLOW = 4  # seconds until the emulator, which has no graphics chip, has drawn something new


def adb(*command: str) -> str:
    return subprocess.run(["adb", *command], check=True, capture_output=True).stdout.decode(errors="replace")


def picture(name: str) -> Image.Image:
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, capture_output=True).stdout
    with open(f"device-test/hub-{name}.png", "wb") as file:
        file.write(data)
    return Image.open(io.BytesIO(data)).convert("RGB")


def find(text: str) -> tuple[int, int]:
    for _ in range(15):
        subprocess.run(["adb", "shell", "uiautomator dump /sdcard/ui.xml"], capture_output=True)
        for node in adb("shell", "cat /sdcard/ui.xml").split(">"):
            if f'content-desc="{text}"' in node or f' text="{text}"' in node:
                left, top, right, bottom = map(int, re.findall(r"\d+", re.search(r'bounds="([^"]+)"', node)[1]))
                return (left + right) // 2, (top + bottom) // 2
        time.sleep(1)
    picture("missing")
    raise SystemExit(f"Not on screen: {text}")


def tap(text: str) -> None:
    x, y = find(text)
    adb("shell", f"input tap {x} {y}")


def expect(what: str, isTrue: bool) -> None:
    print(f"{time.strftime('%X')} {'OK' if isTrue else 'WRONG'}: {what}", flush=True)
    if not isTrue:
        picture("wrong")
        print(adb("shell", f"logcat -d --pid=$(pidof {APP}) | tail -60"))
        raise SystemExit(1)


def wallpaper(width: int, height: int) -> dict:
    """Stripes and a coloured edge, so that it shows how the glass bends them."""
    image = Image.new("RGB", (width, height))
    draw = ImageDraw.Draw(image)
    for y in range(height):
        draw.line((0, y, width, y), (70 + 110 * y // height, 120, 200 - 120 * y // height))
    for x in range(0, width + height, 90):
        draw.line((x, 0, x - height, height), (235, 235, 245), 6)
    draw.rectangle((0, 0, width - 1, height - 1), outline=(255, 0, 0), width=8)
    file = io.BytesIO()
    image.save(file, "JPEG", quality=85)
    return {"name": "test1", "data": base64.b64encode(file.getvalue()).decode()}


class Computer:
    async def connect(self) -> dict:
        self.reader, self.writer = await asyncio.open_connection("127.0.0.1", 6055)
        return (await self.read())["hello"]

    async def read(self) -> dict:
        return json.loads(await asyncio.wait_for(self.reader.readline(), 15))

    async def read_command(self) -> dict:
        while True:
            message = await self.read()
            if "do" in message:
                return message

    def send(self, **news) -> None:
        self.writer.write(json.dumps(news).encode() + b"\n")


STATE = {
    "widgets": ["batteries", "home", "pc", "shop", "gaming", "media"],
    "batteries": [{"id": "sensor.phone_battery_level", "name": "Phone", "art": "iphone", "level": 12}],
    "things": [
        {"id": LAMP, "name": "Strip", "art": "strip", "isOn": True, "color": 0x9A3CFF, "brightness": 80},
        {"id": "switch.lamp", "name": "Desk Lamp", "art": "light"},
        {"id": "switch.screen", "name": "Monitor", "art": "screen", "isOn": True},
    ],
    "gauges": {"pc": {"title": "PC", "rings": [
        {"art": art, "share": share, "text": f"{share:.0%}"}
        for art, share in (("chip", 0.3), ("card", 0.6), ("heat", 0.45), ("memory", 0.9))]}},
    "numbers": {"shop": {
        "title": "Shop", "note": "Today", "isUp": True, "values": ["128", "14", "96 400", "2"],
        "labels": ["Visitors", "Orders", "Revenue", "To do"], "urgent": [False, False, False, True],
        "week": [50, 72, 60, 68, 86, 104, 65]}},
    "weeks": {"gaming": {"title": "Gaming", "note": "3 h this week", "days": [20, 6, 50, 72, 12, 96, 38]}},
    "media": {"title": "Song", "artist": "Artist", "app": "Player", "isPlaying": True},
    "apps": ["Settings", "Chrome", "Photos", "Room Assistant", "Files", "Clock", "Camera", "Messages", "Phone"],
    "links": [{"name": "PC Remote", "url": "http://localhost/remote"}],
    "weather": "weather.home",
}


class HomeAssistant(runs.Home):
    """Also has a lamp, batteries and the weather, and an automation for what is tapped."""

    async def connect(self) -> None:
        await super().connect()
        self.wanted: set[tuple[str, str]] = set()
        self.events: asyncio.Queue[HomeassistantServiceCall] = asyncio.Queue()
        self.client.subscribe_home_assistant_states(lambda entity, attribute: self.wanted.add((entity, attribute or "")))
        self.client.subscribe_service_calls(self.events.put_nowait)

    def say(self, entity: str, state: str, attribute: str = "") -> None:
        self.client.send_home_assistant_state(entity, attribute, state)

    async def talk(self, name: str) -> bool:
        """Takes a picture of each part of a command, and says if something was above the other apps."""
        event = runs.Event
        await self.ask()
        self.send(event.VOICE_ASSISTANT_RUN_START, url=f"{runs.COMPUTER}/long.wav")
        self.send(event.VOICE_ASSISTANT_STT_START)
        await asyncio.sleep(SLOW)
        picture(f"{name}-listens")
        is_above = has_overlay()
        self.send(event.VOICE_ASSISTANT_STT_VAD_END)
        self.send(event.VOICE_ASSISTANT_STT_END, text="What is the capital of Hungary?")
        await asyncio.sleep(SLOW)
        picture(f"{name}-thinks")
        self.send(event.VOICE_ASSISTANT_TTS_START, text="Budapest, it lies on both sides of the Danube.")
        await asyncio.sleep(SLOW)
        picture(f"{name}-answers")
        self.send(event.VOICE_ASSISTANT_TTS_END, url=f"{runs.COMPUTER}/short.wav")
        self.send(event.VOICE_ASSISTANT_RUN_END)
        await self.wait("the end of the answer", self.finished.get(), 15)
        await asyncio.sleep(SLOW)
        return is_above


def has_overlay() -> bool:
    return bool(re.search(r"Window #\d+ Window\{\S+ \S+ Assistant\}", adb("shell", "dumpsys window windows")))


def is_in_front() -> bool:
    lines = [line for line in adb("shell", "dumpsys activity activities").splitlines() if "ResumedActivity" in line]
    return any(APP in line and "hub" in line.lower() for line in lines)


async def main() -> None:
    adb("shell", "input keyevent HOME")
    await asyncio.sleep(10)
    expect("The home button opens the home screen", is_in_front())
    picture("empty")

    runs.serve_sounds()
    adb("forward", "tcp:6055", "tcp:6055")
    computer = Computer()
    hello = await computer.connect()
    print(hello)
    computer.send(**STATE, wallpaper=wallpaper(hello["width"], hello["height"]))
    home = HomeAssistant()
    await home.connect()
    await asyncio.sleep(4)
    expect("It asks Home Assistant for what it shows",
           {(LAMP, ""), (LAMP, "rgb_color"), ("switch.lamp", ""), ("weather.home", "temperature")} <= home.wanted)
    home.say(LAMP, "on")
    home.say(LAMP, "(255, 120, 0)", "rgb_color")
    home.say("weather.home", "3.4", "temperature")
    home.say("sensor.phone_battery_level", "61")
    await asyncio.sleep(3)
    picture("full")

    tap("Desk Lamp")
    command = await computer.read_command()
    expect("The computer is told about a tapped lamp", command == {"do": "turn_on", "id": "switch.lamp"})
    home.say("switch.lamp", "on")
    x, y = find("Desk Lamp")
    adb("shell", "dumpsys", "gfxinfo", APP, "reset")
    await asyncio.sleep(15)
    drawn = int(re.search(r"Total frames rendered: (\d+)", adb("shell", "dumpsys", "gfxinfo", APP))[1])
    expect(f"Nothing is drawn while nothing changes ({drawn} frames in 15 seconds)", drawn < 12)

    x, y = find("Strip")
    adb("shell", f"input swipe {x} {y} {x} {y} 900")
    find("Relax")
    picture("light")
    adb("shell", "input keyevent BACK")
    await asyncio.sleep(1)
    adb("shell", "input swipe 540 330 540 330 900")
    find("Night clock")
    picture("menu")
    adb("shell", "input keyevent BACK")
    await asyncio.sleep(1)
    adb("shell", "input swipe 540 1900 540 1100 250")
    find("Search")
    picture("apps")
    adb("shell", "input keyevent HOME")
    await asyncio.sleep(2)
    await home.talk("home")

    print("== Above another app")
    adb("shell", "am start -a android.settings.SETTINGS")
    await asyncio.sleep(4)
    expect("Another app is open", not is_in_front())
    expect("The assistant is above the other app", await home.talk("app"))
    expect("Nothing is left above the other app", not has_overlay())

    print("== Without the computer")
    computer.writer.close()
    adb("shell", "input keyevent HOME")
    await asyncio.sleep(3)
    while not home.events.empty():
        home.events.get_nowait()
    tap("Desk Lamp")
    event = await asyncio.wait_for(home.events.get(), 15)
    expect("Home Assistant is told instead", event.is_event and event.service == "esphome.room_assistant_hub"
           and event.data == {"action": "turn_off", "entity_id": "switch.lamp"})
    picture("without-computer")
    await home.client.disconnect()

    print("== It comes back")
    old = adb("shell", "pidof", APP).strip()
    adb("shell", f"kill -9 {old}")
    await asyncio.sleep(12)
    expect("The home screen is back after a crash", is_in_front() and adb("shell", "pidof", APP).strip() != old)
    hello = await computer.connect()
    expect("It still has the wallpaper", hello["wallpaper"] == "test1")
    await asyncio.sleep(5)
    picture("after-crash")
    computer.writer.close()


sys.stdout.reconfigure(line_buffering=True)
asyncio.run(main())
