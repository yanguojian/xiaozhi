"""Record a short audio-driven LiveTalking WebRTC preview on the server."""

import argparse
import asyncio
import json
from pathlib import Path
import sys
import tempfile

import aiohttp
import aioice.ice
from aiortc import RTCBundlePolicy, RTCConfiguration, RTCPeerConnection, RTCSessionDescription
from aiortc.contrib.media import MediaRecorder


async def post_json(http, url, **kwargs):
    async with http.post(url, allow_redirects=False, **kwargs) as response:
        response.raise_for_status()
        if response.status != 200:
            raise RuntimeError(f"{url} returned HTTP {response.status}")
        answer = await response.json()
        if answer.get("code", 0) != 0:
            raise RuntimeError(f"{url} rejected the request: {answer}")
        return answer


async def record(infile, outfile, seconds, port, action_config=None, action_id=None):
    base = f"http://127.0.0.1:{port}"
    aioice.ice.get_host_addresses = lambda use_ipv4, use_ipv6: ["127.0.0.1"] if use_ipv4 else []
    peer = RTCPeerConnection(RTCConfiguration(iceServers=[], bundlePolicy=RTCBundlePolicy.MAX_BUNDLE))
    recorder = MediaRecorder(str(outfile), format="mp4")
    state_changed = asyncio.Event()
    track_kinds = set()

    @peer.on("track")
    def add_track(track):
        if track.kind not in track_kinds:
            recorder.addTrack(track)
            track_kinds.add(track.kind)

    @peer.on("connectionstatechange")
    def on_connection_state():
        state_changed.set()

    async def wait_until_connected():
        while True:
            state = peer.connectionState
            if state == "connected":
                return
            if state in {"failed", "closed"}:
                raise RuntimeError(f"WebRTC connection reached {state}")
            state_changed.clear()
            await state_changed.wait()

    peer.addTransceiver("audio", direction="recvonly")
    peer.addTransceiver("video", direction="recvonly")
    peer.createDataChannel("chat")
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=25)) as http:
            offer = await peer.createOffer()
            await asyncio.wait_for(peer.setLocalDescription(offer), timeout=15)
            offer_payload = {"sdp": peer.localDescription.sdp, "type": peer.localDescription.type}
            if action_config is not None:
                offer_payload["custom_config"] = json.dumps(action_config)
            answer = await post_json(http, f"{base}/offer", json=offer_payload)
            session_id = answer.get("sessionid")
            if session_id is None:
                raise RuntimeError("WebRTC answer is missing sessionid")
            await asyncio.wait_for(
                peer.setRemoteDescription(RTCSessionDescription(answer["sdp"], answer["type"])),
                timeout=15,
            )
            await asyncio.wait_for(wait_until_connected(), timeout=15)
            if track_kinds != {"audio", "video"}:
                raise RuntimeError(f"Expected audio and video tracks, got {sorted(track_kinds)}")

            await recorder.start()
            await asyncio.sleep(0.75)
            if action_id is not None:
                await post_json(http, f"{base}/set_audiotype", json={"sessionid": str(session_id), "audiotype": action_id})
            with infile.open("rb") as wav:
                payload = aiohttp.FormData()
                payload.add_field("sessionid", str(session_id))
                payload.add_field("file", wav, filename=infile.name, content_type="audio/wav")
                await post_json(http, f"{base}/humanaudio", data=payload)
            await asyncio.sleep(seconds)
            if peer.connectionState != "connected":
                raise RuntimeError(f"WebRTC disconnected while recording: {peer.connectionState}")
    finally:
        try:
            await asyncio.wait_for(recorder.stop(), timeout=10)
        finally:
            await asyncio.wait_for(peer.close(), timeout=10)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True, help="WAV to submit to LiveTalking")
    parser.add_argument("--out", type=Path, default=Path("preview.mp4"))
    parser.add_argument("--duration", type=float, default=10, help="Seconds after WAV submission")
    parser.add_argument("--port", type=int, default=18010, help="LiveTalking loopback port")
    parser.add_argument("--action-config", type=Path)
    parser.add_argument("--action-id", type=int)
    args = parser.parse_args()
    if not 1 <= args.duration <= 120:
        parser.error("--duration must be between 1 and 120 seconds")
    if not 1 <= args.port <= 65535:
        parser.error("--port must be between 1 and 65535")
    if not args.input.is_file():
        parser.error(f"WAV file does not exist: {args.input}")
    if args.input.resolve() == args.out.resolve():
        parser.error("Input and output must be different files")
    if (args.action_config is None) != (args.action_id is None):
        parser.error("--action-config and --action-id must be used together")
    action_config = json.loads(args.action_config.read_text(encoding="utf-8")) if args.action_config else None

    args.out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="preview-", dir=args.out.parent) as temporary:
        recorded = Path(temporary) / "capture.mp4"
        asyncio.run(record(args.input, recorded, args.duration, args.port, action_config, args.action_id))
        if not recorded.is_file() or recorded.stat().st_size == 0:
            raise RuntimeError("WebRTC recorder did not produce an MP4")
        recorded.replace(args.out)
    print(args.out.resolve())


if __name__ == "__main__":
    try:
        main()
    except asyncio.TimeoutError:
        sys.exit("Timed out while connecting to or recording LiveTalking")
    except (aiohttp.ClientError, KeyError, OSError, RuntimeError) as exc:
        sys.exit(str(exc))
