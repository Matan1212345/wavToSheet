"""Exports Demucs htdemucs_6s to ONNX for the app.

The STFT and inverse STFT stay outside the graph (ONNX has no complex numbers), so the network
takes the spectrogram as 4 real channels plus the waveform, and returns both branches' outputs.
The app does the rest in Kotlin; demucs_ref.py is the NumPy copy of that code.

The weights of the matrix multiplications are then stored as 8-bit integers (dynamic
quantization): 115 MB becomes 64 MB, and on real music the loud stems stay within 30-44 dB of
the full-precision model (SPEC-03 §5). Convolutions stay in float: quantizing them ruins the
output.

Usage:
  python export_demucs.py --out htdemucs_6s.onnx            # export and verify
  python export_demucs.py --out htdemucs_6s.onnx --no-verify
"""
import argparse
import hashlib
import json
import math
import os
import sys
import tempfile
import time

import numpy as np
import torch
import torch.nn.functional as F
from einops import rearrange
from torch import nn

from demucs.pretrained import get_model

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import demucs_ref as ref  # noqa: E402

MODEL_NAME = "htdemucs_6s"

# Attention is exported one head and this many queries at a time. The full score matrix of a
# self-attention layer is 8 x 2688 x 2688 floats (220 MB, twice: scores and softmax); in blocks the
# same math needs a few MB, which keeps the app's peak memory low enough for phones (SPEC-03 §2).
QUERY_BLOCK = 448


def blocked_attention(query, key, value, attn_mask=None, dropout_p=0.0, is_causal=False, scale=None, **kwargs):
    """scaled_dot_product_attention, computed per head and per block of queries."""
    assert attn_mask is None and not is_causal and dropout_p == 0.0, "htdemucs_6s uses plain attention"
    s = scale if scale is not None else 1.0 / math.sqrt(query.shape[-1])
    heads = []
    for h in range(query.shape[1]):
        q = query[:, h:h + 1] * s
        kt = key[:, h:h + 1].transpose(-2, -1)
        v = value[:, h:h + 1]
        rows = [torch.softmax(q[..., a:a + QUERY_BLOCK, :] @ kt, dim=-1) @ v
                for a in range(0, query.shape[-2], QUERY_BLOCK)]
        heads.append(torch.cat(rows, dim=-2))
    return torch.cat(heads, dim=1)


class Core(nn.Module):
    """HTDemucs.forward between the spectrogram and the inverse spectrogram (demucs 4.x)."""

    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, mag, mix):
        m = self.m
        x = mag
        B, C, Fq, T = x.shape
        mean = x.mean(dim=(1, 2, 3), keepdim=True)
        std = x.std(dim=(1, 2, 3), keepdim=True)
        x = (x - mean) / (1e-5 + std)
        xt = mix
        length = mix.shape[-1]
        meant = xt.mean(dim=(1, 2), keepdim=True)
        stdt = xt.std(dim=(1, 2), keepdim=True)
        xt = (xt - meant) / (1e-5 + stdt)

        saved, saved_t, lengths, lengths_t = [], [], [], []
        for idx, encode in enumerate(m.encoder):
            lengths.append(x.shape[-1])
            inject = None
            if idx < len(m.tencoder):
                lengths_t.append(xt.shape[-1])
                tenc = m.tencoder[idx]
                xt = tenc(xt)
                if not tenc.empty:
                    saved_t.append(xt)
                else:
                    inject = xt
            x = encode(x, inject)
            if idx == 0 and m.freq_emb is not None:
                frs = torch.arange(x.shape[-2], device=x.device)
                emb = m.freq_emb(frs).t()[None, :, :, None].expand_as(x)
                x = x + m.freq_emb_scale * emb
            saved.append(x)
        if m.crosstransformer:
            if m.bottom_channels:
                b, c, f, t = x.shape
                x = rearrange(x, "b c f t-> b c (f t)")
                x = m.channel_upsampler(x)
                x = rearrange(x, "b c (f t)-> b c f t", f=f)
                xt = m.channel_upsampler_t(xt)
            x, xt = m.crosstransformer(x, xt)
            if m.bottom_channels:
                x = rearrange(x, "b c f t-> b c (f t)")
                x = m.channel_downsampler(x)
                x = rearrange(x, "b c (f t)-> b c f t", f=f)
                xt = m.channel_downsampler_t(xt)
        for idx, decode in enumerate(m.decoder):
            skip = saved.pop(-1)
            x, pre = decode(x, skip, lengths.pop(-1))
            offset = m.depth - len(m.tdecoder)
            if idx >= offset:
                tdec = m.tdecoder[idx - offset]
                length_t = lengths_t.pop(-1)
                if tdec.empty:
                    pre = pre[:, :, 0]
                    xt, _ = tdec(pre, None, length_t)
                else:
                    skip = saved_t.pop(-1)
                    xt, _ = tdec(xt, skip, length_t)
        S = len(m.sources)
        x = x.view(B, S, -1, Fq, T)
        x = x * std[:, None] + mean[:, None]
        xt = xt.view(B, S, -1, length)
        xt = xt * stdt[:, None] + meant[:, None]
        return x, xt


