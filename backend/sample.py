"""Optional single-user GPU sidecar, bind only to a private interface."""

import os, tempfile, threading, uuid, secrets
from pathlib import Path
from functools import lru_cache
from fastapi import FastAPI, Header, HTTPException, Response
from pydantic import BaseModel, Field

app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
lock = threading.Lock()


@lru_cache(maxsize=1)
def engine():
    if os.environ["ENGINE"] == "xtts":
        from TTS.api import TTS

        return TTS("tts_models/multilingual/multi-dataset/xtts_v2").to(
            os.getenv("DEVICE", "cuda")
        )
    if os.environ["ENGINE"] == "f5":
        from f5_tts.api import F5TTS

        return F5TTS(device=os.getenv("DEVICE", "cuda"))
    raise ValueError("ENGINE")


def render(text):
    import soundfile as sf, numpy as np, scipy.signal as signal

    sample = os.environ["SAMPLE"]
    with tempfile.TemporaryDirectory() as d:
        src = Path(d) / (uuid.uuid4().hex + ".wav")
        if os.environ["ENGINE"] == "xtts":
            engine().tts_to_file(
                text=text, speaker_wav=sample, language="en", file_path=str(src)
            )
        else:
            wav, rate, _ = engine().infer(
                ref_file=sample, ref_text=os.environ["REFERENCE_TEXT"], gen_text=text
            )
            sf.write(src, wav, rate)
        if os.getenv("RVC_MODEL"):
            from rvc.infer import infer

            model = os.environ["RVC_MODEL"]
            out = Path(infer.OUTPUT_DIR) / f"{src.stem}_({model}).wav"
            try:
                infer.rvc_infer(
                    rvc_model=model, input_path=str(src), output_format="wav"
                )
                data, rate = sf.read(out, always_2d=True)
            finally:
                out.unlink(missing_ok=True)
        else:
            data, rate = sf.read(src, always_2d=True)
        samples = signal.resample_poly(data.mean(axis=1), 24000, rate)
        return (np.clip(samples, -1, 1) * 32767).astype("<i2").tobytes()


class Item(BaseModel):
    input: str = Field(min_length=1, max_length=4096)


@app.post("/v1/audio/speech")
def speech(item: Item, authorization: str = Header("")):
    token = os.getenv("SAMPLE_TOKEN")
    if token and not secrets.compare_digest("Bearer " + token, authorization):
        raise HTTPException(401)
    with lock:
        return Response(render(item.input), media_type="application/octet-stream")
