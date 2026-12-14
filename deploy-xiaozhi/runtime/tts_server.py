#!/usr/bin/env python3
"""Local CosyVoice 3 WAV synthesis endpoint for the Xiaozhi preview."""

import io
import json
import logging
import os
import sys
import wave
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path


ROOT = Path(os.environ.get("XIAOZHI_ROOT", Path(__file__).resolve().parents[1])).resolve()
MAX_BODY = 4096
MAX_TEXT = 200
PROMPT_MARKER = "<|endofprompt|>"


class Synthesizer:
    def __init__(self):
        source = ROOT / "src/CosyVoice"
        model_dir = ROOT / "models/Fun-CosyVoice3-0.5B"
        reference = os.environ.get("XIAOZHI_TTS_REFERENCE_WAV", "")
        transcript = os.environ.get("XIAOZHI_TTS_REFERENCE_TEXT", "").strip()
        self.reference = (ROOT / reference).resolve()

        if not reference or not self.reference.is_file() or not transcript:
            raise ValueError("Set XIAOZHI_TTS_REFERENCE_WAV and XIAOZHI_TTS_REFERENCE_TEXT")
        if PROMPT_MARKER in transcript:
            raise ValueError("Provide only the words spoken in the reference WAV")
        self.prompt = f"You are a helpful assistant.{PROMPT_MARKER}{transcript}"
        # 直播默认使用参考录音逐字匹配的普通话模式。风格指令只用于显式开启的试音。
        style = os.environ.get("XIAOZHI_TTS_STYLE", "").strip()
        self.instruction = f"You are a helpful assistant. {style}{PROMPT_MARKER}" if style else None

        for filename in (
            "cosyvoice3.yaml", "campplus.onnx", "speech_tokenizer_v3.onnx",
            "llm.pt", "flow.pt", "hift.pt", "CosyVoice-BlankEN/config.json",
        ):
            path = model_dir / filename
            if not path.is_file() or not path.stat().st_size:
                raise FileNotFoundError(path)

        os.environ["HF_HUB_OFFLINE"] = "1"
        os.environ["TRANSFORMERS_OFFLINE"] = "1"
        sys.path[:0] = [str(source), str(source / "third_party/Matcha-TTS")]

        from cosyvoice.cli.cosyvoice import AutoModel

        # Upstream example.py, cosyvoice3_example: zero-shot reference WAV and prompt.
        self.model = AutoModel(model_dir=str(model_dir))

    def wav(self, text):
        if self.instruction:
            chunks = self.model.inference_instruct2(
                text, self.instruction, str(self.reference), stream=False
            )
        else:
            chunks = self.model.inference_zero_shot(
                text, self.prompt, str(self.reference), stream=False
            )
        result = io.BytesIO()
        with wave.open(result, "wb") as output:
            output.setparams((1, 2, int(self.model.sample_rate), 0, "NONE", "not compressed"))
            for chunk in chunks:
                samples = chunk["tts_speech"].detach().float().cpu().reshape(-1).numpy()
                samples = (samples.clip(-1, 1) * 32767).astype("<i2")
                output.writeframesraw(samples.tobytes())
        if result.getbuffer().nbytes <= 44:
            raise RuntimeError("CosyVoice returned no audio")
        return result.getvalue()


class TTSHandler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup()
        self.connection.settimeout(10)

    def reply(self, status, mime, body):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def json_reply(self, status, body):
        self.reply(status, "application/json", json.dumps(body).encode("utf-8"))

    def do_GET(self):
        if self.path == "/health":
            self.json_reply(200, {"status": "ok", "model": "CosyVoice3"})
        else:
            self.json_reply(404, {"error": "route not found"})

    def do_POST(self):
        if self.path != "/synthesize":
            self.json_reply(404, {"error": "route not found"})
            return
        if self.headers.get_content_type() != "application/json":
            self.json_reply(415, {"error": "expected application/json"})
            return
        try:
            size = int(self.headers.get("Content-Length", ""))
        except ValueError:
            self.json_reply(400, {"error": "invalid Content-Length"})
            return
        if not 0 < size <= MAX_BODY:
            self.json_reply(413, {"error": "request must contain 1 to 4096 bytes"})
            return
        try:
            data = json.loads(self.rfile.read(size))
        except (ValueError, UnicodeError, TimeoutError):
            self.json_reply(400, {"error": "invalid JSON body"})
            return
        text = data.get("text") if isinstance(data, dict) else None
        text = text.strip() if isinstance(text, str) else ""
        if not 0 < len(text) <= MAX_TEXT or PROMPT_MARKER in text:
            self.json_reply(400, {"error": "text must be 1 to 200 characters"})
            return

        try:
            audio = self.server.synth.wav(text)
        except Exception:
            logging.exception("CosyVoice inference failed")
            self.json_reply(500, {"error": "synthesis failed"})
            return
        self.reply(200, "audio/wav", audio)


def main():
    logging.basicConfig(level=logging.INFO)
    port = int(os.environ.get("XIAOZHI_TTS_PORT", "18011"))
    with HTTPServer(("127.0.0.1", port), TTSHandler) as server:
        server.synth = Synthesizer()
        logging.info("CosyVoice ready on 127.0.0.1:%s", server.server_port)
        server.serve_forever()


if __name__ == "__main__":
    main()
