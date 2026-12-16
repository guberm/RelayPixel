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


def test_direction_mapping():
    assert translate.target_lang("en") == "ru"
    assert translate.target_lang("ru") == "en"


def test_sim_audio(client, monkeypatch):
    seen = {}

    async def listen(s, channel):
        seen[channel] = (s.my_lang, s.other_lang)
        raw = await s.buffers[channel].get()
        await s.p.send_json({"channel": channel, "bytes": len(raw)})

    async def stream(self, text, language="en"):
        seen["tts"] = language
        yield bytes([255]) * 160

    async def fake_translate(s, text, target):
        return target + ":" + text

    monkeypatch.setattr(translate, "translate", fake_translate)
    monkeypatch.setattr(translate, "listen", listen)
    monkeypatch.setattr(b.VoiceCloneTTSProvider, "stream", stream)
    with client.websocket_connect("/sim", headers=headers) as p:
        p.send_json(
            dict(
                mode="voice",
                deepgram="mock",
                openai="mock",
                provider="local",
                my_lang="ru",
                other_lang="en",
            )
        )
        assert p.receive_json() == {"state": "live"}
        p.send_bytes(b"\0" + bytes(640))
        p.send_bytes(b"\1" + bytes(640))
        replies = {p.receive_json()["channel"]: True for _ in range(2)}
        assert replies == {"other": True, "me": True}
        assert seen["other"] == ("ru", "en") and seen["me"] == ("ru", "en")
        p.send_json(dict(text="Hello", lang="en"))
        cap = p.receive_json()
        assert cap["original"] == "Hello" and cap["translated"] == "Russian:Hello"
        assert cap["source"] == "en" and cap["target"] == "ru" and cap["en"] == "Hello" and cap["ru"] == "Russian:Hello"
        assert seen["tts"] == "ru"
        assert p.receive_bytes() == bytes(640)
        p.send_json(dict(text="Привет", lang="ru"))
        cap = p.receive_json()
        assert cap["original"] == "Привет" and cap["translated"] == "English:Привет"
        assert cap["en"] == "English:Привет" and cap["ru"] == "Привет" and seen["tts"] == "en"
        assert p.receive_bytes() == bytes(640)
        p.send_json({"end": True})
        assert p.receive_json()["state"] == "ended"
    assert not b.sessions


def test_sim_language_validation(client):
    with client.websocket_connect("/sim", headers=headers) as p:
        p.send_json(
            dict(
                mode="voice",
                deepgram="mock",
                openai="mock",
                my_lang="de",
                other_lang="en",
            )
        )
        with pytest.raises(WebSocketDisconnect):
            p.receive_json()


def test_sim_text_blocks_mic(client, monkeypatch):
    async def wait(s, channel):
        await asyncio.sleep(30)

    monkeypatch.setattr(translate, "listen", wait)
    with client.websocket_connect("/sim", headers=headers) as p:
        p.send_json(dict(mode="text", deepgram="mock", openai="mock"))
        assert p.receive_json()["state"] == "live"
        p.send_bytes(b"\1" + bytes(640))
        with pytest.raises(WebSocketDisconnect):
            p.receive_json()