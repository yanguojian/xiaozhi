#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname -- "$0")/.."
root=assets/motion/studio-actions

# 静音轨负责控制动作持续时间。按 25 帧/秒对齐，播完自动回到数字人待机画面。
make_action() {
    local name=$1 source=$2 start=$3 frames=$4
    local dir="$root/$name"
    mkdir -p "$dir/frames"
    ffmpeg -nostdin -hide_banner -loglevel error -y -ss "$start" -i "$source" \
        -vf 'fps=25,scale=576:1024:flags=lanczos,setsar=1' -frames:v "$frames" -q:v 2 -start_number 0 "$dir/frames/%04d.jpg"
    local found
    found=$(find "$dir/frames" -type f -name '*.jpg' | wc -l)
    test "$found" -eq "$frames"
    ffmpeg -nostdin -hide_banner -loglevel error -y -f lavfi -i 'anullsrc=r=16000:cl=mono' \
        -af "atrim=end_sample=$((frames * 640))" -c:a pcm_s16le "$dir/silence.wav"
}

make_action wave assets/motion/xiaozhi-wan22-wave-v1.mp4 0.1 105
make_action glance assets/motion/xiaozhi-wan22-idle-v2.mp4 0.25 43
