"""小栀的本机普通话语音服务。模型和音色加载后，合成全程在本机运行。"""

import argparse
import io
import json
import logging
import os
import wave
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

import numpy as np
import torch
from kokoro import KModel, KPipeline


SAMPLE_RATE = 24000
MODEL_ID = "hexgrad/Kokoro-82M-v1.1-zh"
VOICE_FILES = ("zf_001", "zf_008", "zf_017")
SOFT_MANDARIN_VOICE = "xiaozhi_soft"
AVAILABLE_VOICES = (*VOICE_FILES, SOFT_MANDARIN_VOICE)
MAX_BODY = 4096


class MandarinVoice:
    def __init__(self, model_dir):
        # 使用显式文件路径。运行时不用联网下载模型或音色。
        torch.set_num_threads(min(os.cpu_count() or 1, 4))
        model = KModel(repo_id=MODEL_ID, config=str(model_dir / "config.json"),
                       model=str(model_dir / "kokoro-v1_1-zh.pth")).eval()
        self.pipeline = KPipeline(lang_code="z", repo_id=MODEL_ID, model=model, device="cpu")
        self.voices = {
            voice: torch.load(model_dir / "voices" / f"{voice}.pt", map_location="cpu", weights_only=True)
            for voice in VOICE_FILES
        }
        # 两个普通话预设插值，保留轻声和年轻感，减少原预设的高音感。
        self.voices[SOFT_MANDARIN_VOICE] = self.voices["zf_008"].lerp(self.voices["zf_001"], 0.56)

    def wav(self, text, voice, speed):
        chunks = [result.audio.detach().cpu().numpy() for result in
                  self.pipeline(text, voice=self.voices[voice], speed=speed) if result.audio is not None]
        if not chunks:
            raise ValueError("Kokoro 未返回音频")
        silence = np.zeros(SAMPLE_RATE // 12, dtype=np.float32)
        segments = [part for index, chunk in enumerate(chunks)
                    for part in ((silence, chunk) if index else (chunk,))]
        pcm = (np.concatenate(segments).clip(-1.0, 1.0) * 32767).astype("<i2")
        result = io.BytesIO()
        with wave.open(result, "wb") as output:
            output.setparams((1, 2, SAMPLE_RATE, 0, "NONE", "not compressed"))
            output.writeframes(pcm.tobytes())
        return result.getvalue()


class Handler(BaseHTTPRequestHandler):
    def send(self, status, mime, body):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path != "/health":
            self.send_error(404)
            return
        self.send(200, "application/json", json.dumps({"voice": self.server.voice}).encode("utf-8"))

    def do_POST(self):
        if self.path != "/synthesize":
            self.send_error(404)
            return
        try:
            length = int(self.headers["Content-Length"])
            if not 0 < length <= MAX_BODY:
                raise ValueError("请求过长")
            payload = json.loads(self.rfile.read(length))
            text = payload["text"].strip()
            voice = payload.get("voice", self.server.voice)
            if not 0 < len(text) <= 200 or voice not in AVAILABLE_VOICES:
                raise ValueError("无效台词或音色")
        except (ValueError, KeyError, TypeError, AttributeError):
            self.send_error(400)
            return
        try:
            result = self.server.synth.wav(text, voice, self.server.speed)
        except Exception:
            logging.exception("普通话合成失败")
            self.send_error(500)
            return
        self.send(200, "audio/wav", result)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model-dir", type=Path, required=True)
    parser.add_argument("--port", type=int, default=18022)
    parser.add_argument("--voice", choices=AVAILABLE_VOICES, default=SOFT_MANDARIN_VOICE)
    parser.add_argument("--speed", type=float)
    args = parser.parse_args()
    speed = args.speed if args.speed is not None else (1.07 if args.voice == SOFT_MANDARIN_VOICE else 1.04)
    if not 0.8 <= speed <= 1.3:
        parser.error("语速必须介于 0.8 和 1.3")
    synth = MandarinVoice(args.model_dir)
    with HTTPServer(("127.0.0.1", args.port), Handler) as server:
        server.synth = synth
        server.voice = args.voice
        server.speed = speed
        server.serve_forever()


if __name__ == "__main__":
    main()
