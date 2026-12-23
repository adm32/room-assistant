"""Connects to the app on localhost like Home Assistant does, and checks the LED strip light."""

import asyncio
import time

from aioesphomeapi import APIClient, LightInfo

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


async def main() -> None:
    client = await connect()
    info = await client.device_info()
    entities, _ = await client.list_entities_services()
    print(info.name, [entity.name for entity in entities])
    light = next(entity for entity in entities if isinstance(entity, LightInfo))

    states = []
    client.subscribe_states(lambda state: states.append(state) if state.key == light.key else None)
    await asyncio.sleep(1)
    client.light_command(light.key, state=True, brightness=0.5, rgb=(1.0, 0.0, 0.0), color_brightness=1.0)
    await asyncio.sleep(1)
    print("Light:", states[-1])
    assert states[-1].state and states[-1].brightness == 0.5
    assert (states[-1].red, states[-1].green, states[-1].blue) == (1.0, 0.0, 0.0)
    await client.disconnect()


asyncio.run(main())
