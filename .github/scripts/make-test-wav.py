"""Writes a short test recording for the CI smoke test: drums, a bass line and a melody at 120 bpm.

Standard library only (runs on the CI runner's system Python).
Usage: python3 make-test-wav.py out.wav [seconds]
"""
import math
import random
import struct
import sys
import wave

RATE = 44100


def main():
    out = sys.argv[1]
    seconds = float(sys.argv[2]) if len(sys.argv) > 2 else 12.0
    n = int(RATE * seconds)
    beat = 0.5  # 120 bpm
    rng = random.Random(1)
    left = [0.0] * n
    right = [0.0] * n

    def add(start, dur, f, amp, pan=0.5, decay=3.0, shape="sine"):
        a = int(start * RATE)
        for i in range(int(dur * RATE)):
            j = a + i
            if j >= n:
                break
            t = i / RATE
            ph = 2 * math.pi * f * t
            if shape == "saw":
                v = 2 * ((f * t) % 1.0) - 1
            else:
                v = math.sin(ph)
            env = math.exp(-decay * t) * min(1.0, t * 200)
            left[j] += amp * v * env * (1 - pan)
            right[j] += amp * v * env * pan

    # Drums: kick on 1 and 3, snare (noise) on 2 and 4, hi-hat eighths.
    t = 0.0
    k = 0
    while t < seconds:
        if k % 4 in (0, 2):
            add(t, 0.25, 55, 0.9, decay=18)
        else:
            a = int(t * RATE)
            for i in range(int(0.15 * RATE)):
                if a + i < n:
                    v = (rng.random() * 2 - 1) * 0.35 * math.exp(-25 * i / RATE)
                    left[a + i] += v
                    right[a + i] += v
        for h in (0.0, 0.25):
            a = int((t + h) * RATE)
            for i in range(int(0.04 * RATE)):
                if a + i < n:
                    v = (rng.random() * 2 - 1) * 0.08 * math.exp(-90 * i / RATE)
                    left[a + i] += v * 0.6
                    right[a + i] += v
        t += beat
        k += 1

    # Bass: A2, F2, C3, G2, one per bar.
    bass = [110.0, 87.31, 130.81, 98.0]
    for bar in range(int(seconds / (4 * beat)) + 1):
        for q in range(4):
            add(bar * 4 * beat + q * beat, beat * 0.9, bass[bar % 4] / 2, 0.5, decay=1.5, shape="saw")

    # Melody: an A minor phrase in eighths.
    melody = [440.0, 523.25, 659.25, 587.33, 523.25, 440.0, 493.88, 523.25]
    i = 0
    t = 0.0
    while t < seconds:
        add(t, beat * 0.45, melody[i % len(melody)], 0.25, pan=0.65, decay=2.0)
        t += beat / 2
        i += 1

    peak = max(max(abs(v) for v in left), max(abs(v) for v in right), 1e-9)
    with wave.open(out, "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(RATE)
        frames = bytearray()
        for a, b in zip(left, right):
            frames += struct.pack("<hh", int(a / peak * 0.8 * 32767), int(b / peak * 0.8 * 32767))
        w.writeframes(bytes(frames))


if __name__ == "__main__":
    main()
