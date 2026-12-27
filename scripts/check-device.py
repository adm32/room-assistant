"""Connects to the app on localhost like Home Assistant does, and checks the lights of two LED strips,
the "Gemini" wake word and the settings. With --update, only checks that it finds an update.
--released is for the released version without these settings, --kept checks that "Gemini" is still the
wake word after that was upgraded, --outdated allows a new version, --killed that the app was killed
before and --commanded that the lights were switched before."""

import asyncio
import json
import subprocess
import sys
import time

from aioesphomeapi import (APIClient, LightInfo, SelectInfo, TextSensorInfo, UpdateCommand,
                           UpdateInfo)

TIMEOUT = 90
LED_SETTINGS = "/data/data/io.github.adm32.roomassistant/files/datastore/led_settings.json"


async def connect() -> APIClient:
    deadline = time.monotonic() + TIMEOUT
    while True:
        client = APIClient("127.0.0.1", 6053, None)
        try:
            await client.connect(login=True)
            return client
        except Exception as error:
            if time.monotonic() > deadline:
                raise
            print(f"Waiting for the app: {error}")
            await asyncio.sleep(3)


async def ignore(*_) -> None:
    pass


async def check_remembered(brightness: float) -> None:
    """The app saves what the second strip should show, before it gives up looking for the strip."""
    for _ in range(40):
        saved = subprocess.run(["adb", "shell", "cat", LED_SETTINGS], capture_output=True, text=True).stdout
        state = json.loads(saved)["strips"][1].get("lastState", {})
        if state.get("on") and state.get("brightness") == brightness:
            print("Remembered:", state)
            return
        await asyncio.sleep(0.1)
    raise AssertionError(f"Not remembered: {saved}")


async def check_settings(client: APIClient, entities: list, states: dict) -> None:
    """The settings can be changed without touching the phone."""
    selects = {entity.name: entity for entity in entities if isinstance(entity, SelectInfo)}
    print("Settings:", {name: states[entity.key].state for name, entity in selects.items()})
    assert list(selects) == ["Wake Word Sensitivity", "Microphone Mode"]
    for name, option in (("Wake Word Sensitivity", "Very high"), ("Microphone Mode", "Camcorder"),
                         ("Wake Word Sensitivity", "Low"), ("Wake Word Sensitivity", "High"),
                         ("Microphone Mode", "Voice Recognition")):
        client.select_command(selects[name].key, option)
        await asyncio.sleep(2)
        assert states[selects[name].key].state == option
    [update] = [entity for entity in entities if isinstance(entity, UpdateInfo)]
    [problem] = [entity for entity in entities if isinstance(entity, TextSensorInfo)]
    print("Last problem:", states[problem.key].state)
    assert ("Stopped by signal 9" in states[problem.key].state) == ("--killed" in sys.argv)
    if "--outdated" not in sys.argv:
        assert states[update.key].current_version == states[update.key].latest_version


async def main() -> None:
    client = await connect()
    info = await client.device_info()
    entities, _ = await client.list_entities_services()
    print(info.name, [entity.name for entity in entities])
    lights = [entity for entity in entities if isinstance(entity, LightInfo)]
    assert [light.name for light in lights] == ["LED Strip", "LED Strip 2"]

    states = {}
    client.subscribe_states(lambda state: states.update({state.key: state}))
    await asyncio.sleep(1)
    first, second = (light.key for light in lights)
    print("Light at the start:", states[first])
    if "--released" in sys.argv:
        assert not states[first].state
    elif "--commanded" not in sys.argv:  # What device-test.sh wrote into the settings
        assert states[first].state and states[first].brightness == 0.25
        assert (states[first].red, states[first].green, states[first].blue) == (1.0, 0.5, 0.0)
    client.light_command(second, state=True, brightness=0.5, rgb=(1.0, 0.0, 0.0), color_brightness=1.0)
    await asyncio.sleep(0.5)
    print("Lights:", states[first], states[second])
    assert states[second].state and states[second].brightness == 0.5
    assert (states[second].red, states[second].green, states[second].blue) == (1.0, 0.0, 0.0)

    if "--released" not in sys.argv:
        await check_remembered(0.5)
        await check_settings(client, entities, states)

    # Switching to "Gemini" makes the app load the model that was trained for it
    client.subscribe_voice_assistant(handle_start=ignore, handle_stop=ignore)  # The app only answers after this
    voice = await client.get_voice_assistant_configuration(10)
    print("Wake words:", [word.wake_word for word in voice.available_wake_words], voice.active_wake_words)
    assert "gemini" in [word.id for word in voice.available_wake_words]
    if "--kept" in sys.argv:
        assert list(voice.active_wake_words) == ["gemini"]
    await client.set_voice_assistant_configuration(["gemini"])
    await asyncio.sleep(5)
    voice = await client.get_voice_assistant_configuration(10)
    assert list(voice.active_wake_words) == ["gemini"]
    await client.disconnect()


async def find_update() -> None:
    client = await connect()
    entities, _ = await client.list_entities_services()
    [update] = [entity for entity in entities if isinstance(entity, UpdateInfo)]
    found = asyncio.Event()

    def on_state(state) -> None:
        if state.key == update.key and state.latest_version != state.current_version:
            print("Found", state)
            found.set()

    client.subscribe_states(on_state)
    client.update_command(update.key, UpdateCommand.CHECK)
    await asyncio.wait_for(found.wait(), 30)
    await client.disconnect()


asyncio.run(find_update() if "--update" in sys.argv else main())
