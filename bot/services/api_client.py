import os

import aiohttp

API_URL = os.getenv("API_URL", "http://localhost:4000")


async def _error_message(resp: aiohttp.ClientResponse) -> str:
    """Reads the backend error body, {"error": "..."}, falling back to the raw text."""
    try:
        body = await resp.json(content_type=None)
    except (aiohttp.ContentTypeError, ValueError):
        return await resp.text()
    if isinstance(body, dict) and isinstance(body.get("error"), str):
        return body["error"]
    return str(body)


class ApiClient:
    def __init__(self) -> None:
        self.base_url = API_URL

    async def add_player(self, brawlhalla_id: int | None = None, steam_id: int | None = None) -> dict:
        """Tracks a player by exactly one of its Brawlhalla ID or Steam ID."""
        if (brawlhalla_id is None) == (steam_id is None):
            raise ValueError("Provide exactly one of brawlhalla_id or steam_id")
        payload = {"brawlhallaId": brawlhalla_id} if brawlhalla_id is not None else {"steamId": steam_id}

        async with aiohttp.ClientSession() as session:
            async with session.post(f"{self.base_url}/players", json=payload) as resp:
                if resp.status in (200, 201):
                    return {"success": True, "status": resp.status, "data": await resp.json()}
                message = await _error_message(resp)
                if resp.status == 404:
                    return {"success": False, "error": "not_found", "message": message}
                elif resp.status == 503:
                    return {"success": False, "error": "unavailable", "message": message}
                elif resp.status == 400:
                    return {"success": False, "error": "bad_request", "message": message}
                return {"success": False, "error": "unknown", "message": message}

    async def remove_player(self, brawlhalla_id: int) -> dict:
        async with aiohttp.ClientSession() as session:
            async with session.delete(f"{self.base_url}/players/{brawlhalla_id}") as resp:
                if resp.status == 204:
                    return {"success": True}
                message = await _error_message(resp)
                if resp.status == 404:
                    return {"success": False, "error": "not_found", "message": message}
                return {"success": False, "error": "unknown", "message": message}

    async def get_player_stats(self, brawlhalla_id: int, period: str = "7d") -> dict:
        async with aiohttp.ClientSession() as session:
            async with session.get(
                f"{self.base_url}/players/{brawlhalla_id}/stats",
                params={"period": period},
            ) as resp:
                if resp.status == 200:
                    return {"success": True, "data": await resp.json()}
                elif resp.status == 204:
                    return {"success": False, "error": "no_snapshots"}
                message = await _error_message(resp)
                if resp.status == 404:
                    return {"success": False, "error": "not_found", "message": message}
                return {"success": False, "error": "unknown", "message": message}


MAX_BRAWLHALLA_ID = 2**31 - 1  # The backend stores Brawlhalla IDs as a 32-bit INT.


def parse_brawlhalla_id(value: str) -> int | None:
    """Returns the Brawlhalla ID as an int, or None if it is not a valid one."""
    value = value.strip()
    if not value.isdigit():
        return None
    number = int(value)
    return number if 0 < number <= MAX_BRAWLHALLA_ID else None
