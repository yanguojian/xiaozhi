"""Render the avatar's fixed-camera wave as a continuous video gesture."""

from pathlib import Path
import subprocess

import cv2
import numpy as np


WIDTH, HEIGHT, FPS = 576, 1024, 25
SOURCE_WIDTH, SOURCE_HEIGHT = 941, 1672
ARM_OUTLINE = [
    (71, 674), (83, 670), (113, 692), (97, 654), (98, 630), (111, 614), (127, 617),
    (151, 657), (136, 598), (142, 582), (156, 580), (174, 604), (190, 653),
    (185, 600), (193, 585), (208, 584), (224, 605), (241, 703), (262, 681),
    (282, 675), (294, 683), (295, 698), (280, 728), (269, 776), (250, 817),
    (236, 856), (251, 880), (254, 909), (240, 979), (252, 1005), (243, 1080),
    (256, 1198), (260, 1267), (244, 1309), (216, 1350), (173, 1381), (127, 1396),
    (96, 1375), (74, 1349), (62, 1313), (66, 1235), (63, 1141), (73, 1049),
    (81, 968), (88, 916), (104, 869), (129, 847), (132, 824), (119, 789),
    (101, 751), (83, 718),
]


def ease(fraction):
    value = np.clip(fraction, 0.0, 1.0)
    return value * value * (3.0 - 2.0 * value)


def pose(time):
    if time < 0.12:
        return 0, 0, 0, 0
    if time < 1.12:
        lift = ease((time - 0.12) / 1.0)
    elif time < 2.16:
        phase = (time - 1.12) / 1.04
        angle = 5.0 * np.sin(4 * np.pi * phase) * np.sin(np.pi * phase) ** 2
        return angle, 0, 0, 1
    elif time < 3.16:
        lift = 1 - ease((time - 2.16) / 1.0)
    else:
        return 0, 0, 0, 0
    angle = 112 * (1 - lift)
    left = -81 * np.sin(np.pi * lift) ** 2
    down = 158 * (1 - lift) ** 2
    return angle, left, down, ease(lift / 0.32)


def scaled(path):
    image = cv2.imread(str(path), cv2.IMREAD_COLOR)
    if image is None:
        raise FileNotFoundError(path)
    return cv2.resize(image, (WIDTH, HEIGHT), interpolation=cv2.INTER_AREA).astype(np.float32)


def main():
    base = Path(__file__).resolve().parents[1]
    assets = base / 'assets'
    target = assets / 'wave' / 'wave-motion-v2.mp4'
    idle = scaled(assets / 'xiaozhi-pastel.png')
    raised = scaled(assets / 'xiaozhi-wave-pose.png')
    scale = np.array([WIDTH / SOURCE_WIDTH, HEIGHT / SOURCE_HEIGHT])
    outline = np.rint(np.array(ARM_OUTLINE) * scale).astype(np.int32)
    alpha = np.zeros((HEIGHT, WIDTH), np.float32)
    cv2.fillPoly(alpha, [outline], 1.0)
    alpha = cv2.GaussianBlur(alpha, (0, 0), 1.35)
    foreground = raised * alpha[..., None]
    elbow = tuple(np.array([124, 1328]) * scale)
    desk = np.clip((974 - np.arange(HEIGHT)) / 8.0, 0.0, 1.0)[:, None]
    with subprocess.Popen([
        'ffmpeg', '-nostdin', '-hide_banner', '-loglevel', 'error', '-y', '-f', 'rawvideo',
        '-pix_fmt', 'bgr24', '-s', f'{WIDTH}x{HEIGHT}', '-r', str(FPS), '-i', '-',
        '-an', '-c:v', 'libx264', '-crf', '17', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', str(target),
    ], stdin=subprocess.PIPE) as ffmpeg:
        for index in range(82):
            angle, left, down, opacity = pose(index / FPS)
            if opacity == 0:
                frame = idle
            else:
                transform = cv2.getRotationMatrix2D(elbow, float(-angle), 1.0)
                transform[:, 2] += (left, down)
                mask = cv2.warpAffine(alpha, transform, (WIDTH, HEIGHT))
                layer = cv2.warpAffine(foreground, transform, (WIDTH, HEIGHT))
                strength = (desk * opacity)[..., None]
                frame = idle * (1 - mask[..., None] * strength) + layer * strength
            ffmpeg.stdin.write(np.clip(frame, 0, 255).astype(np.uint8).tobytes())
        ffmpeg.stdin.close()
        if ffmpeg.wait() != 0:
            raise RuntimeError('FFmpeg could not render the action')
    print(target)


if __name__ == '__main__':
    main()
