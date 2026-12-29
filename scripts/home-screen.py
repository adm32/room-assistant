"""Uses the home screen of the app on an emulator like its owner does. This script plays the computer that
sends what the home screen shows, and Home Assistant. Leaves pictures in device-test/. Needs Pillow."""

import asyncio
import base64
import hashlib
import hmac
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
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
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
        adb("shell", "wm dismiss-keyguard")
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

    async def read_with(self, name: str) -> dict:
        while True:
            message = await self.read()
            if name in message:
                return message

    async def read_command(self) -> dict:
        return await self.read_with("do")

    def send(self, **news) -> None:
        self.socket.sendall(json.dumps(news).encode() + b"\n")

    def close(self) -> None:
        with suppress(OSError):
            self.socket.shutdown(socket.SHUT_RDWR)
        self.socket.close()


class Mouse:
    """The computer's half of the secret, see MouseSecret.kt."""

    def __init__(self, asked: dict) -> None:
        phone = base64.b64decode(asked["key"])
        own = ec.generate_private_key(ec.SECP256R1())
        numbers = own.public_key().public_numbers()
        self.key = numbers.x.to_bytes(32, "big") + numbers.y.to_bytes(32, "big")
        self.salt = bytes(range(16))
        point = ec.EllipticCurvePublicNumbers(
            int.from_bytes(phone[:32], "big"), int.from_bytes(phone[32:], "big"), ec.SECP256R1()).public_key()
        self.secret = hashlib.sha256(own.exchange(ec.ECDH(), point)).digest()
        self.salts = base64.b64decode(asked["salt"]) + self.salt
        number = int.from_bytes(hashlib.sha256(phone + self.key).digest()[:4], "big") % 1000000
        self.code = f"{number // 1000:03} {number % 1000:03}"

    def answer(self, state: str) -> dict:
        return {"state": state, "key": base64.b64encode(self.key).decode(), "salt": base64.b64encode(self.salt).decode(),
                "name": "DESK"}

    def open(self, message: dict) -> list:
        box = base64.b64decode(message["x"])
        signature = hmac.digest(hmac.digest(self.secret, b"sign" + self.salts, "sha256"), box[:-16], "sha256")
        assert signature[:16] == box[-16:], "the signature is wrong"
        lock = hmac.digest(self.secret, b"lock" + self.salts, "sha256")
        words = Cipher(algorithms.AES(lock), modes.CBC(box[8:24])).decryptor().update(box[24:-16])
        return json.loads(words[:-words[-1]])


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


class Elsewhere:
    """Home Assistant answers from a thread of its own. The app takes one that is silent for a while for one that is
    gone, and this script often waits for the emulator longer than that."""

    def __init__(self) -> None:
        self.loop = asyncio.new_event_loop()
        threading.Thread(target=self.loop.run_forever, daemon=True).start()

    async def run(self, what):
        return await asyncio.wrap_future(asyncio.run_coroutine_threadsafe(what, self.loop))

    def do(self, what, *data) -> None:
        self.loop.call_soon_threadsafe(what, *data)


