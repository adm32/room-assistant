"""Connects to the app on localhost like Home Assistant does, and checks the lights of two LED strips,
the "Gemini" wake word and the settings. With --update, only checks that it finds an update.
--released is for the released version without these settings, --kept checks that "Gemini" is still the
wake word after that was upgraded, --outdated expects a new version and --killed that the
app was killed before."""

import asyncio
import sys
import time

from aioesphomeapi import (APIClient, ButtonInfo, LightInfo, SelectInfo, TextSensorInfo, UpdateCommand,
                           UpdateInfo)

TIMEOUT = 90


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


async def check_settings(client: APIClient, entities: list, states: dict) -> None:
    """The settings can be changed without touching the phone."""
    selects = {entity.name: entity for entity in entities if isinstance(entity, SelectInfo)}
    print("Settings:", {name: states[entity.key].state for name, entity in selects.items()})
    assert list(selects) == ["Wake Word Sensitivity", "Microphone Mode"]
    for name, option in (("Wake Word Sensitivity", "Very high"), ("Microphone Mode", "Camcorder"),
                         ("Wake Word Sensitivity", "High"), ("Microphone Mode", "Voice Recognition")):
        client.select_command(selects[name].key, option)
        await asyncio.sleep(2)
        assert states[selects[name].key].state == option
    [update] = [entity for entity in entities if isinstance(entity, UpdateInfo)]
    [problem] = [entity for entity in entities if isinstance(entity, TextSensorInfo)]
    print("Last problem:", states[problem.key].state)
    assert ("Stopped by signal 9" in states[problem.key].state) == ("--killed" in sys.argv)
    is_outdated = states[update.key].current_version != states[update.key].latest_version
    assert is_outdated == ("--outdated" in sys.argv)


async def main() -> None:
    client = await connect()
    info = await client.device_info()
    entities, _ = await client.list_entities_services()
    print(info.name, [entity.name for entity in entities])
    lights = [entity for entity in entities if isinstance(entity, LightInfo)]
    assert [light.name for light in lights] == ["LED Strip", "LED Strip 2"]
    # The TV remote's buttons need an infrared sender, which emulators don't have
    assert not [entity for entity in entities if isinstance(entity, ButtonInfo)]

    states = {}
    client.subscribe_states(lambda state: states.update({state.key: state}))
    await asyncio.sleep(1)
    first, second = (light.key for light in lights)
    client.light_command(second, state=True, brightness=0.5, rgb=(1.0, 0.0, 0.0), color_brightness=1.0)
    await asyncio.sleep(1)
    print("Lights:", states[first], states[second])
    assert not states[first].state
    assert states[second].state and states[second].brightness == 0.5
    assert (states[second].red, states[second].green, states[second].blue) == (1.0, 0.0, 0.0)

    if "--released" not in sys.argv:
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