def load():
    bag = get_model(MODEL_NAME)
    assert len(bag.models) == 1, "htdemucs_6s is expected to be a single model"
    m = bag.models[0]
    m.eval()
    return m


def run_split(sess, mix: np.ndarray) -> np.ndarray:
    """Our pipeline on one segment: NumPy spectrogram -> ONNX -> NumPy inverse."""
    z = ref.demucs_spec(mix.astype(np.float64))
    mag = ref.cac(z)[None]
    spec, wave = sess.run(None, {"mag": mag, "mix": mix[None].astype(np.float32)})
    zout = ref.uncac(spec[0].astype(np.float64))
    x = ref.demucs_ispec(zout, mix.shape[-1])
    return x + wave[0]


def test_signal(seg_len: int, sr: int) -> np.ndarray:
    """Plucked tones over a bass line with noise, normalized like the app does."""
    rng = np.random.default_rng(0)
    t = np.arange(seg_len) / sr
    env = np.exp(-3 * (t % 0.5))
    lead = 0.3 * np.sin(2 * np.pi * 440 * t) * env
    bass = 0.4 * np.sin(2 * np.pi * 55 * t)
    x = np.stack([lead + bass, 0.8 * lead + bass]) + 0.02 * rng.standard_normal((2, seg_len))
    return ((x - x.mean()) / x.std()).astype(np.float32)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--no-verify", action="store_true")
    args = ap.parse_args()

    torch.manual_seed(0)
    # The fused attention kernel has no ONNX form; the plain path exports to standard operators.
    torch.backends.mha.set_fastpath_enabled(False)
    m = load()
    seg_len = int(m.segment * m.samplerate)
    frames = (seg_len + ref.HOP - 1) // ref.HOP
    mag = torch.randn(1, 4, ref.NFFT // 2, frames)
    mix = torch.randn(1, 2, seg_len)
    core = Core(m).eval()
    tmp = os.path.join(tempfile.mkdtemp(), "fp32.onnx")
    t0 = time.time()
    plain_attention = F.scaled_dot_product_attention
    F.scaled_dot_product_attention = blocked_attention
    try:
        with torch.no_grad():
            torch.onnx.export(core, (mag, mix), tmp, input_names=["mag", "mix"],
                              output_names=["spec", "wave"], opset_version=17, dynamo=False,
                              do_constant_folding=True)
    finally:
        F.scaled_dot_product_attention = plain_attention
    from onnxruntime.quantization import QuantType, quantize_dynamic
    quantize_dynamic(tmp, args.out, op_types_to_quantize=["MatMul"], weight_type=QuantType.QInt8)
    sha = hashlib.sha256(open(args.out, "rb").read()).hexdigest()
    info = {
        "model": MODEL_NAME, "sources": list(m.sources), "samplerate": m.samplerate,
        "segmentSamples": seg_len, "frames": frames, "nfft": ref.NFFT, "hop": ref.HOP,
        "weights": "int8 MatMul, float32 elsewhere", "sha256": sha, "bytes": os.path.getsize(args.out),
    }
    with open(os.path.splitext(args.out)[0] + ".json", "w") as f:
        json.dump(info, f, indent=2)
    print(json.dumps(info), f"export {time.time() - t0:.1f}s")

    if not args.no_verify:
        import onnxruntime as ort
        x = test_signal(seg_len, m.samplerate)
        with torch.no_grad():
            want = m(torch.from_numpy(x[None]))[0].numpy()
        for label, path, limit in (("float32", tmp, 1e-3), ("int8", args.out, None)):
            sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
            t0 = time.time()
            got = run_split(sess, x)
            err = np.abs(got - want).max() / np.abs(want).max()
            snr = [10 * np.log10((want[i] ** 2).sum() / ((got[i] - want[i]) ** 2).sum() + 1e-12)
                   for i in range(len(m.sources))]
            print(f"{label}: relative max error {err:.2e}, SNR dB "
                  + " ".join(f"{s}={v:.1f}" for s, v in zip(m.sources, snr))
                  + f", {time.time() - t0:.2f}s per segment")
            if limit is not None and err > limit:
                sys.exit(f"The {label} ONNX pipeline does not match PyTorch")


if __name__ == "__main__":
    main()
