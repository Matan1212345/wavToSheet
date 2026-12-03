"""NumPy reference for the signal processing that Demucs does outside its network.

The app's Kotlin code (Stft.kt, DemucsSeparator.kt) mirrors these functions line by line.
Keeping a NumPy copy lets us check the conventions against PyTorch on a computer.
"""
import math

import numpy as np

NFFT = 4096
HOP = 1024


def hann(n: int) -> np.ndarray:
    """Periodic Hann window, like torch.hann_window(n)."""
    k = np.arange(n)
    return 0.5 - 0.5 * np.cos(2.0 * math.pi * k / n)


def reflect_pad(x: np.ndarray, left: int, right: int) -> np.ndarray:
    return np.pad(x, [(0, 0)] * (x.ndim - 1) + [(left, right)], mode="reflect")


def stft(x: np.ndarray, nfft: int, hop: int) -> np.ndarray:
    """torch.stft(center=True, pad_mode='reflect', normalized=True, onesided=True). x: (..., L)."""
    w = hann(nfft)
    xp = reflect_pad(x, nfft // 2, nfft // 2)
    frames = 1 + (xp.shape[-1] - nfft) // hop
    out = np.empty(x.shape[:-1] + (nfft // 2 + 1, frames), dtype=np.complex128)
    for t in range(frames):
        seg = xp[..., t * hop: t * hop + nfft] * w
        out[..., :, t] = np.fft.rfft(seg, axis=-1) / math.sqrt(nfft)
    return out


def istft(z: np.ndarray, nfft: int, hop: int, length: int) -> np.ndarray:
    """torch.istft(center=True, normalized=True, length=length). z: (..., nfft//2+1, frames)."""
    w = hann(nfft)
    frames = z.shape[-1]
    total = nfft + hop * (frames - 1)
    y = np.zeros(z.shape[:-2] + (total,))
    env = np.zeros(total)
    for t in range(frames):
        seg = np.fft.irfft(z[..., :, t] * math.sqrt(nfft), n=nfft, axis=-1) * w
        y[..., t * hop: t * hop + nfft] += seg
        env[t * hop: t * hop + nfft] += w * w
    start = nfft // 2
    y = y[..., start: start + length]
    env = env[start: start + length]
    return y / np.where(env > 1e-11, env, 1.0)


def demucs_spec(x: np.ndarray) -> np.ndarray:
    """HTDemucs._spec: x (C, L) -> complex (C, 2048, ceil(L/1024))."""
    le = int(math.ceil(x.shape[-1] / HOP))
    pad = HOP // 2 * 3
    xp = reflect_pad(x, pad, pad + le * HOP - x.shape[-1])
    z = stft(xp, NFFT, HOP)[..., :-1, :]
    assert z.shape[-1] == le + 4
    return z[..., 2: 2 + le]


def demucs_ispec(z: np.ndarray, length: int) -> np.ndarray:
    """HTDemucs._ispec: complex (..., 2048, T) -> (..., length)."""
    z = np.concatenate([z, np.zeros(z.shape[:-2] + (1, z.shape[-1]), z.dtype)], axis=-2)
    zeros = np.zeros(z.shape[:-1] + (2,), z.dtype)
    z = np.concatenate([zeros, z, zeros], axis=-1)
    pad = HOP // 2 * 3
    le = HOP * int(math.ceil(length / HOP)) + 2 * pad
    x = istft(z, NFFT, HOP, le)
    return x[..., pad: pad + length]


def cac(z: np.ndarray) -> np.ndarray:
    """Complex-as-channels: (C, F, T) complex -> (2C, F, T) real: c0.re, c0.im, c1.re, c1.im."""
    c, f, t = z.shape
    out = np.empty((2 * c, f, t), dtype=np.float32)
    out[0::2] = z.real
    out[1::2] = z.imag
    return out


def uncac(m: np.ndarray) -> np.ndarray:
    """(S, 2C, F, T) real -> (S, C, F, T) complex."""
    return m[:, 0::2] + 1j * m[:, 1::2]
