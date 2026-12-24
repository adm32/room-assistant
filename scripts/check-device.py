"""Connects to the app on localhost like Home Assistant does, and checks the lights of two LED strips
and the "Gemini" wake word."""

import asyncio
import time

from aioesphomeapi import APIClient, ButtonInfo, LightInfo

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

    # Switching to "Gemini" makes the app load the model that was trained for it
    client.subscribe_voice_assistant(handle_start=ignore, handle_stop=ignore)  # The app only answers after this
    voice = await client.get_voice_assistant_configuration(10)
    print("Wake words:", [word.wake_word for word in voice.available_wake_words], voice.active_wake_words)
    assert "gemini" in [word.id for word in voice.available_wake_words]
    await client.set_voice_assistant_configuration(["gemini"])
    await asyncio.sleep(5)
    voice = await client.get_voice_assistant_configuration(10)
    assert list(voice.active_wake_words) == ["gemini"]
    await client.disconnect()


asyncio.run(main())
