import asyncio
import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect
import bridge as b
import translate


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setenv("RELAY_TOKEN", "q" * 40)
    with TestClient(b.app) as client:
        yield client


headers = {"authorization": "Bearer " + "q" * 40}


def test_sim_auth(client):
    with pytest.raises(WebSocketDisconnect):
        with client.websocket_connect("/sim"):
            pass


def test_sim_audio(client, monkeypatch):
    async def listen(s, lang):
        raw = await s.buffers[lang].get()
        await s.p.send_json({"lang": lang, "bytes": len(raw)})

    async def stream(self, text):
        assert text == "Hello"
        yield bytes([255]) * 160

    monkeypatch.setattr(translate, "listen", listen)
    monkeypatch.setattr(b.VoiceCloneTTSProvider, "stream", stream)
    with client.websocket_connect("/sim", headers=headers) as p:
        p.send_json(
            dict(mode="voice", deepgram="mock", openai="mock", provider="local")
        )
        assert p.receive_json() == {"state": "live"}
        for i, lang in enumerate(["en", "ru"]):
            p.send_bytes(bytes([i]) + bytes(640))
            assert p.receive_json() == {"lang": lang, "bytes": 640}
        p.send_json(dict(text="Hello", lang="en"))
        assert p.receive_json()["en"] == "Hello"
        assert p.receive_bytes() == bytes(640)
        p.send_json({"end": True})
        assert p.receive_json()["state"] == "ended"
    assert not b.sessions


def test_sim_text_blocks_mic(client, monkeypatch):
    async def wait(s, lang):
        await asyncio.sleep(30)

    monkeypatch.setattr(translate, "listen", wait)
    with client.websocket_connect("/sim", headers=headers) as p:
        p.send_json(dict(mode="text", deepgram="mock", openai="mock"))
        assert p.receive_json()["state"] == "live"
        p.send_bytes(b"\1" + bytes(640))
        with pytest.raises(WebSocketDisconnect):
            p.receive_json()
