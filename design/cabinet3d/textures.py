"""Картинки-наклейки для 3D-сцены: плакат, шкала прибора, надписи. python3 textures.py OUT_DIR FONT_DIR"""
import sys, math, random
from PIL import Image, ImageDraw, ImageFont, ImageFilter

OUT, FONTS = sys.argv[1], sys.argv[2]
BLACK_IT = FONTS + "/Montserrat-BlackItalic.ttf"
BOLD = FONTS + "/Montserrat-ExtraBold.ttf"
random.seed(4)

def font(path, size): return ImageFont.truetype(path, size)

def text_img(text, path, size, color, pad=20, lines_gap=1.05):
    lines = text.split("\n"); f = font(path, size)
    boxes = [f.getbbox(l) for l in lines]
    w = max(b[2] - b[0] for b in boxes) + pad * 2; lh = int(size * lines_gap)
    im = Image.new("RGBA", (w, lh * len(lines) + pad * 2), (0, 0, 0, 0)); d = ImageDraw.Draw(im)
    for i, l in enumerate(lines): d.text((pad - boxes[i][0], pad + i * lh - boxes[i][1] * 0 ), l, font=f, fill=color)
    return im

def wear(im, amount=0.25, seed=1):
    """Стёртая трафаретная краска: дырявим альфу шумом."""
    rnd = random.Random(seed)
    n = Image.effect_noise(im.size, 90).filter(ImageFilter.GaussianBlur(1.6))
    a = im.getchannel("A"); px = a.load(); npx = n.load()
    thr = int(128 - 128 * amount * 1.6)
    for y in range(im.height):
        for x in range(im.width):
            if npx[x, y] < thr: px[x, y] = int(px[x, y] * 0.15)
    for _ in range(int(40 * amount)):   # царапины
        x0, y0 = rnd.randrange(im.width), rnd.randrange(im.height)
        ImageDraw.Draw(a).line((x0, y0, x0 + rnd.randint(-60, 60), y0 + rnd.randint(-12, 12)), fill=0, width=rnd.randint(1, 3))
    im.putalpha(a); return im

# ---- трафаретные надписи ----
wear(text_img("ПУСК", BLACK_IT, 120, (236, 226, 200, 255)), 0.18, 1).save(OUT + "/pusk.png")
wear(text_img("ВЗ-01", BLACK_IT, 120, (236, 226, 200, 235)), 0.3, 2).save(OUT + "/vz01.png")
wear(text_img("СВОИ\nНЕ СДАЮТСЯ", BLACK_IT, 90, (240, 232, 215, 215)), 0.42, 3).save(OUT + "/svoi.png")
text_img("2.0", BLACK_IT, 150, (170, 28, 20, 235)).rotate(7, expand=True, resample=Image.BICUBIC).save(OUT + "/marker20.png")
wear(text_img("ПОСЛЕ РАБОТЫ\nВЫКЛЮЧИ!", BLACK_IT, 70, (165, 30, 22, 230)), 0.2, 5).rotate(-4, expand=True, resample=Image.BICUBIC).save(OUT + "/marker_off.png")

# ---- таблички (непрозрачные) ----
def plate(text, bg, fg, size=96, pad=36, name="plate"):
    t = text_img(text, BLACK_IT, size, fg, pad=pad)
    im = Image.new("RGBA", t.size, bg); im.alpha_composite(t); im.save(OUT + f"/{name}.png")
plate("ОТКЛ", (30, 27, 23, 255), (240, 230, 208, 255), name="otkl")
plate("ДВЕРЬ\nЗАКРЫВАЙ!", (30, 27, 23, 255), (240, 230, 208, 255), size=84, name="door_plate")
# жёлтая наклейка
t1 = text_img("СЛОМАЛОСЬ?", BLACK_IT, 78, (35, 32, 28, 255), pad=0); t2 = text_img("@deduril", BLACK_IT, 92, (170, 28, 20, 255), pad=0)
st = Image.new("RGBA", (max(t1.width, t2.width) + 70, t1.height + t2.height + 80), (238, 224, 150, 255))
st.alpha_composite(t1, (35, 30)); st.alpha_composite(t2, (35, 40 + t1.height)); st.save(OUT + "/sticker.png")

# ---- шкала прибора ----
W, H = 720, 520
dial = Image.new("RGBA", (W, H), (226, 216, 190, 255)); d = ImageDraw.Draw(dial)
cx, cy, r = W // 2, int(H * 0.86), int(H * 0.62)
d.arc((cx - r, cy - r, cx + r, cy + r), 200, 340, fill=(40, 38, 34, 255), width=6)
d.arc((cx - r, cy - r, cx + r, cy + r), 305, 340, fill=(175, 34, 26, 255), width=22)
for i in range(0, 21):
    a = math.radians(200 + 140 * i / 20); long = i % 5 == 0
    r2 = r - (46 if long else 26)
    d.line((cx + math.cos(a) * r, cy + math.sin(a) * r, cx + math.cos(a) * r2, cy + math.sin(a) * r2), fill=(40, 38, 34, 255), width=7 if long else 4)
    if long:
        f = font(BOLD, 40); s = str(i * 5); bb = f.getbbox(s)
        d.text((cx + math.cos(a) * (r2 - 34) - (bb[2] - bb[0]) / 2, cy + math.sin(a) * (r2 - 34) - 26), s, font=f, fill=(40, 38, 34, 255))
