"""Шумоподавление без нейросети: совместный двусторонний фильтр по альбедо и нормалям.
python3 denoise.py DIR name [name...]  ->  DIR/<name>_dn.png
"""
import sys, numpy as np
from PIL import Image

def load(p): return np.asarray(Image.open(p).convert("RGB"), dtype=np.float32) / 255.0

def denoise(color, alb, nrm, radius=4, iters=2, s_alb=0.06, s_nrm=0.18, s_col=0.22, s_sp=3.0):
    out = color.copy()
    H, W, _ = color.shape
    for _ in range(iters):
        acc = np.zeros_like(out); wsum = np.zeros((H, W, 1), np.float32)
        pad = lambda a: np.pad(a, ((radius, radius), (radius, radius), (0, 0)), mode="edge")
        pc, pa, pn = pad(out), pad(alb), pad(nrm)
        # предварительно сглаженный цвет — чтобы «светлячки» не блокировали фильтр
        for dy in range(-radius, radius + 1):
            for dx in range(-radius, radius + 1):
                sl = (slice(radius + dy, radius + dy + H), slice(radius + dx, radius + dx + W))
                da = ((pa[sl] - alb) ** 2).sum(-1, keepdims=True)
                dn = ((pn[sl] - nrm) ** 2).sum(-1, keepdims=True)
                dc = ((pc[sl] - out) ** 2).sum(-1, keepdims=True)
                w = np.exp(-da / (2 * s_alb ** 2) - dn / (2 * s_nrm ** 2) - dc / (2 * s_col ** 2) - (dx * dx + dy * dy) / (2 * s_sp ** 2))
                acc += w * pc[sl]; wsum += w
        out = acc / wsum
    return out

if __name__ == "__main__":
    d = sys.argv[1]
    for name in sys.argv[2:]:
        c = load(f"{d}/{name}.png"); a = load(f"{d}/alb_{name}_0001.png"); n = load(f"{d}/nrm_{name}_0001.png")
        r = denoise(c, a, n)
        Image.fromarray((np.clip(r, 0, 1) * 255 + 0.5).astype(np.uint8)).save(f"{d}/{name}_dn.png")
        print("denoised", name, flush=True)
