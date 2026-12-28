"""Uses the home screen of the app on an emulator like its owner does. This script plays the computer that
sends what the home screen shows, and Home Assistant. Leaves pictures in device-test/. Needs Pillow."""

import asyncio
import base64
import importlib
import io
import json
import queue
import re
import socket
import subprocess
import sys
import threading
import time
from contextlib import contextmanager, suppress

from aioesphomeapi import APIClient, APIConnectionError, HomeassistantServiceCall, VoiceAssistantTimerEventType
from PIL import Image, ImageDraw

runs = importlib.import_module("voice-runs")
APP = "io.github.adm32.roomassistant"
LAMP = "light.strip"
CLOCK = "com.google.android.deskclock"
OPEN_CLOCK = f"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p {CLOCK}"
SLOW = 4  # seconds until the emulator, which has no graphics chip, has drawn something new
wrong: list[str] = []


class Missing(Exception):
    pass


@contextmanager
def part(name: str):
    """If something goes wrong, the next part still runs, from the home screen."""
    print(f"== {name}")
    try:
        yield
    except (Missing, OSError, SystemExit, APIConnectionError) as e:
        expect(f"{name}: {e or 'it took too long'}", False)
        adb("shell", "input keyevent WAKEUP")
        adb("shell", "input keyevent HOME")
        time.sleep(SLOW)


def adb(*command: str) -> str:
    return subprocess.run(["adb", *command], check=True, capture_output=True).stdout.decode(errors="replace")


def picture(name: str) -> Image.Image:
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, capture_output=True).stdout
    with open(f"device-test/hub-{name}.png", "wb") as file:
        file.write(data)
    return Image.open(io.BytesIO(data)).convert("RGB")


def look_for(text: str) -> tuple[int, int] | None:
    subprocess.run(["adb", "shell", "uiautomator dump /sdcard/ui.xml"], capture_output=True)
    for node in adb("shell", "cat /sdcard/ui.xml").split(">"):
        if f'content-desc="{text}"' in node or f' text="{text}"' in node:
            left, top, right, bottom = map(int, re.findall(r"\d+", re.search(r'bounds="([^"]+)"', node)[1]))
            return (left + right) // 2, (top + bottom) // 2
    return None


def find(text: str) -> tuple[int, int]:
    for _ in range(15):
        if place := look_for(text):
            return place
        time.sleep(1)
    raise Missing(f"Not on screen: {text}")


def close(text: str) -> None:
    """Goes back, and waits until what was open is gone."""
    adb("shell", "input keyevent BACK")
    for _ in range(15):
        if not look_for(text):
            return
        time.sleep(1)
    raise Missing(f"Still on screen: {text}")


def pull_up() -> None:
    """Moves a finger up. "input swipe" sends no movement at all if drawing takes longer than the swipe."""
    adb("shell", "for step in 'DOWN 540 1900' 'MOVE 540 1700' 'MOVE 540 1400' 'MOVE 540 1100' 'UP 540 1100'; "
                 "do input motionevent $step; done")


def hold(x: int, y: int) -> None:
    """Holds a finger down. "input swipe" is only a short tap if drawing takes longer than the swipe."""
    adb("shell", f"input motionevent DOWN {x} {y}; sleep 1.5; input motionevent UP {x} {y}")


def shows_island(image: Image.Image) -> bool:
    """Android lets a window exist that can't be seen, so this looks if it is darker there than the app is."""
    here, app = max(image.getpixel((540, 62))), max(image.getpixel((20, 300)))
    return app > 20 and here < app / 2


def tap(text: str) -> None:
    x, y = find(text)
    adb("shell", f"input tap {x} {y}")