f = font(BOLD, 34); s = "МБИТ/С"; bb = f.getbbox(s); d.text((cx - (bb[2] - bb[0]) / 2, cy - 150), s, font=f, fill=(90, 84, 74, 255))
dial.save(OUT + "/dial.png")
open(OUT + "/dial.json", "w").write('{"pivot_u": 0.5, "pivot_v": %.4f, "len_v": %.4f}' % (1 - cy / H, r / H))

# ---- плакат на стену ----
PW, PH = 900, 1200
p = Image.new("RGB", (PW, PH), (217, 164, 65)); d = ImageDraw.Draw(p)
sx, sy = int(PW * .62), int(PH * .36)
for i in range(0, 36, 2):
    a1, a2 = math.radians(i * 10), math.radians(i * 10 + 10)
    d.polygon([(sx, sy), (sx + math.cos(a1) * 2000, sy + math.sin(a1) * 2000), (sx + math.cos(a2) * 2000, sy + math.sin(a2) * 2000)], fill=(233, 185, 85))
# город
sky = [(0, 880), (0, 800), (80, 800), (80, 720), (160, 720), (160, 830), (215, 830), (215, 660), (300, 660), (300, 850), (380, 850),
       (380, 770), (460, 770), (460, 880), (580, 880), (580, 720), (655, 720), (655, 830), (900, 830), (900, 1200), (0, 1200)]
d.polygon(sky, fill=(47, 75, 78))
# солнце
R = 215
d.ellipse((sx - R * 1.22, sy - R * 1.22, sx + R * 1.22, sy + R * 1.22), fill=(246, 234, 208))
d.ellipse((sx - R * 1.16, sy - R * 1.16, sx + R * 1.16, sy + R * 1.16), outline=(179, 34, 28), width=26)
# башня
tx, tt, tb = sx, sy - 150, 1010
d.polygon([(tx - 26, tt), (tx + 26, tt), (tx + 120, tb), (tx - 120, tb)], outline=(38, 35, 30), width=8)
for k in range(1, 6):
    t = k / 6; y = tt + (tb - tt) * t; hw = 26 + 94 * t
    d.line((tx - hw, y, tx + hw, y), fill=(38, 35, 30), width=6)
d.line((tx - 26, tt, tx + 104, tb - 130), fill=(38, 35, 30), width=6); d.line((tx + 26, tt, tx - 104, tb - 130), fill=(38, 35, 30), width=6)
d.rectangle((tx - 14, tt - 28, tx + 14, tt), fill=(179, 34, 28)); d.line((tx, tt - 28, tx, tt - 100), fill=(38, 35, 30), width=8)
# лента
band = Image.new("RGBA", (1700, 120), (0, 0, 0, 0)); bd = ImageDraw.Draw(band)
bd.rectangle((0, 16, 1700, 120), fill=(110, 20, 16, 255)); bd.rectangle((0, 0, 1700, 104), fill=(179, 34, 28, 255))
bd.text((30, 14), "ВОЗДУХ · СВЯЗЬ ДЛЯ СВОИХ · ВОЗДУХ · СВЯЗЬ ДЛЯ СВОИХ", font=font(BLACK_IT, 62), fill=(246, 234, 208, 255))
band = band.rotate(22, expand=True, resample=Image.BICUBIC)
p.paste(band, (-330, 520), band)
# лозунг
def slog(text, bg, sh, pos, ang=8):
    t = text_img(text, BLACK_IT, 96, (246, 234, 208, 255), pad=22)
    b = Image.new("RGBA", (t.width + 16, t.height + 16), (0, 0, 0, 0)); bd = ImageDraw.Draw(b)
    bd.rectangle((14, 14, t.width + 14, t.height + 14), fill=sh); bd.rectangle((0, 0, t.width, t.height), fill=bg); b.alpha_composite(t)
    b = b.rotate(ang, expand=True, resample=Image.BICUBIC); p.paste(b, pos, b)
slog("СВЯЗЬ —", (179, 34, 28, 255), (38, 35, 30, 255), (40, 70))
slog("ДЛЯ СВОИХ!", (38, 35, 30, 255), (179, 34, 28, 255), (110, 180))
# старение бумаги
n = Image.effect_noise((PW, PH), 22).convert("RGB")
p = Image.blend(p, n, 0.10)
stain = Image.effect_noise((PW // 12, PH // 12), 60).resize((PW, PH), Image.BICUBIC).convert("RGB")
p = Image.blend(p, Image.composite(p, Image.new("RGB", (PW, PH), (150, 110, 60)), stain.convert("L").point(lambda v: 255 if v > 95 else 150)), 0.35)
p.save(OUT + "/poster.png")
print("textures ok")
