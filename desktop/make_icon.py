"""Draws the Niko Kadi icon (the phone app's card on green baize) as nikokadi.ico."""
import sys
from pathlib import Path
from PIL import Image, ImageDraw

S = 1024  # drawn large, then scaled down for each icon size
k = S / 108  # the Android icon is drawn on a 108-unit grid

def rr(d, x0, y0, x1, y1, r, fill):
    d.rounded_rectangle([x0 * k, y0 * k, x1 * k, y1 * k], radius=r * k, fill=fill)

base = Image.new("RGBA", (S, S), (0, 0, 0, 0))
ImageDraw.Draw(base).rounded_rectangle([0, 0, S - 1, S - 1], radius=S * 0.2, fill="#0F3B2C")

card = Image.new("RGBA", (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(card)
rr(d, 32, 29, 82, 87, 5, "#0B130F")      # shadow
rr(d, 30, 25, 80, 83, 5, "#C9A45C")      # brass frame
rr(d, 34, 27.5, 76, 80.5, 3, "#F6F1E4")  # ivory face
# the heart: two circles and a point, matching the game's heart symbol
ox, oy = 39, 38
d.ellipse([(ox + 2) * k, (oy + 3) * k, (ox + 16) * k, (oy + 17) * k], fill="#B8323C")
d.ellipse([(ox + 14) * k, (oy + 3) * k, (ox + 28) * k, (oy + 17) * k], fill="#B8323C")
d.polygon([((ox + 2.6) * k, (oy + 12.5) * k), ((ox + 27.4) * k, (oy + 12.5) * k), ((ox + 15) * k, (oy + 29) * k)], fill="#B8323C")
card = card.rotate(8, resample=Image.BICUBIC, center=(S / 2, S / 2))

# zoom in a little: the Android grid leaves room for the launcher mask
icon = Image.alpha_composite(base, card.resize((int(S * 1.25),) * 2, Image.LANCZOS).crop((S // 8, S // 8, S // 8 + S, S // 8 + S)))
out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).with_name("nikokadi.ico")
icon.save(out, sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
icon.resize((256, 256), Image.LANCZOS).save(out.with_suffix(".png"))
print(out)