def expect(what: str, isTrue: bool) -> None:
    print(f"{time.strftime('%X')} {'OK' if isTrue else 'WRONG'}: {what}", flush=True)
    if not isTrue:
        wrong.append(what)
        picture(f"wrong-{len(wrong)}")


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
    """Has its own threads, because the phone takes a computer that is silent for a minute for one that is off,
    and the test often waits for the emulator longer than that."""

    async def connect(self) -> dict:
        for _ in range(15):
            try:
                self.socket = socket.create_connection(("127.0.0.1", 6055), 10)
                self.socket.settimeout(None)
                self.messages: queue.Queue = queue.Queue()
                threading.Thread(target=self.listen, args=(self.socket, self.messages), daemon=True).start()
                threading.Thread(target=self.stay, args=(self.socket,), daemon=True).start()
                return (await self.read())["hello"]
            except OSError as e:  # like the real computer it tries again, the app may still be starting
                print(f"The computer isn't connected yet: {e}")
                await asyncio.sleep(2)
        raise Missing("The phone doesn't answer the computer")

    @staticmethod
    def listen(connection: socket.socket, messages: queue.Queue) -> None:
        with suppress(OSError, ValueError):
            for line in connection.makefile("rb"):
                messages.put(json.loads(line))
        messages.put(None)

    @staticmethod
    def stay(connection: socket.socket) -> None:
        with suppress(OSError):
            while True:
                connection.sendall(b"{}\n")
                time.sleep(20)

    def next_message(self) -> dict:
        try:
            message = self.messages.get(timeout=15)
        except queue.Empty:
            raise TimeoutError("The phone doesn't say anything to the computer") from None
        if message is None:
            raise ConnectionError("The phone closed the connection to the computer")
        return message

    async def read(self) -> dict:
        return await asyncio.to_thread(self.next_message)

    async def read_command(self) -> dict:
        while True:
            message = await self.read()
            if "do" in message:
                return message

    def send(self, **news) -> None:
        self.socket.sendall(json.dumps(news).encode() + b"\n")

    def close(self) -> None:
        with suppress(OSError):
            self.socket.shutdown(socket.SHUT_RDWR)
        self.socket.close()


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
        image = picture(f"{name}-listens")
        is_above = has_overlay() and shows_island(image)
        self.send(event.VOICE_ASSISTANT_STT_VAD_END)
        self.send(event.VOICE_ASSISTANT_STT_END, text="What is the capital of Hungary?")
        await asyncio.sleep(SLOW)
        picture(f"{name}-thinks")
        self.send(event.VOICE_ASSISTANT_TTS_START, text="Budapest, it lies on both sides of the Danube.")
        await asyncio.sleep(SLOW)
        picture(f"{name}-answers")
        self.send(event.VOICE_ASSISTANT_TTS_END, url=f"{runs.COMPUTER}/short.wav")
        self.send(event.VOICE_ASSISTANT_RUN_END)
        await self.wait("the end of the answer", self.finished.get(), 60)  # drawing holds it up without a graphics chip
        await asyncio.sleep(SLOW)
        return is_above


def has_overlay(title: str = "Assistant") -> bool:
    return bool(re.search(rf"Window #\d+ Window\{{\S+ \S+ {title}\}}", adb("shell", "dumpsys window windows")))


def opened(app: str) -> str:
    lines = [line for line in adb("shell", "dumpsys activity activities").splitlines() if "ResumedActivity" in line]
    return "\n".join(line for line in lines if app in line)


def resumed() -> str:
    return opened(APP)


def is_in_front() -> bool:
    return "hub" in resumed().lower() and "AlwaysOn" not in resumed()


def pid() -> str:
    return adb("shell", f"pidof {APP} || true").strip()


def is_awake() -> bool:
    return "mWakefulness=Awake" in adb("shell", "dumpsys power")


async def wait_for(what: str, check) -> None:
    """A slow emulator needs some time for everything."""
    for _ in range(20):
        if check():
            break
        await asyncio.sleep(1)
    expect(what, check())


def make_it_noon() -> None:
    """At night the home screen turns into thin lines after a while."""
    offset = 12 - time.gmtime().tm_hour
    adb("shell", "cmd time_zone_detector set_auto_detection_enabled false")
    adb("shell", f"cmd alarm set-timezone Etc/GMT{-offset:+d}")