class HomeAssistant(runs.Home):
    """Also has a lamp, batteries and the weather, and an automation for what is tapped."""

    async def connect(self) -> None:
        await super().connect()
        self.wanted: set[tuple[str, str]] = set()
        self.events: asyncio.Queue[HomeassistantServiceCall] = asyncio.Queue()
        self.client.subscribe_home_assistant_states(lambda entity, attribute: self.wanted.add((entity, attribute or "")))
        self.client.subscribe_service_calls(self.events.put_nowait)

    async def next_event(self) -> HomeassistantServiceCall:
        return await asyncio.wait_for(self.events.get(), 15)

    def forget_events(self) -> None:
        while not self.events.empty():
            self.events.get_nowait()

    async def talk(self, name: str) -> bool:
        """Takes a picture of each part of a command, and says if something was above the other apps."""
        event = runs.Event
        await self.ask()
        self.send(event.VOICE_ASSISTANT_RUN_START, url=f"{runs.COMPUTER}/long.wav")
        self.send(event.VOICE_ASSISTANT_STT_START)
        await asyncio.sleep(SLOW)
        image = await asyncio.to_thread(picture, f"{name}-listens")
        is_above = await asyncio.to_thread(has_overlay) and shows_island(image)
        self.send(event.VOICE_ASSISTANT_STT_VAD_END)
        self.send(event.VOICE_ASSISTANT_STT_END, text="What is the capital of Hungary?")
        await asyncio.sleep(SLOW)
        await asyncio.to_thread(picture, f"{name}-thinks")
        self.send(event.VOICE_ASSISTANT_TTS_START, text="Budapest, it lies on both sides of the Danube.")
        await asyncio.sleep(SLOW)
        await asyncio.to_thread(picture, f"{name}-answers")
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
    elsewhere = Elsewhere()
    home = HomeAssistant()
    await elsewhere.run(home.connect())

    def say(entity: str, state: str, attribute: str = "") -> None:
        elsewhere.do(home.client.send_home_assistant_state, entity, attribute, state)

    asked = {(LAMP, ""), (LAMP, "rgb_color"), ("switch.lamp", ""), ("weather.home", "temperature")}
    await wait_for("It asks Home Assistant for what it shows", lambda: asked <= home.wanted)
    say(LAMP, "on")
    say(LAMP, "(255, 120, 0)", "rgb_color")
    say("weather.home", "3.4", "temperature")
    say("sensor.phone_battery_level", "61")
    await asyncio.sleep(3)
    picture("full")
    with part("The menu"):
        hold(540, 330)
        find("Night clock")
        picture("menu")
        tap("Turn the pages")  # or what this test looks for is on another page
        close("Night clock")
        for _ in range(4):
            if look_for("Desk Lamp"):
                break
            drag((900, 1200), (700, 1200), (400, 1200), (150, 1200))
            await asyncio.sleep(SLOW)

    tap("Desk Lamp")
    command = await computer.read_command()
    expect("The computer is told about a tapped lamp", command == {"do": "turn_on", "id": "switch.lamp"})
    say("switch.lamp", "on")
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
        expect("No keyboard is left on the home screen", "mInputShown=false" in adb("shell", "dumpsys input_method"))
        hold(*find("Settings"))
        find("App info")
        picture("app-menu")
        close("App info")
        tap("Settings")
        await wait_for("An app opens from its icon", lambda: not is_in_front())
        adb("shell", "input keyevent HOME")
        await wait_for("And the home screen comes back", is_in_front)

    with part("The assistant"):
        await elsewhere.run(home.talk("home"))

    with part("The island"):
        timer = VoiceAssistantTimerEventType.VOICE_ASSISTANT_TIMER_STARTED
        elsewhere.do(home.client.send_voice_assistant_timer_event, timer, "1", "Tea", 420, 400, True)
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
        await elsewhere.run(home.talk("always-on"))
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
            x, y = find("Desk Lamp")
            # looking for things can take longer than a locked phone stays lit, so this is a touch where nothing is
            adb("shell", "input tap 1012 1940")
            await asyncio.sleep(SLOW)
            adb("shell", f"input tap {x} {y}")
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
        expect("The assistant is above the other app", await elsewhere.run(home.talk("app")))
        await wait_for("Nothing is left above the other app", lambda: not has_overlay())

    with part("The trackpad"):
        launcher = "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
        activity = f"{APP}/com.example.ava.hub.MouseActivity"
        offered = lambda: "MouseActivity" in adb("shell", f"cmd package query-activities --brief {launcher}")
        expect("It isn't among the apps before a computer wants it", not offered())
        computer.send(takesMouse=True, starts="button.pc")
        await wait_for("It is an app then", offered)
        adb("shell", f"am start {launcher} -n {activity}")
        mouse = Mouse((await computer.read_with("mouse"))["mouse"])
        computer.send(mouse=mouse.answer("asking"))
        find(mouse.code)
        picture("mouse-asks")
        computer.send(mouse=mouse.answer("on"), volume={"level": 40, "isMuted": False})
        find("Left")
        await asyncio.sleep(SLOW)
        drag((300, 900), (340, 940), (420, 1020), (520, 1100), (620, 1180))
        moved = mouse.open(await computer.read_with("x"))
        expect(f"The pointer moves with the finger: {moved}", moved[0]["m"][0] > 0 and moved[0]["m"][1] > 0)
        tap("Sound")
        find("Volume")
        picture("mouse-sound")
        tap("Keyboard")
        await wait_for("The phone's keyboard comes too", lambda: "mInputShown=true" in adb("shell", "dumpsys input_method"))
        await asyncio.sleep(SLOW)
        adb("shell", "input text hi")
        written = ""
        while "hi" not in written:
            written += "".join(touch.get("t", "") for touch in mouse.open(await computer.read_with("x")))
        expect("What is typed arrives", True)
        picture("mouse-keyboard")
        adb("shell", "input keyevent HOME")
        await wait_for("The home screen is there again", is_in_front)
        expect("The computer is told that it is over", (await computer.read_with("mouse"))["mouse"] == {"off": True})

    with part("Without the computer"):
        computer.close()
        adb("shell", "input keyevent HOME")
        await wait_for("No island is left above the home screen", lambda: not has_overlay("Island"))
        elsewhere.do(home.forget_events)
        tap("Desk Lamp")
        event = await elsewhere.run(home.next_event())
        expect("Home Assistant is told instead", event.is_event and event.service == "esphome.room_assistant_hub"
               and event.data == {"action": "turn_off", "entity_id": "switch.lamp"})
        picture("without-computer")
        await elsewhere.run(home.client.disconnect())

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
