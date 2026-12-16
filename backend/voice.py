import os, re, httpx
from typing import Protocol


class Speaker(Protocol):
    def stream(self, text, language="en"): ...


class Mimvox:
    def __init__(self, h, c, url):
        self.h, self.c, self.url = h, c, url
        self.timeout = (
            0.75
            if c.get("provider") == "auto"
            else float(os.getenv("LOCAL_TIMEOUT", "45"))
        )

    async def stream(self, text, language="en"):
        headers = (
            {"Authorization": "Bearer " + self.c["local"]}
            if self.c.get("local")
            else {}
        )
        r = await self.h.post(
            self.url + "/v1/audio/speech",
            headers=headers,
            json=dict(
                voice=os.getenv("PROFILE", "my-voice"),
                model=os.getenv("MODEL", "mimvox"),
                input=text,
                language=language,
                response_format="pcm",
            ),
            timeout=self.timeout,
        )
        r.raise_for_status()
        if not r.content or len(r.content) % 2:
            raise ValueError("PCM")
        from bridge import encode

        yield encode(r.content, 24000)


class Eleven:
    def __init__(self, h, c):
        self.h, self.c = h, c

    async def stream(self, text, language="en"):
        v = self.c["voice"]
        if not re.fullmatch("[a-zA-Z0-9_-]+", v):
            raise ValueError("voice")
        async with self.h.stream(
            "POST",
            f"https://api.elevenlabs.io/v1/text-to-speech/{v}/stream",
            params=dict(output_format="ulaw_8000"),
            headers={"xi-api-key": self.c["eleven"]},
            json=dict(text=text, model_id="eleven_flash_v2_5"),
        ) as r:
            r.raise_for_status()
            async for chunk in r.aiter_bytes():
                yield chunk


class VoiceCloneTTSProvider:
    def __init__(self, h, c, url=None):
        self.mode = c.get("provider", "local")
        self.local = Mimvox(
            h, c, url or os.getenv("LOCAL_URL", "http://127.0.0.1:8765")
        )
        self.cloud = Eleven(h, c)

    async def stream(self, text, language="en"):
        for line in re.split(r"(?<=[.!?;])\s+|\n+", text.strip()):
            if not line:
                continue
            if self.mode != "cloud":
                sent = False
                try:
                    async for audio in self.local.stream(line, language):
                        sent = True
                        yield audio
                    continue
                except (httpx.HTTPError, ValueError):
                    if sent or self.mode != "auto":
                        raise
            async for audio in self.cloud.stream(line, language):
                yield audio
