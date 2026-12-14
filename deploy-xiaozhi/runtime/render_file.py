"""Render a WAV with the deployed MuseTalk avatar directly to a local MP4."""

import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from threading import Event, Thread


class FileSink:
    def __init__(self, video, audio, target_frames):
        self.video = video
        self.audio = audio
        self.target_frames = target_frames
        self.frames = 0
        self.chunks = 0
        self.done = Event()

    def start(self):
        pass

    def stop(self):
        pass

    def push_video_frame(self, frame):
        if self.frames < self.target_frames:
            self.video.write(frame.tobytes())
            self.frames += 1

    def push_audio_frame(self, frame, eventpoint=None):
        if self.chunks < self.target_frames * 2:
            self.audio.write(frame.tobytes())
            self.chunks += 1
        if self.chunks == self.target_frames * 2:
            self.done.set()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--seconds", type=int, default=10, choices=range(3, 31))
    parser.add_argument("--config", type=Path, help="Use a separate LiveTalking config for this render")
    args = parser.parse_args()
    audio = args.input.resolve(strict=True)
    destination = args.out.resolve()
    root = Path(__file__).resolve().parents[1]
    app = root / "src" / "LiveTalking"
    config = args.config.resolve(strict=True) if args.config else root / "runtime" / "musetalk.yaml"
    os.chdir(app)
    sys.path.insert(0, str(app))
    sys.argv = ["render_file", "--config", str(config)]

    import registry  # Load the LiveTalking utility package before its avatar modules.
    from config import parse_args
    from avatars.musetalk_avatar import load_avatar, load_model

    opts = parse_args()
    if opts.model != "musetalk":
        raise RuntimeError("musetalk.yaml must select MuseTalk")
    opts.sessionid = "offline-preview"
    avatar = registry.create("avatar", opts.model, opt=opts, model=load_model(), avatar=load_avatar(opts.avatar_id))
    height, width = avatar.frame_list_cycle[0].shape[:2]
    quit_event = Event()

    with tempfile.TemporaryDirectory(prefix="avatar-preview-", dir=destination.parent) as directory:
        base = Path(directory)
        with (base / "video.bgr").open("wb") as video, (base / "audio.pcm").open("wb") as sound:
            sink = FileSink(video, sound, args.seconds * opts.fps)
            avatar.output = sink
            avatar.put_audio_filepath(str(audio))
            worker = Thread(target=avatar.render, args=(quit_event,), daemon=True)
            worker.start()
            completed = sink.done.wait(timeout=120)
            quit_event.set()
            worker.join(timeout=12)
            if not completed or worker.is_alive():
                raise RuntimeError(f"Local render stopped at {sink.frames} frames")
        result = base / "preview.mp4"
        subprocess.run([
            "ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-f", "rawvideo", "-pixel_format", "bgr24",
            "-video_size", f"{width}x{height}", "-framerate", str(opts.fps), "-i", str(base / "video.bgr"),
            "-f", "s16le", "-ar", "16000", "-ac", "1", "-i", str(base / "audio.pcm"),
            "-vf", "pad=ceil(iw/2)*2:ceil(ih/2)*2", "-c:v", "libx264", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-movflags", "+faststart", "-shortest", str(result),
        ], check=True)
        result.replace(destination)
    print(destination)


if __name__ == "__main__":
    main()
