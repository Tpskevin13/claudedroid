"""Genera los PNG del logo de Claudedroid (mismo diseño que res/drawable/ic_foreground.xml).

Uso: python scripts/make_icons.py   (requiere Pillow)
"""
from pathlib import Path
from PIL import Image, ImageDraw

ORANGE = (0xD9, 0x77, 0x57, 255)
WHITE = (255, 255, 255, 255)
SS = 4  # supersampling para bordes suaves
ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"


def draw_logo(size, shape):
    """shape: 'square' (esquinas redondeadas), 'round' o 'full' (sin recorte)."""
    S = size * SS
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    if shape == "round":
        d.ellipse([0, 0, S - 1, S - 1], fill=ORANGE)
    elif shape == "square":
        d.rounded_rectangle([0, 0, S - 1, S - 1], radius=S * 0.22, fill=ORANGE)
    else:
        d.rectangle([0, 0, S, S], fill=ORANGE)

    # El área visible de 72 de un ícono adaptativo de 108 ocupa todo el PNG.
    k = S / 72.0
    def p(x, y):
        return ((x - 18) * k, (y - 18) * k)

    # Cabeza (semicírculo) con ojos huecos
    cx, cy, r = p(54, 60)[0], p(54, 60)[1], 22 * k
    d.pieslice([cx - r, cy - r, cx + r, cy + r], 180, 360, fill=WHITE)
    for ex in (45, 63):
        x, y = p(ex, 50)
        d.ellipse([x - 3 * k, y - 3 * k, x + 3 * k, y + 3 * k], fill=ORANGE)

    def line(a, b, w):
        d.line([p(*a), p(*b)], fill=WHITE, width=int(w * k))
        for pt in (a, b):  # puntas redondeadas
            x, y = p(*pt)
            d.ellipse([x - w * k / 2, y - w * k / 2, x + w * k / 2, y + w * k / 2], fill=WHITE)

    line((42, 42), (37, 32), 3)
    line((66, 42), (71, 32), 3)
    line((40, 67), (48, 73), 4)
    line((48, 73), (40, 79), 4)
    line((53, 79), (68, 79), 4)
    return img.resize((size, size), Image.LANCZOS)


SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

if __name__ == "__main__":
    for dpi, px in SIZES.items():
        out = RES / f"mipmap-{dpi}"
        draw_logo(px, "square").save(out / "ic_launcher.png")
        draw_logo(px, "round").save(out / "ic_launcher_round.png")
    (ROOT / "art").mkdir(exist_ok=True)
    draw_logo(512, "square").save(ROOT / "art/logo.png")
    print("Íconos generados.")
