import pytest, struct, asyncio
import bridge as b


def test_audio():
    raw = struct.pack("<320h", *([1200] * 320))
    ul = b.encode(raw, 16000)
    assert len(ul) == 160 and b.encode(bytes(960), 24000) == b"\xff" * 160
    assert abs(struct.unpack("<h", b.decode(ul)[:2])[0] - 1200) < 40
    assert len(b.decode(ul)) == 640


def test_control():
    c = b.Call()
    with pytest.raises(ValueError):
        c.key("1")
    c.start("MZ1")
    for key in "0123456789*#":
        assert c.key(key) == dict(event="dtmf", streamSid="MZ1", dtmf={"digits": key})
    with pytest.raises(ValueError):
        c.key("w")
    c.end()
    with pytest.raises(ValueError):
        c.start("MZ2")


def test_local_then_cloud():
    import httpx

    seen = []

    def handle(r):
        seen.append(r.url.host)
        if r.url.host == "localhost":
            return httpx.Response(503)
        assert r.url.params["output_format"] == "ulaw_8000"
        return httpx.Response(200, content=bytes(160))

    async def go():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as h:
            t = b.VoiceCloneTTSProvider(
                h,
                dict(voice="demo", eleven="dummy", provider="auto"),
                "http://localhost",
            )
            return [x async for x in t.stream("Hello.")]

    assert asyncio.run(go()) == [bytes(160)]
    assert seen == ["localhost", "api.elevenlabs.io"]


def test_ws(monkeypatch):
    from fastapi.testclient import TestClient
    from twilio.request_validator import RequestValidator
    import base64

    monkeypatch.setenv("RELAY_TOKEN", "a" * 36)
    monkeypatch.setenv("PUBLIC_HOST", "test.example")
    calls = []

    async def rest(c, **kw):
        calls.append(kw)
        return "CA1"

    monkeypatch.setattr(b, "rest", rest)
    with TestClient(b.app) as client:
        with client.websocket_connect(
            "/phone", headers={"authorization": "Bearer " + "a" * 36}
        ) as p:
            p.send_json(
                dict(
                    to="+1" + "800" + "5550101",
                    caller="+1" + "416" + "5550123",
                    account="AC" + "1" * 32,
                    auth="dummy",
                    mode="ivr",
                )
            )
            assert p.receive_json()["state"] == "dialing"
            path = "/media/" + next(iter(b.sessions))
            sig = RequestValidator("dummy").compute_signature(
                "https://test.example" + path, {}
            )
            with client.websocket_connect(
                path, headers={"x-twilio-signature": sig}
            ) as m:
                m.send_json(dict(event="connected"))
                m.send_json(
                    dict(event="start", start=dict(callSid="CA1", streamSid="MZ1"))
                )
                assert p.receive_json()["state"] == "live"
                p.send_json(dict(key="#"))
                assert m.receive_json()["dtmf"] == {"digits": "#"}
                m.send_json(
                    dict(
                        event="media",
                        media=dict(payload=base64.b64encode(bytes(160)).decode()),
                    )
                )
                assert len(p.receive_bytes()) == 640
                p.send_bytes(bytes(640))
                assert (
                    len(base64.b64decode(m.receive_json()["media"]["payload"])) == 160
                )
                p.send_json({"end": True})
                assert p.receive_json()["state"] == "ended"
    assert calls[-1]["Status"] == "completed" and not b.sessions


def test_translation():
    import translate as t, httpx
    from types import SimpleNamespace

    def model(r):
        return httpx.Response(
            200, json=dict(choices=[dict(message=dict(content="Hello"))])
        )

    async def go():
        async with httpx.AsyncClient(transport=httpx.MockTransport(model)) as h:
            s = SimpleNamespace(h=h, c={"openai": "fake"})
            assert await t.english(s, "Привет", "ru") == "Hello"
            assert await t.english(s, "Hi", "en") == "Hi"

    asyncio.run(go())


def test_sample_api(monkeypatch):
    from fastapi.testclient import TestClient
    import sample

    monkeypatch.setattr(sample, "render", lambda text: b"\0" * 960)
    with TestClient(sample.app) as client:
        r = client.post(
            "/v1/audio/speech", json=dict(input="Hello", response_format="pcm")
        )
        assert r.content == bytes(960)
        assert client.post("/v1/audio/speech", json=dict(input="")).status_code == 422


def test_unauthorized(monkeypatch):
    from fastapi.testclient import TestClient
    from starlette.websockets import WebSocketDisconnect

    monkeypatch.setenv("RELAY_TOKEN", "x" * 40)
    with TestClient(b.app) as client:
        for path in ["/phone", "/media/no-such-call"]:
            with pytest.raises(WebSocketDisconnect):
                with client.websocket_connect(path):
                    pass


def test_local_no_data_leak():
    import httpx

    def handle(r):
        assert r.url.host == "localhost" and "xi-api-key" not in r.headers
        return httpx.Response(200, content=bytes(960))

    async def go():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as h:
            t = b.VoiceCloneTTSProvider(h, dict(provider="local"), "http://localhost")
            return [len(x) async for x in t.stream("Hello. Goodbye!")]

    assert asyncio.run(go()) == [160, 160]


def test_auto_timeout():
    assert b.VoiceCloneTTSProvider(None, {"provider": "auto"}).local.timeout <= 1
