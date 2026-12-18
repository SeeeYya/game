"""合成牌桌短音效，直接写入安卓 raw 资源目录。"""

import math
import random
import struct
import wave
from pathlib import Path

RATE = 44100
RAW = Path(__file__).resolve().parents[2] / "android/src/main/res/raw"


def strike(samples, rng, start, pitch, gain, weight):
    # 牌身的几组非谐振动先后衰减，桌面共鸣更低、更长。
    modes = (
        (226 * pitch, 0.62 * weight, 0.040),
        (476 * pitch, 0.44 * weight, 0.026),
        (1083 * pitch, 0.58, 0.019),
        (1765 * pitch, 0.48, 0.013),
        (2930 * pitch, 0.33, 0.009),
        (4177 * pitch, 0.17, 0.005),
    )
    offset = round(start * RATE)
    noise = 0
    for i in range(offset, len(samples)):
        t = (i - offset) / RATE
        noise = 0.55 * noise + 0.45 * rng.uniform(-1, 1)
        value = noise * 1.35 * math.exp(-t / 0.008)
        for frequency, level, decay in modes:
            value += level * math.sin(math.tau * frequency * t) * math.exp(-t / decay)
        samples[i] += gain * min(1, t / 0.0008) * value


def tiles(duration, hits):
    rng = random.Random(11)
    samples = [0.0] * round(duration * RATE)
    for hit in hits:
        strike(samples, rng, *hit)
    return samples


def win():
    samples = [0.0] * round(1.56 * RATE)
    # 上行大三和弦。高次泛音先消退，末音留一层轻微的拍频。
    for start, frequency in ((0, 523.25), (0.10, 659.26), (0.20, 784), (0.34, 1046.5)):
        offset = round(start * RATE)
        for i in range(offset, len(samples)):
            t = (i - offset) / RATE
            phase = math.tau * frequency * t
            tone = math.sin(phase) + 0.24 * math.sin(phase * 1.002)
            bright = 0.34 * math.sin(phase * 2) + 0.16 * math.sin(phase * 3.01)
            samples[i] += min(1, t / 0.006) * (
                tone * math.exp(-t / 0.29) + bright * math.exp(-t / 0.092)
            )
    return samples


def write(name, samples, level=0.15):
    for i in range(len(samples)):
        samples[i] *= min(1, i / (0.001 * RATE), (len(samples) - 1 - i) / (0.025 * RATE))
    # 统一均方根响度，软限幅给瞬态留出余量。
    rms = math.sqrt(sum(x * x for x in samples) / len(samples))
    pcm = [round(26000 * math.tanh(level * x / rms)) for x in samples]
    with wave.open(str(RAW / f"{name}.wav"), "wb") as output:
        output.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
        output.writeframes(struct.pack(f"<{len(pcm)}h", *pcm))


if __name__ == "__main__":
    RAW.mkdir(parents=True, exist_ok=True)
    # 每次敲击依次指定起始秒数、音高倍率、强度和桌面共鸣比重。
    write("discard", tiles(0.18, [(0, 1.00, 1.0, 0.85), (0.019, 1.07, 0.26, 0.4)]))
    # 摸牌只轻碰一下，减弱桌面共鸣和响度。
    write("draw", tiles(0.12, [(0, 0.92, 1.0, 0.25)]), level=0.055)
    write("peng", tiles(0.34, [(0, 1.12, 0.82, 0.48), (0.077, 0.97, 1.0, 0.72),
                               (0.156, 1.04, 0.66, 0.55)]))
    write("gang", tiles(0.52, [(0, 0.87, 0.61, 1.1), (0.056, 0.92, 0.51, 0.95),
                               (0.183, 0.72, 1.0, 1.85), (0.212, 0.77, 0.52, 1.4)]))
    write("hu", win())