def drag(*steps: tuple[int, int]) -> None:
    """Moves a finger without letting go in between, see pull_up()."""
    kinds = ["DOWN"] + ["MOVE"] * (len(steps) - 1)
    lines = [f"'{kind} {x} {y}'" for kind, (x, y) in zip(kinds, steps)] + [f"'UP {steps[-1][0]} {steps[-1][1]}'"]
    adb("shell", f"for step in {' '.join(lines)}; do input motionevent $step; done")


async def main() -> None:
    make_it_noon()
    # otherwise Android explains how to leave an app without bars, on top of the always-on display
    adb("shell", "settings put secure immersive_mode_confirmations confirmed")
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
    asked = {(LAMP, ""), (LAMP, "rgb_color"), ("switch.lamp", ""), ("weather.home", "temperature")}
    await wait_for("It asks Home Assistant for what it shows", lambda: asked <= home.wanted)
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
    await asyncio.sleep(12)  # the bars in the island move for a while
    adb("shell", "dumpsys", "gfxinfo", APP, "reset")
    await asyncio.sleep(15)
    drawn = int(re.search(r"Total frames rendered: (\d+)", adb("shell", "dumpsys", "gfxinfo", APP))[1])
    expect(f"Nothing is drawn while nothing changes ({drawn} frames in 15 seconds)", drawn < 12)

    with part("What opens"):
        hold(*find("Strip"))
        find("Relax")
        picture("light")
        close("Relax")
        hold(540, 330)
        find("Night clock")
        picture("menu")
        close("Night clock")
    with part("All apps"):
        pull_up()
        find("Search")
        picture("apps")
        drag((540, 700), (540, 900), (540, 1300), (540, 1800))
        await wait_for("The apps can be pulled down again", lambda: not look_for("Search"))
        pull_up()
        tap("Search")
        adb("shell", "input text clo")
        await asyncio.sleep(SLOW)
        picture("apps-search")
        adb("shell", "input keyevent ENTER")
        await wait_for("The first app that was found opens", lambda: "ResumedActivity" in opened(CLOCK))
        adb("shell", "input keyevent HOME")
        await wait_for("The home button closes it", lambda: is_in_front() and not look_for("Search"))
        hold(*find("Settings"))
        find("App info")
        picture("app-menu")
        close("App info")
        tap("Settings")
        await wait_for("An app opens from its icon", lambda: not is_in_front())
        adb("shell", "input keyevent HOME")
        await wait_for("And the home screen comes back", is_in_front)

    with part("The assistant"):
        await home.talk("home")

    with part("The island"):
        timer = VoiceAssistantTimerEventType.VOICE_ASSISTANT_TIMER_STARTED
        home.client.send_voice_assistant_timer_event(timer, "1", "Tea", 420, 400, True)
        await asyncio.sleep(SLOW)
        picture("island")
        tap("Island")
        await asyncio.sleep(2)
        adb("shell", "input tap 540 319")  # looking for the button takes longer than the island stays open
        command = await computer.read_command()
        expect("The computer pauses the song", command == {"do": "pause"})
        picture("island-song")
        await asyncio.sleep(9)
        tap("Timer")
        await asyncio.sleep(2)
        picture("island-timer")

    with part("Songs of this phone"):
        adb("shell", f"cmd notification allow_listener {APP}/com.example.ava.hub.SongListener")
        await wait_for("The app may see what plays on this phone", lambda: "ServiceRecord" in adb(
            "shell", "dumpsys", "activity", "services", f"{APP}/com.example.ava.hub.SongListener"))
        await asyncio.sleep(2)
        expect("The home screen goes on", is_in_front())

    with part("Always-on display"):
        adb("shell", "input keyevent POWER")
        await wait_for("The home screen stays as lines when the screen is turned off", lambda: "AlwaysOn" in resumed() and is_awake())
        await asyncio.sleep(SLOW)
        picture("always-on")
        await home.talk("always-on")
        adb("shell", "input keyevent POWER")
        await wait_for("The power button shows everything again", lambda: is_in_front() and is_awake())
        await asyncio.sleep(3)
        expect("And it stays like that", is_in_front() and is_awake())
        adb("shell", "input keyevent POWER")
        await wait_for("The lines are back", lambda: "AlwaysOn" in resumed() and is_awake())
        await asyncio.sleep(SLOW)
        adb("shell", "input tap 540 1200")
        await wait_for("A tap shows everything again", lambda: is_in_front() and is_awake())
        tap("Desk Lamp")
        command = await computer.read_command()
        expect("It can be used at once", command["id"] == "switch.lamp")

    with part("Lock screen with a code"):
        adb("shell", "locksettings set-pin 1234")
        try:
            adb("shell", "input keyevent POWER")
            await wait_for("The lines are there on a phone with a code", lambda: "AlwaysOn" in resumed() and is_awake())
            await asyncio.sleep(SLOW)
            adb("shell", "input tap 540 1200")
            find("Swipe up to unlock")
            picture("locked")
            tap("Desk Lamp")
            command = await computer.read_command()
            expect("Lamps work on a locked phone", command["id"] == "switch.lamp")
            expect("It is still locked", "AlwaysOn" in resumed())
            pull_up()
            await asyncio.sleep(SLOW)
            picture("code")
            adb("shell", "input text 1234")
            adb("shell", "input keyevent ENTER")
            await wait_for("The code opens the home screen", lambda: is_in_front() and is_awake())
            adb("shell", OPEN_CLOCK)
            await wait_for("Another app is open before the screen goes off", lambda: not is_in_front())
        finally:
            adb("shell", "locksettings clear --old 1234")
        adb("shell", "input keyevent POWER")
        await wait_for("The lines come above another app too", lambda: "AlwaysOn" in resumed() and is_awake())
        await asyncio.sleep(SLOW)
        adb("shell", "input tap 540 1200")
        await wait_for("The other app comes back", lambda: "ResumedActivity" in opened(CLOCK) and is_awake())
        adb("shell", "input keyevent HOME")
        await wait_for("The home button still works", is_in_front)

    with part("Above another app"):
        # not the settings, which hide everything that apps show above them
        adb("shell", f"pm grant {CLOCK} android.permission.POST_NOTIFICATIONS || true")
        adb("shell", OPEN_CLOCK)
        await wait_for("Another app is open", lambda: not is_in_front())
        computer.send(media=STATE["media"])
        await wait_for("The island is above the other app", lambda: shows_island(picture("app-island")))
        adb("shell", "am start -a android.media.action.STILL_IMAGE_CAMERA")
        await asyncio.sleep(8)
        top = picture("app-fills-screen").crop((250, 20, 900, 110))
        expect("The island hides while an app fills the screen", max(high for _, high in top.getextrema()) < 90)
        adb("shell", OPEN_CLOCK)
        await wait_for("The island is there again", lambda: shows_island(picture("app-island-again")))
        expect("The assistant is above the other app", await home.talk("app"))
        await wait_for("Nothing is left above the other app", lambda: not has_overlay())

    with part("Without the computer"):
        computer.close()
        adb("shell", "input keyevent HOME")
        await wait_for("No island is left above the home screen", lambda: not has_overlay("Island"))
        while not home.events.empty():
            home.events.get_nowait()
        tap("Desk Lamp")
        event = await asyncio.wait_for(home.events.get(), 15)
        expect("Home Assistant is told instead", event.is_event and event.service == "esphome.room_assistant_hub"
               and event.data == {"action": "turn_off", "entity_id": "switch.lamp"})
        picture("without-computer")
        await home.client.disconnect()

    with part("It comes back"):
        old = pid()
        adb("shell", f"kill -9 {old}")
        await asyncio.sleep(6)
        await wait_for("The home screen is back after a crash", lambda: is_in_front() and pid() not in ("", old))
        new = pid()
        await asyncio.sleep(5)
        hello = await computer.connect()
        expect("It still has the wallpaper", hello["wallpaper"] == "test1")
        await asyncio.sleep(5)
        picture("after-crash")
        expect("It doesn't crash again", pid() == new)
        computer.close()
    if wrong:
        raise SystemExit("Wrong: " + ", ".join(wrong))


sys.stdout.reconfigure(line_buffering=True)
asyncio.run(main())
