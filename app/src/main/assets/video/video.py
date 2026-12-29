#!/usr/bin/env python3
"""Claudedroid's video maker: turns a list of scenes (JSON) into an MP4, on the phone.

    video.py render video.json [--draft]   makes the video (--draft: small and fast, to look at it)
    video.py sheet video.mp4 sheet.jpg     one picture with frames of a video, to check it
    video.py info file                     size, duration, sound
    video.py check                         whether what it needs is installed
    video.py voices recording.m4a texts.txt folder
                                           the user reading, cut and cleaned: a voice for each line

Each scene is encoded once and kept: after changing one, only that one is made again.
SKILL.md, next to this file, says what the JSON can have.
"""
import hashlib
import json
import math
import os
import re
import subprocess
import sys
import time
import wave

SIZES = {"9:16": (1080, 1920), "16:9": (1920, 1080), "1:1": (1080, 1080), "4:5": (1080, 1350)}
RATE = 48000
CACHE = os.path.expanduser("~/.claudedroid/video/cache")
FONTS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fonts")

WHITE = (255, 255, 255)


def blend(one, two, part):
    return tuple(int(a + (b - a) * part) for a, b in zip(one, two))


def look(base, colors, ink, soft, accent, accent2, **more):
    """base: the color behind; colors: the lights over it; ink and soft: the texts; accent and accent2: the gradient of what stands out."""
    result = dict(base=base, lights=colors, ink=ink, soft=soft, accent=accent, accent2=accent2, dark=(16, 14, 22), font="Poppins-ExtraBold", font2="Poppins-SemiBold",
                  scale=1.0, upper=False, marker=False, glow=False, shadow=False, dots=False, pattern=None, floating=None, edges=130)
    result.update(more)
    result.setdefault("card", WHITE if sum(ink) < 380 else blend(base, WHITE, 0.13))
    result.setdefault("strong", result["accent"])
    result.setdefault("strong2", result["accent2"])
    result.setdefault("bright", result["accent"])
    return result


STYLES = {
    "neon": look((9, 7, 24), [(104, 40, 255), (0, 150, 230), (225, 30, 150), (20, 60, 220)], WHITE, (206, 204, 232), (64, 232, 255), (255, 92, 214),
                 glow=True, pattern="floor", floating="sparks"),
    "minimal": look((251, 249, 246), [(255, 219, 194), (226, 222, 255), (255, 236, 214), (214, 236, 255)], (26, 24, 30), (104, 100, 112), (224, 92, 48), (245, 158, 66),
                    pattern="dots", edges=0, bright=(255, 170, 90)),
    "cinema": look((12, 11, 14), [(104, 64, 22), (26, 34, 60), (70, 36, 20), (30, 26, 40)], (252, 243, 226), (204, 190, 166), (238, 190, 104), (255, 232, 176),
                   font="EBGaramond-Bold", font2="EBGaramond-Bold", scale=1.12, pattern="film", floating="sparks", edges=200),
    "pixel": look((27, 16, 58), [(92, 44, 190), (18, 96, 150), (150, 40, 130), (40, 40, 140)], WHITE, (212, 200, 245), (98, 245, 158), (255, 222, 84),
                  font="JetBrainsMono-Bold", font2="JetBrainsMono-Bold", scale=0.86, dots=True, floating="squares"),
    "vivid": look((255, 86, 60), [(255, 168, 46), (212, 30, 150), (140, 40, 226), (255, 60, 110)], WHITE, (255, 236, 228), (255, 230, 92), (255, 255, 255),
                  marker=True, shadow=True, pattern="rings", edges=70, card=(150, 26, 104)),
    "ocean": look((4, 34, 74), [(0, 142, 190), (0, 196, 176), (16, 70, 170), (0, 110, 160)], WHITE, (204, 236, 244), (110, 246, 220), (134, 214, 255),
                  shadow=True, pattern="waves", floating="bubbles"),
    "retro": look((44, 12, 74), [(130, 30, 150), (240, 84, 96), (255, 140, 60), (90, 20, 130)], (255, 244, 222), (255, 214, 190), (255, 214, 84), (255, 112, 132),
                  font="Poppins-BlackItalic", scale=0.94, upper=True, shadow=True, pattern="sun", edges=110),
    "party": look((104, 36, 214), [(244, 60, 150), (255, 130, 60), (70, 84, 255), (220, 40, 190)], WHITE, (252, 232, 255), (255, 228, 78), (124, 255, 218),
                  marker=True, shadow=True, floating="confetti", edges=70),
    "paper": look((245, 236, 217), [(255, 250, 238), (232, 212, 180), (250, 240, 222), (226, 204, 170)], (52, 38, 30), (112, 90, 72), (186, 52, 42), (214, 108, 58),
                  font="EBGaramond-Bold", font2="EBGaramond-Bold", scale=1.14, pattern="paper", edges=40, bright=(255, 190, 120)),
}


def look_of(style):
    return STYLES[style]


class Problem(Exception):
    """Something the user or Claude can fix: shown without a traceback."""


def run(args):
    done = subprocess.run(args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if done.returncode:
        raise Problem("ffmpeg: " + done.stderr.decode("utf-8", "replace").strip()[-1500:])
    return done.stdout


def ffmpeg(*args):
    return run(["ffmpeg", "-hide_banner", "-v", "error", "-nostdin", "-y", *map(str, args)])


def probe(path):
    if not os.path.isfile(path):
        raise Problem("There is no file " + path)
    data = json.loads(run(["ffprobe", "-v", "error", "-show_format", "-show_streams", "-of", "json", path]))
    info = {"duration": float(data.get("format", {}).get("duration") or 0), "audio": False, "video": False}
    for stream in data.get("streams", []):
        if stream.get("codec_type") == "audio":
            info["audio"] = True
        if stream.get("codec_type") == "video" and not stream.get("disposition", {}).get("attached_pic"):
            width, height = stream["width"], stream["height"]
            turned = [d.get("rotation", 0) for d in stream.get("side_data_list", []) if "rotation" in d]
            if turned and int(turned[0]) % 180:
                width, height = height, width
            rates = []
            for name in ("avg_frame_rate", "r_frame_rate"):
                many, _, each = str(stream.get(name) or "0/1").partition("/")
                rates.append(float(many) / (float(each or 1) or 1))
            info.update(video=True, width=width, height=height, fps=stream.get("avg_frame_rate"), uneven=abs(rates[0] - rates[1]) > rates[1] * 0.05)
    return info


def number(value, name, low, high):
    try:
        value = float(value)
    except (TypeError, ValueError):
        raise Problem("%s has to be a number" % name)
    if not low <= value <= high:
        raise Problem("%s has to be between %g and %g" % (name, low, high))
    return value


# ---------------------------------------------------------------- drawing

def fonts(size, text, name="Poppins-ExtraBold"):
    """The app's own letters; the phone's for what they do not have (Chinese, arrows)."""
    from PIL import ImageFont
    size = max(8, int(size))
    own = os.path.join(FONTS, name + ".ttf")
    if os.path.isfile(own):
        font = ImageFont.truetype(own, size)
        empty = font.getmask("\uffff").getbbox(), bytes(font.getmask("\uffff"))
        if all(c.isspace() or (font.getmask(c).getbbox(), bytes(font.getmask(c))) != empty for c in set(text)):
            return font
    for name in ("NotoSansCJK-Regular.ttc", "NotoSansSC-Regular.otf", "msyhbd.ttc", "DroidSans-Bold.ttf", "Roboto-Bold.ttf", "arialbd.ttf", "Roboto-Regular.ttf", "DroidSans.ttf"):
        if name[:2] in ("No", "ms") and not any(ord(c) > 0x2E7F for c in text):
            continue
        for folder in ("/system/fonts", "/product/fonts", os.path.join(os.environ.get("PREFIX", "/usr"), "share/fonts/TTF"), "C:/Windows/Fonts"):
            path = os.path.join(folder, name)
            if not os.path.isfile(path):
                continue
            font = ImageFont.truetype(path, size)
            try:  # since Android 12 all the weights are in one file; the order of its axes changes
                font.set_variation_by_axes([800 if axis["maximum"] >= 700 else axis["default"] for axis in font.get_variation_axes()])
            except (OSError, AttributeError, ValueError, NotImplementedError):
                pass
            return font
    return ImageFont.load_default()


def clean(text):
    """Without emojis: the letters do not have them, and they would be empty boxes."""
    return "".join(c for c in str(text or "") if not (0x1F000 <= ord(c) <= 0x1FAFF or 0x2600 <= ord(c) <= 0x27BF or ord(c) in (0xFE0F, 0x200D))).strip()


def words_of(text, mark=True):
    """[(word, highlighted, glued to the one before)...] and None for each new line. *this* is highlighted; if nothing is, the last word."""
    words, on = [], False
    for number, line in enumerate(clean(text).split("\n")):
        if number:
            words.append(None)
        for word in line.split():
            pieces = [word]
            if " " not in line and any(ord(c) > 0x2E7F for c in word):
                pieces = re.findall(r"[\x21-\x29\x2b-\x7e]+|\*|.", word)
            for i, piece in enumerate(pieces):
                start = piece.startswith("*")
                if start:
                    on = True
                plain = piece.replace("*", "")
                if plain:
                    words.append([plain, on, i > 0])
                if piece.rstrip(".,;:!?").endswith("*") and (len(piece) > 1 or not start):
                    on = False
    real = [w for w in words if w]
    if mark and len(real) > 1 and not any(w[1] for w in real) and not any(w[2] for w in real):
        real[-1][1] = True
    return words


def layout(words, name, points, width):
    """Lines of about the same length: [[(word, highlighted, x, its width)...]...] and how wide each one is."""
    font = fonts(points, "".join(w[0] for w in words if w), name)
    space = font.getlength(" ")

    def wrap(limit):
        lines, x = [[]], 0
        for word in words:
            if word is None:
                lines.append([])
                x = 0
                continue
            long = font.getlength(word[0])
            gap = 0 if word[2] or not lines[-1] else space
            if lines[-1] and x + gap + long > limit:
                lines.append([])
                x = gap = 0
            lines[-1].append((word[0], word[1], x + gap, long))
            x += gap + long
        return [line for line in lines if line]

    best = wrap(width)
    low, high = width * 0.4, width
    for _ in range(7):
        middle = (low + high) / 2
        tried = wrap(middle)
        if len(tried) == len(best) and all(line[-1][2] + line[-1][3] <= middle for line in tried):
            best, high = tried, middle
        else:
            low = middle
    return font, best, [line[-1][2] + line[-1][3] for line in best]


def gradient(size, one, two):
    """From one color to the other, from corner to corner."""
    import numpy as np
    from PIL import Image
    across = np.linspace(0, 1, max(1, size[0]))[None, :] * 0.7 + np.linspace(0, 1, max(1, size[1]))[:, None] * 0.3
    pixels = np.array(one)[None, None, :] * (1 - across[..., None]) + np.array(two)[None, None, :] * across[..., None]
    return Image.fromarray(pixels.astype("uint8")).convert("RGBA")


def letters(text, font, ink, ink2=None, stroke=0, edge=None, glow=None, marker=None, shadow=0, dots=False):
    """A piece of text with what is around it. Returns the picture and where the text starts in it. marker: the color of a box behind."""
    from PIL import Image, ImageDraw, ImageFilter
    ascent, descent = font.getmetrics()
    pad = int(max(stroke * 2, font.size * (0.5 if glow else 0.22 if shadow or marker else 0.1))) + 4
    size = int(font.getlength(text)) + pad * 2, ascent + descent + pad * 2
    mask = Image.new("L", size, 0)
    if dots:  # drawn small and made big
        dot = max(2, int(font.size) // 15)
        tiny = font.font_variant(size=max(6, int(font.size) // dot))
        small = Image.new("L", (size[0] // dot + 1, size[1] // dot + 1), 0)
        ImageDraw.Draw(small).text((pad // dot, pad // dot), text, font=tiny, fill=255)
        small = small.point(lambda a: 255 if a > 100 else 0)
        mask.paste(small.resize((small.width * dot, small.height * dot), Image.NEAREST).crop((0, 0) + size))
    else:
        ImageDraw.Draw(mask).text((pad, pad), text, font=font, fill=255)
    picture = Image.new("RGBA", size, (0, 0, 0, 0))
    if marker:
        top, bottom = pad + ascent * 0.13, pad + ascent + descent * 0.72
        ImageDraw.Draw(picture).rounded_rectangle((pad - font.size * 0.1, top, size[0] - pad + font.size * 0.1, bottom), font.size * 0.14, fill=marker + (255,))
    if glow:
        light = Image.new("RGBA", size, glow + (0,))
        light.putalpha(mask.filter(ImageFilter.GaussianBlur(font.size * 0.16)).point(lambda a: int(a * 0.75)))
        picture = Image.alpha_composite(picture, light)
    if shadow:
        dark = Image.new("RGBA", size, (0, 0, 0, 0))
        moved = Image.new("L", size, 0)
        moved.paste(mask, (0, int(font.size * 0.045)))
        dark.putalpha(moved.filter(ImageFilter.GaussianBlur(font.size * 0.07)).point(lambda a: int(a * shadow)))
        picture = Image.alpha_composite(picture, dark)
    if stroke:
        ImageDraw.Draw(picture).text((pad, pad), text, font=font, fill=(edge or (0, 0, 0)) + (255,), stroke_width=stroke, stroke_fill=(edge or (0, 0, 0)) + (255,))
    fill = gradient(size, ink, ink2 or ink)
    fill.putalpha(mask)
    return Image.alpha_composite(picture, fill), pad


class Piece:
    """Something that comes in, stays and goes: a word, a card. move: how far below it starts."""

    def __init__(self, picture, x, y, start, end=None, move=0.0, pop=0.0, soft=0.42, leaves=True):
        self.picture, self.x, self.y, self.start, self.end = picture, x, y, start, end
        self.move, self.pop, self.soft, self.leaves = move, pop, soft, leaves

    def at(self, t):
        """What it looks like then: x, y, scale, opacity (0 to 255); None: it is not there."""
        if t < self.start or self.end is not None and t >= self.end:
            return None
        if self.soft <= 0:
            return self.x, self.y, 1.0, 255
        part = min(1.0, (t - self.start + 0.02) / self.soft)
        slow = 1 - (1 - part) ** 4
        scale = 1.0
        if self.pop:  # a little bigger than it is, and back
            back = part - 1
            scale = round(1 - self.pop * (1 - (1 + 2.7 * back ** 3 + 1.7 * back ** 2)), 3)
        opacity, y = min(1.0, part * 2.2), self.y + self.move * (1 - slow)
        if self.end is not None and self.leaves:
            going = max(0.0, 1 - (self.end - t) / 0.24)
            opacity *= 1 - going
            y -= self.move * 0.6 * going ** 2
        return self.x, int(round(y)), scale, int(opacity * 255)


def film(pieces, size, fps, length, work, name):
    """The pieces as a list of pictures, each one for as long as nothing changes. Returns the list for ffmpeg, x and y; None: nothing."""
    from PIL import Image
    pieces = [piece for piece in pieces if piece]
    if not pieces:
        return None
    left = max(0, int(min(p.x - p.picture.width * 0.06 for p in pieces)))
    top = max(0, int(min(p.y - max(0, p.move) * 0.6 - p.picture.height * 0.06 for p in pieces)))
    right = min(size[0], int(max(p.x + p.picture.width * 1.06 for p in pieces)) + 1)
    bottom = min(size[1], int(max(p.y + max(0, p.move) + p.picture.height * 1.06 for p in pieces)) + 1)
    area = even(right - left), even(bottom - top)
    before, runs = None, []
    for number in range(max(1, round(length * fps))):
        now = tuple(piece.at(number / fps) for piece in pieces)
        if now == before:
            runs[-1][1] += 1
            continue
        before = now
        picture = Image.new("RGBA", area, (0, 0, 0, 0))
        for piece, state in zip(pieces, now):
            if state is None or state[3] <= 0:
                continue
            x, y, scale, opacity = state
            drawn = piece.picture
            if scale != 1.0:
                drawn = drawn.resize((max(1, int(drawn.width * scale)), max(1, int(drawn.height * scale))), Image.BILINEAR)
                x += (piece.picture.width - drawn.width) / 2
                y += (piece.picture.height - drawn.height) / 2
            if opacity < 255:
                drawn = drawn.copy()
                drawn.putalpha(drawn.getchannel("A").point(lambda a: a * opacity // 255))
            x, y = int(x) - left, int(y) - top
            picture.alpha_composite(drawn, (max(0, x), max(0, y)), (max(0, -x), max(0, -y)))
        file = os.path.join(work, "%s%04d.png" % (name, len(runs)))
        picture.save(file, compress_level=1)
        runs.append([file, 1])
    listing = os.path.join(work, name + ".txt")
    with open(listing, "w", encoding="utf-8") as out:
        out.write("ffconcat version 1.0\n")
        for file, many in runs + [[runs[-1][0], 1]]:
            out.write("file '%s'\nduration %.6f\n" % (file.replace("\\", "/").replace("'", "'\\''"), many / fps))
    return listing, left, top


def title_pieces(size, look, title, subtitle, zone, align, big, own, start, end, picture=None):
    """The title, word by word, its second line, and a picture over them. own: over the style's background; if not, over a clip or a photo."""
    from PIL import Image, ImageDraw
    left, top, right, bottom = zone
    short = min(size)
    ink, second = (look["ink"], look["soft"]) if own else ((255, 255, 255), (236, 236, 240))
    title, subtitle = clean(title), clean(subtitle)
    if look["upper"]:
        title = title.upper()
    words = words_of(title)
    under = words_of(subtitle, False)
    shrink = 1.0
    while True:
        blocks = []
        if words:
            points = short * big * shrink * look["scale"]
            blocks.append((words, look["font"], points, layout(words, look["font"], points, right - left)))
        if under:
            points = short * 0.05 * max(shrink, 0.75)
            blocks.append((under, look["font2"], points, layout(under, look["font2"], points, right - left)))
        gap = short * 0.035
        icon = short * 0.24 * shrink if picture else 0
        total = sum(len(lines) * points * (1.16 if i == 0 and words else 1.36) for i, (_, _, points, (_, lines, _)) in enumerate(blocks)) + gap * (len(blocks) - 1) + (icon + gap * 1.5 if picture else 0)
        if (total <= bottom - top and all(max(wide) <= right - left for _, _, _, (_, _, wide) in blocks) and (not words or len(blocks[0][3][1]) <= 4)) or shrink < 0.4:
            break
        shrink *= 0.94
    y = top if align == "top" else bottom - total if align == "bottom" else (top + bottom - total) / 2
    pieces, at = [], start
    if picture:
        with Image.open(picture) as image:
            image = image.convert("RGBA")
            image.thumbnail((int(icon), int(icon)), Image.LANCZOS)
        pieces.append(Piece(image, int((left + right - image.width) / 2), int(y + (icon - image.height) / 2), at, end, short * 0.05, 0.35, 0.55))
        at += 0.12
        y += icon + gap * 1.5
    for i, (_, name, points, (font, lines, wide)) in enumerate(blocks):
        main = i == 0 and bool(words)
        step = points * (1.16 if main else 1.36)
        for line, long in zip(lines, wide):
            offset = (left + right - long) / 2
            if main:
                for text, marked, x, _ in line:
                    box = look["accent"] if marked and look["marker"] else None
                    colors = (look["dark"], None) if box else (look["accent"], look["accent2"]) if marked else (ink, None)
                    drawn, pad = letters(text, font, *colors, glow=look["accent"] if marked and look["glow"] else None, marker=box,
                                         shadow=0 if own and not look["shadow"] else 0.55, dots=look["dots"])
                    pieces.append(Piece(drawn, int(offset + x) - pad, int(y) - pad - int(points * 0.17), at, end, points * 0.55, 0.16))
                    at += 0.075
            else:
                text = " ".join(word[0] for word in line) if not any(ord(c) > 0x2E7F for c in line[0][0]) else "".join(word[0] for word in line)
                drawn, pad = letters(text, font, second, shadow=0 if own else 0.6)
                pieces.append(Piece(drawn, int((left + right - font.getlength(text)) / 2) - pad, int(y) - pad, at + 0.1, end, points * 0.6))
                at += 0.12
            y += step
        y += gap
    return pieces


def caption_pieces(size, look, text, start, long, low, said=None, own=True, end=None):
    """What the voice says, a phrase at a time: whole from the beginning, and each word lights up when it is said. low: the height of its middle. said: when each word is, as narrate wrote it; without it, a good guess by the length of each word. own: over the style's background; if not, over a clip or a photo. end: until when the last phrase stays."""
    words = [word for word in words_of(text, False) if word]
    if not words:
        return []
    weights = [len(word[0]) + 2.2 + (4 if word[0][-1] in ".!?:。！？" else 2 if word[0][-1] in ",;，、" else 0) for word in words]
    whole, now, times = sum(weights), start, []
    for weight in weights:
        times.append(now)
        now += long * weight / whole
    if said and len(said) == len(words):
        times = [start + at for at in said]
    points = min(size) * 0.052 * (1.12 if "Garamond" in look["font2"] else 1)
    ink, wide_limit = look["ink"] if own else (255, 255, 255), min(size[0] * 0.84, size[1] * 0.95)

    def lines_of(some):
        return len(layout([[words[i][0], False, words[i][2]] for i in some], look["font2"], points, wide_limit)[1])
    phrases, phrase = [], []
    for i, word in enumerate(words):
        if phrase and lines_of(phrase + [i]) > 2:
            carried = []
            while len(phrase) > 3 and len(words[phrase[-1]][0]) <= 3 and not words[phrase[-1]][2] and words[phrase[-1]][0].isalpha():
                carried.insert(0, phrase.pop())  # "of the" goes with what follows
            phrases.append(phrase)
            phrase = carried
        phrase.append(i)
        letters_in = sum((2 if words[k][2] else len(words[k][0]) + 1) for k in phrase)
        if word[0][-1] in ".!?;:。！？；：" and letters_in > 5 or word[0][-1] in ",，、" and letters_in > 24:
            phrases.append(phrase)
            phrase = []
    if phrase:
        phrases.append(phrase)
    if len(phrases) > 1 and len(phrases[-1]) == 1 and len(phrases[-2]) > 3 and words[phrases[-2][-1]][0][-1] not in ".!?;:,":
        phrases[-1].insert(0, phrases[-2].pop())  # no word alone at the end
    pieces, shadow = [], 0.65 if not own else 0.3 if sum(look["ink"]) > 380 else 0
    shown = [max(0.0, times[phrase[0]] - 0.12) for phrase in phrases]
    for number, phrase in enumerate(phrases):
        last = number == len(phrases) - 1
        until = end if last else shown[number + 1]
        font, lines, wide = layout([[words[i][0], False, words[i][2]] for i in phrase], look["font2"], points, wide_limit)
        step = points * 1.36
        y, order = low - step * len(lines) / 2, iter(phrase)
        for line, long_line in zip(lines, wide):
            for word, _, x, _ in line:
                lit, pad = letters(word, font, ink, shadow=shadow)
                waiting, inside = letters(word, font, ink)
                waiting.putalpha(waiting.getchannel("A").point(lambda a: a * 2 // 5))
                left, top = int((size[0] - long_line) / 2 + x), int(y + points * 0.1)
                begins = max(shown[number], times[next(order)] - 0.04)
                pieces.append(Piece(waiting, left - inside, top - inside, shown[number], until, 0, 0, 0.2, last))
                pieces.append(Piece(lit, left - pad, top - pad, begins, until, 0, 0, 0.3, last))
            y += step
    return pieces


def card_pieces(size, look, items, zone, start, end, every):
    """Facts in a grid ("4 GB | RAM") or a list of points."""
    from PIL import Image, ImageDraw, ImageFilter
    left, top, right, bottom = zone
    short, pieces = min(size), []
    pairs = [[clean(part) for part in str(item).split("|", 1)] for item in items]
    facts = all(len(pair) == 2 for pair in pairs)
    columns = (2 if size[0] <= size[1] else min(4, len(pairs))) if facts and len(pairs) > 1 else 1
    rows = math.ceil(len(pairs) / columns)
    gap = short * 0.032
    wide = (right - left - gap * (columns - 1)) / columns
    high = min((bottom - top - gap * (rows - 1)) / rows, short * (0.27 if facts else 0.17))
    y0 = top + (bottom - top - high * rows - gap * (rows - 1)) / 2
    light = look["card"] == WHITE
    for i, pair in enumerate(pairs):
        row, column = divmod(i, columns)
        alone = facts and columns == 2 and i == len(pairs) - 1 and len(pairs) % 2
        w, pad = right - left if alone else wide, int(short * 0.03)
        card = Image.new("RGBA", (int(w) + pad * 2, int(high) + pad * 2), (0, 0, 0, 0))
        box = (pad, pad, pad + w, pad + high)
        round_ = 0 if look["dots"] else short * 0.035
        ImageDraw.Draw(card).rounded_rectangle((box[0], box[1] + pad * 0.35, box[2], box[3] + pad * 0.35), round_, fill=(0, 0, 0, 60 if light else 110))
        card = card.filter(ImageFilter.GaussianBlur(pad * 0.4))
        ImageDraw.Draw(card).rounded_rectangle(box, round_, fill=look["card"] + (255,), outline=blend(look["card"], look["accent"], 0.45) + (255,), width=max(2, int(short * 0.0028)))
        if facts:
            points = high * 0.4
            while fonts(points, pair[0], look["font"]).getlength(pair[0]) > w - short * 0.07:
                points *= 0.94
            font = fonts(points, pair[0], look["font"])
            drawn, inside = letters(pair[0], font, look["strong"], look["strong2"], dots=look["dots"])
            card.alpha_composite(drawn, (max(0, int(pad + (w - font.getlength(pair[0])) / 2) - inside), max(0, int(pad + high * 0.36 - points * 0.75) - inside)))
            points = min(high * 0.17, short * 0.042)
            while fonts(points, pair[1], look["font2"]).getlength(pair[1]) > w - short * 0.05:
                points *= 0.94
            font = fonts(points, pair[1], look["font2"])
            drawn, inside = letters(pair[1], font, look["ink"])
            card.alpha_composite(drawn, (max(0, int(pad + (w - font.getlength(pair[1])) / 2) - inside), max(0, int(pad + high * 0.67) - inside)))
        else:
            text, side = " ".join(pair), high * 0.46
            middle = pad + high * 0.5
            x = pad + high * 0.28
            badge = gradient((int(side), int(side)), look["strong"], look["strong2"])
            shape = Image.new("L", badge.size, 0)
            ImageDraw.Draw(shape).rounded_rectangle((0, 0, side - 1, side - 1), 0 if look["dots"] else side * 0.32, fill=255)
            badge.putalpha(shape)
            ImageDraw.Draw(badge).line([(side * 0.27, side * 0.52), (side * 0.43, side * 0.68), (side * 0.74, side * 0.34)], fill=(255, 255, 255) if light else look["dark"], width=max(3, int(side * 0.12)), joint="curve")
            card.alpha_composite(badge, (int(x), int(middle - side / 2)))
            x += side + high * 0.24
            points = min(high * 0.33, short * 0.052)
            while fonts(points, text, look["font2"]).getlength(text) > pad + w - x - high * 0.2 and points > 10:
                points *= 0.95
            font = fonts(points, text, look["font2"])
            drawn, inside = letters(text, font, look["ink"])
            card.alpha_composite(drawn, (int(x) - inside, max(0, int(middle - points * 0.75) - inside)))
        x = left if alone else left + column * (wide + gap)
        pieces.append(Piece(card, int(x) - pad, int(y0 + row * (high + gap)) - pad, start + i * every, end, short * 0.07, 0.12, 0.5))
    return pieces


# ---------------------------------------------------------------- backgrounds

def lights(size, look, path):
    """Big soft lights over the style's color, larger than the video: they move behind everything."""
    import numpy as np
    from PIL import Image
    width, height = even(size[0] * 1.35), even(size[1] * 1.25)
    w, h = width // 8, height // 8
    across, down = np.meshgrid(np.linspace(0, width / height, w), np.linspace(0, 1, h))
    pixels = np.ones((h, w, 3)) * np.array(look["base"], float)
    wide = width / height
    for (x, y, r, strength), color in zip(((0.12, 0.16, 0.42, 0.85), (0.95, 0.42, 0.36, 0.75), (0.2, 0.92, 0.44, 0.8), (0.85, 0.98, 0.3, 0.55)), look["lights"]):
        near = np.exp(-(((across - x * wide) ** 2 + (down - y) ** 2) / (r * r * 0.5)))[..., None] * strength
        pixels = pixels * (1 - near) + np.array(color) * near
    picture = Image.fromarray(np.clip(pixels, 0, 255).astype("uint8")).resize((width, height), Image.BICUBIC)
    noise = np.random.default_rng(7).normal(0, 1.6, (height, width, 1))  # no visible bands
    Image.fromarray(np.clip(np.asarray(picture) + noise, 0, 255).astype("uint8")).save(path, compress_level=1)


def pattern(size, look, path):
    """What is still, over the lights: each style's drawing, and darker edges."""
    import numpy as np
    from PIL import Image, ImageDraw, ImageFilter
    width, height = size
    short, kind, accent = min(size), look["pattern"], look["accent"]
    layer = Image.new("RGBA", size, (0, 0, 0, 0))
    draw = ImageDraw.Draw(layer)
    if kind == "floor":  # lines that go away to the horizon
        horizon, line = height * 0.72, max(1, short // 540)
        for i in range(-14, 15):
            draw.line((width / 2 + i * width * 0.035, horizon, width / 2 + i * width * 0.33, height), fill=accent + (90,), width=line)
        y, step = horizon, short * 0.012
        while y < height:
            draw.line((0, y, width, y), fill=accent + (90,), width=line)
            y += step
            step *= 1.32
        fade = Image.fromarray((np.clip((np.linspace(0, 1, height)[:, None] - 0.72) / 0.28, 0, 1) * 200 * np.ones((1, width))).astype("uint8"))
        layer.putalpha(Image.composite(fade, Image.new("L", size, 0), layer.getchannel("A")).point(lambda a: a * 90 // 200))
    elif kind == "dots":
        step = short // 24
        for y in range(step // 2, height, step):
            for x in range(step // 2, width, step):
                draw.ellipse((x - 2, y - 2, x + 2, y + 2), fill=look["ink"] + (26,))
    elif kind == "sun":
        r, x, y = int(short * 0.40), width // 2, int(height * 0.80)
        disc = gradient((r * 2, r * 2), (255, 214, 92), (255, 84, 120)).rotate(-60)
        shape = Image.new("L", (r * 2, r * 2), 0)
        ImageDraw.Draw(shape).ellipse((0, 0, r * 2 - 1, r * 2 - 1), fill=150)
        for i in range(8):
            at = r * 0.9 + i * r * 0.15
            ImageDraw.Draw(shape).rectangle((0, at, r * 2, at + r * 0.012 * (i + 1)), fill=0)
        disc.putalpha(shape)
        layer.alpha_composite(disc, (x - r, min(y - r, height - r)))
    elif kind == "waves":
        for i in range(5):
            base = height * (0.74 + 0.06 * i)
            edge = [(x, base + short * 0.035 * math.sin(x / width * 6.5 + i * 1.9)) for x in range(0, width + 9, 8)]
            draw.polygon(edge + [(width, height), (0, height)], fill=blend(accent, (0, 60, 120), i / 5) + (34,))
    elif kind == "paper":
        random = np.random.default_rng(5)
        fibers = Image.fromarray(np.clip(random.normal(20, 13, (height // 2, width // 2)), 0, 70).astype("uint8")).resize(size)
        brown = Image.new("RGBA", size, (120, 84, 50, 0))
        brown.putalpha(fibers)
        layer = brown
        draw = ImageDraw.Draw(layer)
        inset = short * 0.045
        draw.rectangle((inset, inset, width - inset, height - inset), outline=look["ink"] + (120,), width=max(2, short // 360))
        draw.rectangle((inset * 1.3, inset * 1.3, width - inset * 1.3, height - inset * 1.3), outline=look["ink"] + (70,), width=1)
    elif kind == "rings":
        for i in range(1, 7):
            r = short * 0.2 * i
            draw.ellipse((width * 0.86 - r, height * 0.1 - r, width * 0.86 + r, height * 0.1 + r), outline=(255, 255, 255, 40), width=max(2, short // 200))
    if look["edges"]:
        down, across = np.mgrid[-1:1:complex(height // 8), -1:1:complex(width // 8)]
        dark = Image.fromarray((np.clip((across ** 2 * 0.6 + down ** 2 * 0.8) - 0.35, 0, 1) * look["edges"]).astype("uint8")).resize(size, Image.BICUBIC)
        shade = Image.new("RGBA", size, (0, 0, 0, 0))
        shade.putalpha(dark)
        layer = Image.alpha_composite(shade, layer)
    if kind == "film":  # as in the cinema
        ImageDraw.Draw(layer).rectangle((0, 0, width, height * 0.05), fill=(0, 0, 0, 255))
        ImageDraw.Draw(layer).rectangle((0, height * 0.95, width, height), fill=(0, 0, 0, 255))
    layer.save(path, compress_level=1)


def floating(size, look, path):
    """Small things that go up or fall, twice the same one over the other: it goes on for ever."""
    import numpy as np
    from PIL import Image, ImageDraw, ImageFilter
    width, height = size
    short, kind = min(size), look["floating"]
    random = np.random.default_rng(12)
    one = Image.new("RGBA", size, (0, 0, 0, 0))
    draw = ImageDraw.Draw(one)
    for _ in range({"confetti": 70, "squares": 60, "bubbles": 26}.get(kind, 44)):
        x, y, r = float(random.uniform(0, width)), float(random.uniform(short * 0.03, height - short * 0.03)), float(random.uniform(0.0015, 0.005)) * short
        color = [look["accent"], look["accent2"], (255, 255, 255)][int(random.integers(0, 3))]
        if kind == "confetti":
            r *= 2.6
            turn = float(random.uniform(0, 3.14))
            corners = [(x + math.cos(turn + a) * r * k, y + math.sin(turn + a) * r * k) for a, k in ((0.4, 1), (2.7, 1), (3.54, 1), (5.88, 1))]
            draw.polygon(corners, fill=color + (215,))
        elif kind == "squares":
            r = max(2, int(r))
            draw.rectangle((x, y, x + r * 2, y + r * 2), fill=color + (int(random.integers(60, 190)),))
        elif kind == "bubbles":
            r *= 3.2
            draw.ellipse((x - r, y - r, x + r, y + r), outline=(255, 255, 255, 90), width=max(1, short // 500), fill=(255, 255, 255, 16))
        else:
            draw.ellipse((x - r, y - r, x + r, y + r), fill=color + (int(random.integers(70, 200)),))
    if kind == "sparks":
        one = Image.alpha_composite(one.filter(ImageFilter.GaussianBlur(short * 0.006)), one)
    both = Image.new("RGBA", (width, height * 2), (0, 0, 0, 0))
    both.paste(one, (0, 0))
    both.paste(one, (0, height))
    both.save(path, compress_level=1)


TOP_WORDS = 0.169  # where the captions go in a tall video when something fills the rest: under the title


def frame_place(size, clip, titled, spoken=False):
    """Where a recording, its title and its captions go, without covering each other: one over the other, or side by side in a wide video. Returns inner size, x, y, the title's zone and the height of the captions."""
    (width, height), (wide, high) = size, clip
    margin, tall = int(min(size) * 0.075), height > width
    zone, low = None, height * (TOP_WORDS if tall else 0.875)
    top, bottom = margin, height * 0.965 if tall else height - margin
    if spoken and tall:
        top = height * 0.227
    elif spoken:
        bottom = height * 0.775
    if titled and width > height and wide < high:
        area, zone = (int(width * 0.58), top, width - margin, bottom), (margin, margin, int(width * 0.55), int(bottom))
    elif titled:
        zone = margin, int(height * 0.055), width - margin, int(height * (0.135 if spoken and tall else 0.183))
        area = margin, max(top, height * 0.205), width - margin, bottom
    else:
        area = margin, top, width - margin, bottom
    scale = min((area[2] - area[0]) / wide, (area[3] - area[1]) / high)
    inner = even(wide * scale), even(high * scale)
    return inner, int(area[0] + area[2] - inner[0]) // 4 * 2, int(area[1] + area[3] - inner[1]) // 4 * 2, zone, low


def device(size, look, inner, mask_path, body_path):
    """What holds a recording: a phone if it is tall. Its body with light and shadow, and the mask of its round corners. Returns how much bigger it is on each side."""
    from PIL import Image, ImageDraw, ImageFilter
    w, h = inner
    tall = h > w * 1.4
    corner = 0 if look["dots"] else int(w * 0.085) if tall else int(min(w, h) * 0.045)
    Image.new("L", inner, 0).save(mask_path)
    big = Image.new("L", (w * 2, h * 2), 0)
    ImageDraw.Draw(big).rounded_rectangle((0, 0, w * 2 - 1, h * 2 - 1), corner * 2, fill=255)
    big.resize(inner, Image.LANCZOS).save(mask_path)
    bezel, rim = max(4, int(w * (0.022 if tall else 0.008))), max(2, int(min(size) * 0.0035))
    pad = even(min(size) * 0.11)
    full = w + pad * 2, h + pad * 2
    outside = pad - bezel - rim

    def shape(inset, color, radius):
        layer = Image.new("RGBA", full, color[:3] + (0,))
        ImageDraw.Draw(layer).rounded_rectangle((inset, inset, full[0] - inset - 1, full[1] - inset - 1), max(0, radius), fill=color)
        return layer
    radius = corner + bezel + rim if corner else 0
    body = shape(outside, look["accent"] + (150,), radius).filter(ImageFilter.GaussianBlur(pad * 0.36)) if look["glow"] else Image.new("RGBA", full, (0, 0, 0, 0))
    shadow = Image.new("RGBA", full, (0, 0, 0, 0))
    shadow.paste(shape(outside, (0, 0, 0, 170 if sum(look["base"]) < 380 else 105), radius), (0, int(pad * 0.2)))
    body = Image.alpha_composite(body, shadow.filter(ImageFilter.GaussianBlur(pad * 0.24)))
    metal = gradient(full, blend(look["accent"], (255, 255, 255), 0.35), blend(look["accent2"], (90, 90, 100), 0.45))
    metal.putalpha(shape(outside, (0, 0, 0, 255), radius).getchannel("A"))
    body = Image.alpha_composite(body, metal)
    body = Image.alpha_composite(body, shape(outside + rim, (13, 13, 17, 255), radius - rim))
    body.save(body_path, compress_level=1)
    return pad


def shade(size, low, path):
    """A soft darkness behind the captions, over a clip or a photo."""
    import numpy as np
    from PIL import Image
    down = (np.arange(size[1])[:, None] - low) / (size[1] * 0.13)
    picture = Image.new("RGBA", size, (0, 0, 0, 0))
    picture.putalpha(Image.fromarray((np.exp(-down ** 2) * 135 * np.ones((1, size[0]))).astype("uint8")))
    picture.save(path, compress_level=1)


def scrim(size, side, path):
    """Darker where the title goes, over a clip or a photo."""
    import numpy as np
    from PIL import Image
    down = np.linspace(0, 1, size[1])[:, None]
    strength = {"top": np.clip(1 - down / 0.45, 0, 1), "bottom": np.clip((down - 0.5) / 0.5, 0, 1)}.get(side, np.ones_like(down) * 0.55) ** 0.9
    picture = Image.new("RGBA", size, (0, 0, 0, 0))
    picture.putalpha(Image.fromarray((strength * 175 * np.ones((1, size[0]))).astype("uint8")))
    picture.save(path, compress_level=1)


# ---------------------------------------------------------------- scenes

def even(value):
    return max(2, int(round(value)) // 2 * 2)


def found(name, where):
    path = os.path.abspath(os.path.expanduser(str(name or "")))
    if not os.path.isfile(path):
        raise Problem(where + "there is no file " + path)
    return path


def talk_end(path):
    """When a WAV stops talking: many voices leave a long silence at the end. None: it is another format."""
    import numpy as np
    try:
        with wave.open(path) as sound:
            if sound.getsampwidth() != 2:
                return None
            many, rate = sound.getnchannels(), sound.getframerate()
            samples = np.abs(np.frombuffer(sound.readframes(sound.getnframes()), "<i2").astype("int32"))
    except (wave.Error, EOFError):
        return None
    loud = np.flatnonzero(samples > max(200, int(samples.max() if len(samples) else 0) // 40))
    return float(loud[-1]) / many / rate if len(loud) else None


def check_scene(scene, index):
    where = "Scene %d: " % (index + 1)
    if not isinstance(scene, dict):
        raise Problem(where + "it has to be an object")
    kind = scene.get("type")
    if kind not in ("clip", "image", "text", "list"):
        raise Problem(where + 'type has to be "clip", "image", "text" or "list"')
    scene = dict(scene)
    if kind in ("clip", "image"):
        scene["file"] = found(scene.get("file"), where)
    if scene.get("picture"):
        scene["picture"] = found(scene["picture"], where)
    if scene.get("voice"):
        scene["voice"] = found(scene["voice"], where)
        info = probe(scene["voice"])
        if not info["audio"]:
            raise Problem(where + "there is no sound in " + scene["voice"])
        scene["_voice"] = talk_end(scene["voice"]) or info["duration"]
        scene.setdefault("duration", round(scene["_voice"] + 0.75, 2))
        try:  # the narrate tool leaves next to it what it says, and when
            with open(os.path.splitext(scene["voice"])[0] + ".json", encoding="utf-8") as file:
                spoken = json.load(file)
            scene.setdefault("say", str(spoken["text"]))
            scene["_words"] = [[str(word["word"]), float(word["at"])] for word in spoken["words"]]
        except (OSError, ValueError, KeyError, TypeError):
            pass
    if kind == "clip":
        info = probe(scene["file"])
        if not info["video"]:
            raise Problem(where + "that file has no video")
        scene["start"] = number(scene.get("start", 0), where + "start", 0, 1e6)
        scene["speed"] = number(scene.get("speed", 1), where + "speed", 0.25, 8)
        left = (info["duration"] - scene["start"]) / scene["speed"]
        if left <= 0.05:
            raise Problem(where + "start is after the end of the clip (%.1f s)" % info["duration"])
        scene.setdefault("duration", min(left, 600))
        scene["_sound"] = info["audio"] and not scene.get("mute")
        scene["_uneven"] = info["uneven"]
        scene["_size"] = (info["width"], info["height"])
        if scene.get("focus") is not None:
            focus = scene["focus"]
            if not isinstance(focus, list) or len(focus) != 3:
                raise Problem(where + "focus has to be [x, y, zoom], x and y from 0 to 1")
            scene["focus"] = [number(focus[0], where + "focus", 0, 1), number(focus[1], where + "focus", 0, 1), number(focus[2], where + "focus", 1, 4)]
    scene["duration"] = number(scene.get("duration", 3), where + "duration", 0.3, 600)
    if scene.get("fit", "blur") not in ("blur", "crop", "frame"):
        raise Problem(where + 'fit has to be "blur", "crop" or "frame"')
    if kind == "text" and not (scene.get("title") or scene.get("subtitle")):
        raise Problem(where + "a text scene needs a title")
    if kind == "list" and not (isinstance(scene.get("items"), list) and 1 <= len(scene["items"]) <= 8):
        raise Problem(where + "a list scene needs from 1 to 8 items")
    if scene.get("place", "top") not in ("top", "center", "bottom"):
        raise Problem(where + 'place has to be "top", "center" or "bottom"')
    return scene


def times_of(said, spoken):
    """When each word of the caption is said. None: the voice did not tell, or the caption says something else."""
    heard = iter(spoken or [])
    times = []
    for word in said.split():
        plain = re.sub(r"\W", "", word.lower())
        if not plain:  # a dash on its own
            times.append(times[-1] if times else 0.0)
            continue
        found_at, got = None, ""
        for text, at in heard:
            found_at = at if found_at is None else found_at
            got += re.sub(r"\W", "", text.lower())
            if len(got) >= len(plain):
                break
        if got != plain:
            return None
        times.append(found_at)
    return times or None


def heard_times(voice, said, work):
    """When each word is said, for a voice that did not tell: its length, over the part of the recording where someone talks."""
    import numpy as np
    path = os.path.join(work, "heard.wav")
    ffmpeg("-i", voice, "-ac", 1, "-ar", 16000, "-c:a", "pcm_s16le", path)
    with wave.open(path) as sound:
        samples = np.frombuffer(sound.readframes(sound.getnframes()), "<i2").astype("float32")
    step = 160  # a hundredth of a second
    loud = np.sqrt((samples[:len(samples) // step * step].reshape(-1, step) ** 2).mean(1))
    talks = loud > max(60.0, float(loud.max() if len(loud) else 0) * 0.03)
    quiet = 0
    for i, on in enumerate(list(talks) + [True]):  # a short silence is part of a word
        if on:
            if 0 < quiet < 12 and i > quiet:
                talks[i - quiet:i] = True
            quiet = 0
        else:
            quiet += 1
    words = said.split()
    places = np.flatnonzero(talks)
    if not words or len(places) < len(words):
        return None
    weights = np.array([len(re.sub(r"\W", "", word)) + 1.2 for word in words])
    starts = np.concatenate([[0], np.cumsum(weights)[:-1]]) / weights.sum() * len(places)
    # A sentence starts after a pause: the nearest one.
    pauses = [i for i in range(1, len(places)) if places[i] - places[i - 1] > 12]
    for i in range(1, len(words)):
        if words[i - 1][-1] in ".,;:?!" and pauses:
            near = min(pauses, key=lambda pause: abs(pause - starts[i]))
            if abs(near - starts[i]) < 45:
                starts[i:] = near + (starts[i:] - starts[i]) * (len(places) - near) / max(1.0, len(places) - starts[i])
    return [round(float(places[min(len(places) - 1, int(at))]) / 100, 2) for at in starts]


def make_scene(scene, size, fps, look, change, draft, path, work, begin, whole, final, logo=None, progress=False):
    """begin: when it starts in the video: what moves behind goes on from one scene to the next. final: it is the last one, nothing leaves."""
    from PIL import Image, ImageOps
    width, height = size
    short = min(size)
    frames = max(1, round(scene["duration"] * fps))
    length = frames / fps
    inputs, graph = [], []

    def add(*args):
        inputs.extend(map(str, args))
        return inputs.count("-i") - 1

    def still(picture):
        return add("-loop", 1, "-framerate", fps, "-t", length + 0.2, "-i", picture)

    def drawn(name, maker, *args):
        """Every scene uses the same ones."""
        picture = os.path.join(work, name + ".png")
        if not os.path.isfile(picture):
            maker(size, look, *args, picture)
        return picture

    def behind():
        now = "(t+%.3f)" % begin
        graph.append("[%d:v]crop=%d:%d:x='(iw-ow)*(0.5+0.5*sin(%s*0.42))':y='(ih-oh)*(0.5+0.5*cos(%s*0.33))'[lights]"
                     % (still(drawn("lights", lights)), width, height, now, now))
        graph.append("[lights][%d:v]overlay=0:0[still]" % still(drawn("pattern", pattern)))
        if look["floating"]:
            speed = height * (0.075 if look["floating"] == "confetti" else 0.03)
            y = "-H+mod(%s*%g,H)" % (now, speed) if look["floating"] == "confetti" else "-mod(%s*%g,H)" % (now, speed)
            graph.append("[still][%d:v]overlay=0:'%s'[behind]" % (still(drawn("floating", floating)), y))
        else:
            graph.append("[still]null[behind]")

    def comes(y, far):
        """How something big comes from below and leaves."""
        moves = "%d+%d*pow(1-min(t/0.65,1),4)" % (y, far)
        return moves if final else moves + "+%d*pow(max(0,(t-%g)/0.28),3)" % (far, length - 0.28)

    kind, fit, zone = scene["type"], scene.get("fit", "blur"), None
    titled = bool(scene.get("title") or scene.get("subtitle"))
    side = scene.get("place", "top")
    said, tall = clean(scene.get("say")), height > width
    spoken = bool(said or scene.get("captions"))
    low = height * (0.77 if tall else 0.875)  # over what TikTok and Instagram write at the bottom
    own = kind in ("text", "list") or kind == "clip" and fit == "frame"
    if kind in ("text", "list"):
        behind()
        graph.append("[behind]null[base]")
    elif kind == "clip":
        # A recording of the screen has no frames while nothing moves: from a little before, to have the one that was there.
        early = min(scene["start"], 12) if scene["_uneven"] else 0
        clip = add("-ss", scene["start"] - early, "-t", early + length * scene["speed"] + 0.5, "-i", scene["file"])
        ready = "[%d:v]fps=%g:start_time=0,trim=start=%g,setpts=(PTS-STARTPTS)/%g,fps=%g,tpad=stop_mode=clone:stop_duration=%g" % (clip, fps, early, scene["speed"], fps, length)
        wide, high = scene["_size"]

        def closer(w, h):
            """The camera goes to the part that matters."""
            if not scene.get("focus"):
                return ""
            x, y, zoom = scene["focus"]
            part = "clip((on/%g-0.9)/0.9,0,1)" % fps
            return ",zoompan=z='1+%g*%s*%s*(3-2*%s)':x='iw*%g-iw/zoom/2':y='ih*%g-ih/zoom/2':d=1:s=%dx%d:fps=%g" % (zoom - 1, part, part, part, x, y, w, h, fps)
        if fit == "crop":
            graph.append(ready + ",scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d%s[base]" % (width, height, width, height, closer(width, height)))
        elif fit == "frame":
            inner, x, y, zone, low = frame_place(size, (wide, high), titled, spoken)
            name = "%dx%d" % inner
            mask, body = os.path.join(work, "mask%s.png" % name), os.path.join(work, "body%s.png" % name)
            pad = device(size, look, inner, mask, body)
            behind()
            graph.append(ready + (closer(*inner) or ",scale=%d:%d" % inner) + ",format=rgba[plain]")
            graph.append("[%d:v]format=gray[mask]" % still(mask))
            graph.append("[plain][mask]alphamerge[round]")
            graph.append("[%d:v][round]overlay=%d:%d:format=auto[held]" % (still(body), pad, pad))
            graph.append("[behind][held]overlay=x=%d:y='%s'[base]" % (x - pad, comes(y - pad, int(height * 0.75))))
        else:
            graph.append(ready + ",split[one][two]")
            graph.append("[one]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,boxblur=4:2,scale=%d:%d,eq=brightness=-0.12[soft]"
                         % (even(width / 8), even(height / 8), even(width / 8), even(height / 8), width, height))
            graph.append("[two]scale=%d:%d:force_original_aspect_ratio=decrease:force_divisible_by=2[sharp]" % (width, height))
            graph.append("[soft][sharp]overlay=(W-w)/2:(H-h)/2[base]")
    else:
        move = scene.get("move", "in")
        picture = os.path.join(work, "picture.jpg")
        with Image.open(scene["file"]) as image:
            image.draft("RGB", (width * 2, height * 2))  # a big photo does not need to be whole in memory
            image = ImageOps.exif_transpose(image).convert("RGB")
            big = even(width * 1.14), even(height * 1.14)
            if fit == "crop" or abs(image.width / image.height - width / height) < 0.12:
                image = ImageOps.fit(image, big, Image.LANCZOS)
            else:
                from PIL import ImageEnhance, ImageFilter
                soft = ImageOps.fit(image, (big[0] // 8, big[1] // 8)).filter(ImageFilter.GaussianBlur(6)).resize(big)
                soft = ImageEnhance.Brightness(soft).enhance(0.6)
                sharp = ImageOps.contain(image, (width, height), Image.LANCZOS)
                soft.paste(sharp, ((big[0] - sharp.width) // 2, (big[1] - sharp.height) // 2))
                image = soft
            image.save(picture, quality=93)
        if move in ("left", "right", "none"):
            part = {"left": "(1-t/%g)" % length, "right": "(t/%g)" % length, "none": "0.5"}[move]
            graph.append("[%d:v]crop=%d:%d:x='(iw-ow)*%s':y='(ih-oh)/2'[base]" % (still(picture), width, height, part))
        else:
            part = "on/%d" % frames if move == "in" else "(1-on/%d)" % frames
            # From twice the size: at the size of the video, a slow zoom trembles.
            graph.append("[%d:v]scale=%d:%d,zoompan=z='1.02+0.12*%s':x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':d=%d:s=%dx%d:fps=%g[base]"
                         % (add("-i", picture), width * 2, height * 2, part, frames + 2, width, height, fps))

    last = "base"
    if titled and not own:
        graph.append("[base][%d:v]overlay=0:0[shaded]" % still(drawn("scrim-" + side, lambda size, look, picture: scrim(size, side, picture))))
        last = "shaded"

    if spoken and not own:
        graph.append("[%s][%d:v]overlay=0:0[quiet]" % (last, still(drawn("shade", lambda size, look, picture: shade(size, low, picture)))))
        last = "quiet"

    margin, ends = int(short * 0.075), None if final else length
    if kind == "list" and spoken and tall and titled:
        low = height * TOP_WORDS
    layers = []
    if titled or kind == "list":
        floor = height * (0.68 if spoken and tall else 0.76 if spoken or tall else 0.92)
        if kind == "text":
            area, align, big = (margin, int(height * 0.1), width - margin, int(floor)), "middle", 0.142
        elif kind == "list":
            area, align, big = (margin, int(height * (0.055 if spoken and tall else 0.09)), width - margin, int(height * (0.135 if spoken and tall else 0.26 if tall else 0.3))), "middle", 0.1
        elif zone:
            area, align, big = zone, "middle", 0.1
        else:
            area = margin, int(height * 0.09), width - margin, int(height * (0.68 if spoken and tall else 0.78 if tall else 0.8 if spoken else 0.92))
            align, big = {"top": "top", "bottom": "bottom", "center": "middle"}[side], 0.115
        pieces = title_pieces(size, look, scene.get("title"), scene.get("subtitle"), area, align, big, own, 0.06, ends, scene.get("picture"))
        if kind == "list":
            items = scene["items"]
            under = height * 0.225 if low == height * TOP_WORDS else area[3] + short * 0.03 if titled else height * 0.1
            every = min(0.55, max(0.12, (length - 1.6) / len(items)))
            pieces += card_pieces(size, look, items, (margin, under, width - margin, height * (0.8 if low == height * TOP_WORDS else 0.68 if spoken and tall else 0.76 if spoken else 0.88)), 0.35, ends, every)
        layers.append(("title", pieces))
    captions = []
    if said:
        said_at = times_of(said, scene.get("_words")) or scene.get("voice") and not re.search("[\u2e80-\uffef]", said) and heard_times(scene["voice"], said, work)
        captions += caption_pieces(size, look, said, 0.2 if scene.get("_voice") else 0.1, min(scene.get("_voice") or length, length - 0.25), low, said_at, own, ends)
    for caption in scene.get("captions") or []:
        start = number(caption.get("from", 0), "captions: from", 0, 600)
        end = min(length, number(caption.get("to", length), "captions: to", 0, 600))
        if end > start:
            captions += caption_pieces(size, look, clean(caption.get("text")), start, end - start, low, None, own, end)
    layers.append(("words", captions))
    for name, pieces in layers:
        made = film(pieces, size, fps, length, work, name)
        if made:
            listing, x, y = made
            graph.append("[%d:v]fps=%g,format=rgba[%s]" % (add("-f", "concat", "-safe", 0, "-i", listing), fps, name))
            graph.append("[%s][%s]overlay=%d:%d:eof_action=repeat[with%s]" % (last, name, x, y, name))
            last = "with" + name
    accent = "0x%02x%02x%02x" % look["accent"]
    if logo:
        side = even(short * 0.1)
        graph.append("[%d:v]scale=%d:%d:force_original_aspect_ratio=decrease,format=rgba,colorchannelmixer=aa=0.9[logo]" % (still(logo), side, side))
        graph.append("[%s][logo]overlay=x=W-w-%d:y=%d[branded]" % (last, side // 3, side // 3))
        last = "branded"
    if progress:
        graph.append("color=c=%s:s=%dx%d:r=%g:d=%g[bar]" % (accent, width, even(height / 190), fps, length + 0.2))
        graph.append("[%s][bar]overlay=x='-W+W*(%g+t)/%g':y=H-h[measured]" % (last, begin, whole))
        last = "measured"
    if change == "wipe":  # a sheet of the style's color passes from one scene to the next
        soft = min(0.3, length / 5)
        graph.append("color=c=%s:s=%dx%d:r=%g:d=%g[sheet]" % (accent, width, height, fps, length + 0.2))
        graph.append("[%s][sheet]overlay=y=0:x='if(lt(t,%g),W*t/%g,if(gt(t,%g),-W+W*(t-%g)/%g,W))'[wiped]" % (last, soft, soft, length - soft, length - soft, soft))
        last = "wiped"
    ending = ""
    if change in ("fade", "flash") or change == "smooth" and not own:
        soft = min(0.25 if change != "smooth" else 0.16, length / 5)
        color = "white" if change == "flash" else "0x%02x%02x%02x" % look["base"]
        ending = ",fade=t=in:st=0:d=%g:color=%s" % (soft, color) + ("" if final else ",fade=t=out:st=%g:d=%g:color=%s" % (length - soft, soft, color))
    graph.append("[%s]format=yuv420p%s,setsar=1[out]" % (last, ending))
    unfinished = path + ".part.mp4"
    ffmpeg(*inputs, "-filter_complex", ";".join(graph), "-map", "[out]", "-frames:v", frames, "-r", fps, "-an",
           "-c:v", "libx264", "-preset", "ultrafast" if draft else "veryfast", "-crf", 28 if draft else 19, "-g", int(fps * 2),
           "-video_track_timescale", 90000, "-pix_fmt", "yuv420p", unfinished)
    os.replace(unfinished, path)  # a cut in the middle does not leave half a scene


# ---------------------------------------------------------------- sound

MOODS = {  # beats per minute, chords (semitones from A2), drums (0: none), how bright, swing
    "electronic": (122, ((0, 3, 7), (-4, 0, 3), (3, 7, 10), (-2, 2, 5)), 1.0, 1.0, 0.0),
    "happy": (112, ((3, 7, 10), (-2, 2, 5), (0, 3, 7), (-4, 0, 3)), 0.85, 0.85, 0.0),
    "calm": (76, ((0, 3, 7), (5, 8, 12), (-4, 0, 3), (-2, 2, 5)), 0.0, 0.4, 0.0),
    "epic": (92, ((0, 3, 7), (-4, 0, 3), (-2, 2, 5), (-5, -1, 2)), 0.9, 0.7, 0.0),
    "lofi": (80, ((0, 3, 7, 10), (5, 8, 12, 15), (-2, 2, 5, 8), (3, 7, 10, 14)), 0.6, 0.3, 0.16),
}


def compose(mood, seconds, path):
    """Music made here: nobody can claim it. Each sound is made once, with its room, and put where it goes."""
    import numpy as np
    tempo, chords, drums, bright, swing = MOODS[mood]
    # A whole number of bars that ends with the video, at nearly that tempo.
    bars = max(1, round(seconds / (240 / tempo)))
    bar = min(max(seconds / bars, 200 / tempo), 290 / tempo)
    beat = bar / 4
    count = int((seconds + 0.5) * RATE)
    random = np.random.default_rng(3)
    tones, hits = np.zeros((2, count), "float32"), np.zeros((2, count), "float32")

    def room(sound, length, wet):
        """With an echo of a room, different on each side."""
        size = len(sound) + int(length * RATE)
        n = 2 ** math.ceil(math.log2(size))
        t = np.arange(int(length * RATE)) / RATE
        whole = np.fft.rfft(sound, n)
        sides = []
        for _ in range(2):
            tail = random.normal(0, 1, len(t)) * np.exp(-t * 5.5 / length)
            tail = np.convolve(tail, np.ones(6) / 6, "same")  # a room is not bright
            tail /= math.sqrt(float((tail ** 2).sum()))
            far = np.fft.irfft(whole * np.fft.rfft(tail, n), n)[:size]
            far[:len(sound)] += sound / max(wet, 1e-6)
            sides.append(far * wet)
        return np.stack(sides).astype("float32")

    def put(where, sound, at, volume, side=0.0):
        start = int(at * RATE)
        if start >= count or start < 0:
            return
        end = min(count, start + sound.shape[-1])
        where[0, start:end] += sound[0, :end - start] * volume * (1 - max(0, side))
        where[1, start:end] += sound[1, :end - start] * volume * (1 + min(0, side))

    made = {}

    def instrument(kind, note, length):
        key = kind, note, round(length, 3)
        if key in made:
            return made[key]
        t = np.arange(int(length * RATE)) / RATE
        pitch = 110 * 2 ** (note / 12)
        sound = np.zeros(len(t))
        if kind == "pad":  # three saws a little out of tune, with the high part soft
            for off in (0.996, 1.0, 1.0045):
                for k in range(1, 9):
                    if pitch * k < 5000:
                        sound += np.sin(2 * np.pi * pitch * off * k * t + k * off * 40) / k * math.exp(-k * (0.75 - 0.5 * bright))
            sound *= np.minimum(1, t / (length * 0.2)) * np.minimum(1, (length - t) / (length * 0.25)) / 3
            result = room(sound, 0.9, 0.5)
        elif kind == "bass":
            for k in range(1, 7):
                sound += np.sin(2 * np.pi * pitch * k * t) / k ** 1.3 * np.exp(-t * k * (3 if bright < 0.5 else 5))
            sound *= np.minimum(1, t / 0.006) * np.minimum(1, (length - t) / 0.03)
            result = np.stack([sound, sound]).astype("float32")
        else:  # the high part of a plucked string goes away first
            for k in range(1, 12):
                if pitch * k < 12000:
                    sound += np.sin(2 * np.pi * pitch * k * t) / k ** (1.5 - 0.5 * bright) * np.exp(-t * (3.5 + k * (3.2 - 1.6 * bright)))
            sound *= np.minimum(1, t / 0.003) * np.minimum(1, (length - t) / 0.05)
            result = room(sound, 0.7, 0.42)
        made[key] = result
        return result

    def noise(length, fade, low):
        """low: how much of the low part is taken away."""
        t = np.arange(int(length * RATE)) / RATE
        sound = random.normal(0, 1, len(t) + low)
        sound = sound[low:] - np.convolve(sound, np.ones(low + 1) / (low + 1), "valid") if low else sound
        return sound[:len(t)] * np.exp(-t * fade)

    t = np.arange(int(0.42 * RATE)) / RATE
    kick = np.sin(2 * np.pi * (46 * t + 3.6 * (1 - np.exp(-t * 32)))) * np.exp(-t * 8.5) * np.minimum(1, (0.42 - t) / 0.05)
    kick[:240] += random.normal(0, 0.25, 240) * np.linspace(1, 0, 240)
    kick = np.stack([kick, kick]).astype("float32")
    clap = np.zeros(int(0.24 * RATE))
    for i, at in enumerate((0, 0.011, 0.023)):
        part = noise(0.2, 24 if i == 2 else 90, 14)
        clap[int(at * RATE):int(at * RATE) + len(part)] += part
    clap = room(clap * 0.5, 0.35, 0.4)
    hat = np.stack([noise(0.06, 75, 5)] * 2).astype("float32") * 0.5
    open_hat = np.stack([noise(0.2, 17, 5)] * 2).astype("float32") * 0.45
    boom = room(np.sin(2 * np.pi * (38 * t + 5 * (1 - np.exp(-t * 20)))) * np.exp(-t * 7), 1.1, 0.5) if mood == "epic" else kick
    crash = room(noise(1.3, 3.2, 4) * 0.35, 0.8, 0.5)
    rise = noise(bar, 0, 8)
    rise = np.stack([rise * np.linspace(0, 1, len(rise)) ** 3 * 0.35] * 2).astype("float32")

    kicks = []
    for number_of_bar in range(bars + 1):
        at = number_of_bar * bar
        if at >= seconds:
            break
        chord = chords[number_of_bar % len(chords)]
        # Softly first, then everything, a rest in the middle, and everything again.
        place = number_of_bar / bars
        first, rest = number_of_bar < min(2, bars // 5), bars >= 12 and 0.5 <= place < 0.5 + 2 / bars
        last = number_of_bar >= bars - 1
        full = not first and not rest
        for i, note in enumerate(chord):
            put(tones, instrument("pad", note + 12, bar * 1.12), at, 0.16, (i - 1) * 0.35)
        if full or not drums:
            if mood in ("electronic", "happy"):
                line = [(i * 0.5 + 0.25 if mood == "electronic" and i % 2 == 0 else i * 0.5, chord[0]) for i in range(8)]
            else:
                line = [(0, chord[0]), (2.5, chord[0])] if drums else [(0, chord[0])]
            for step, note in line:
                long = beat * (0.45 if len(line) == 8 else 1.4)
                put(tones, instrument("bass", note, long), at + step * beat, 0.34)
        pattern = (0, 2, 1, 2, 0, 2, 1, 3) if bright > 0.6 else (0, 1, 2, 1)
        steps = 16 if bright > 0.6 else 8
        for i in range(steps):
            if (i * 5 + number_of_bar * 3) % 8 < (5 if bright > 0.6 else 4) and not (last and i > steps // 2):
                step = pattern[(i + number_of_bar) % len(pattern)]
                note = chord[step % len(chord)] + 24 + (12 if step >= len(chord) or full and i % 8 == 6 else 0)
                when = at + (i + (swing if i % 2 else 0)) * bar / steps
                volume, side = 0.13 * (1 if i % 4 == 0 else 0.72), math.sin(i * 1.7) * 0.6
                sound = instrument("pluck", note, beat * 1.1)
                put(tones, sound, when, volume, side)
                put(tones, sound, when + beat * 0.75, volume * 0.34, -side)
        if drums and full:
            if (number_of_bar == min(2, bars // 5) or number_of_bar and number_of_bar % 8 == 0):
                put(hits, crash, at, 0.5)
            for i in range(4):
                when = at + i * beat
                if drums > 0.8 and mood != "epic" or i in (0, 2):
                    put(hits, boom if i == 0 else kick, when, 0.62 * drums)
                    kicks.append(when)
                if i in (1, 3):
                    put(hits, clap, when, 0.30 * drums)
                put(hits, hat, when, 0.11 * drums, 0.3)
                put(hits, open_hat if drums > 0.8 and mood != "epic" else hat, when + beat * (0.5 + swing), 0.13 * drums, -0.3)
                if bright > 0.6:
                    put(hits, hat, when + beat * 0.25, 0.05 * drums, 0.5)
                    put(hits, hat, when + beat * 0.75, 0.06 * drums, -0.5)
        elif drums:
            put(hits, rise, at, 0.22)
    down = np.ones(count, "float32")  # everything makes room for the kick
    shape = 1 - (0.55 if bright > 0.6 else 0.3) * np.exp(-np.arange(int(0.4 * RATE)) / RATE * 9)
    for when in kicks:
        start = int(when * RATE)
        end = min(count, start + len(shape))
        down[start:end] = np.minimum(down[start:end], shape[:end - start])
    both = tones * down + hits
    both = np.tanh(both * (1.1 / max(0.01, float(np.percentile(np.abs(both[:, ::50]), 99.5)))))
    both *= 0.85 / max(0.01, float(np.abs(both).max()))
    with wave.open(path, "wb") as out:
        out.setnchannels(2)
        out.setsampwidth(2)
        out.setframerate(RATE)
        out.writeframes((both.T * 32767).astype("<i2").tobytes())


# As a radio does: no rumble, less of the box, clearer words, no hissing, and an even volume.
CLEAR = ("highpass=f=75,equalizer=f=280:t=q:w=1:g=-2.5,equalizer=f=3200:t=q:w=1.1:g=2.5,treble=g=3:f=7500,deesser=i=0.35,"
         "acompressor=threshold=0.09:ratio=3:attack=8:release=140:makeup=1.6,")


def make_sound(spec, scenes, starts, total, work, path):
    """The clips' own sound, the voices and the music, at the volume social networks use. False: there is none."""
    inputs, graph, own, voices = [], [], [], []
    count = 0
    for scene, start in zip(scenes, starts):
        if scene.get("_sound"):
            speed, length = scene["speed"], scene["duration"]
            inputs += ["-ss", scene["start"], "-t", length * speed, "-i", scene["file"]]
            tempo, left = "", speed
            while left > 2 or left < 0.5:
                step = 2 if left > 2 else 0.5
                tempo += "atempo=%g," % step
                left /= step
            graph.append("[%d:a]%satempo=%g,aresample=%d,aformat=channel_layouts=stereo,volume=%g,afade=t=in:d=0.08,afade=t=out:st=%g:d=0.15,adelay=%d:all=1[a%d]"
                         % (count, tempo, left, RATE, number(scene.get("volume", 1), "volume", 0, 4), max(0, length - 0.15), start * 1000, count))
            own.append("[a%d]" % count)
            count += 1
        if scene.get("voice"):
            inputs += ["-i", scene["voice"]]
            graph.append(("[%d:a]aresample=%d,aformat=channel_layouts=stereo," + CLEAR + "loudnorm=I=-15:TP=-2,aresample=%d,adelay=%d:all=1[a%d]")
                         % (count, RATE, RATE, (start + 0.2) * 1000, count))
            voices.append("[a%d]" % count)
            count += 1
    music = spec.get("music")
    song = None
    if music:
        music = {"mood": music} if isinstance(music, str) else dict(music)
        if music.get("file"):
            song = os.path.abspath(os.path.expanduser(music["file"]))
            if not probe(song)["audio"]:
                raise Problem("There is no sound in " + song)
            inputs += ["-stream_loop", -1]
        else:
            if music.get("mood") not in MOODS:
                raise Problem("music has to be one of: %s, or {\"file\": \"...\"}" % ", ".join(MOODS))
            song = os.path.join(work, "music.wav")
            compose(music["mood"], total, song)
        inputs += ["-i", song]
        volume = number(music.get("volume", 0.35 if own or voices else 1), "music: volume", 0, 4)
        graph.append("[%d:a]aresample=%d,aformat=channel_layouts=stereo,atrim=0:%g,loudnorm=I=-15:TP=-2,aresample=%d,volume=%g,afade=t=in:d=0.4,afade=t=out:st=%g:d=1.4[song]"
                     % (count, RATE, total, RATE, volume, max(0, total - 1.4)))
    parts = list(own)
    if voices:
        graph.append("%samix=inputs=%d:normalize=0:duration=longest,apad=whole_dur=%g[voice]" % ("".join(voices), len(voices), total))
        if song:  # the music goes down while someone talks
            graph.append("[voice]asplit[voice1][voice2]")
            graph.append("[song][voice2]sidechaincompress=threshold=0.02:ratio=5:attack=60:release=500[low]")
            parts += ["[voice1]", "[low]"]
        else:
            parts.append("[voice]")
    elif song:
        parts.append("[song]")
    if not parts:
        return False
    graph.append("%samix=inputs=%d:normalize=0:duration=longest,apad,atrim=0:%g,loudnorm=I=-14:TP=-1.5:LRA=11,aresample=%d[out]"
                 % ("".join(parts), len(parts), total, RATE))
    ffmpeg(*inputs, "-filter_complex", ";".join(graph), "-map", "[out]", "-c:a", "aac", "-b:a", "192k", "-t", total, path)
    return True


# ---------------------------------------------------------------- commands

def render(path, draft):
    try:
        with open(path, encoding="utf-8") as file:
            spec = json.load(file)
    except ValueError as error:
        raise Problem("%s is not right JSON: %s" % (path, error))
    if spec.get("size", "9:16") not in SIZES:
        raise Problem("size has to be one of: " + ", ".join(SIZES))
    style, change = spec.get("style", "minimal"), spec.get("transition", "smooth")
    if style not in STYLES:
        raise Problem("style has to be one of: " + ", ".join(STYLES))
    if change not in ("smooth", "fade", "flash", "wipe", "cut"):
        raise Problem('transition has to be "smooth", "fade", "flash", "wipe" or "cut"')
    fps = number(spec.get("fps", 30), "fps", 10, 60)
    if not spec.get("scenes") or not isinstance(spec["scenes"], list):
        raise Problem("scenes is empty")
    path = os.path.abspath(path)
    os.chdir(os.path.dirname(path))  # files can be named from where the JSON is
    scenes = [check_scene(scene, i) for i, scene in enumerate(spec["scenes"])]
    logo = spec.get("logo") and os.path.abspath(os.path.expanduser(str(spec["logo"])))
    if logo and not os.path.isfile(logo):
        raise Problem("logo: there is no file " + logo)
    whole = sum(max(1, round(scene["duration"] * fps)) / fps for scene in scenes)
    output = os.path.abspath(os.path.expanduser(spec.get("output") or os.path.splitext(path)[0] + ".mp4"))
    if draft:
        output = os.path.splitext(output)[0] + "-draft.mp4"
    if any(scene.get("file") == output for scene in scenes):
        raise Problem("output is one of the clips: choose another name")
    os.makedirs(os.path.dirname(output), exist_ok=True)
    scale = 0.5 if draft else {"720": 2 / 3}.get(str(spec.get("quality", "")), 1)
    size = tuple(even(side * scale) for side in SIZES[spec.get("size", "9:16")])
    work = os.path.join(CACHE, "work-%d" % os.getpid())
    os.makedirs(work, exist_ok=True)
    began = time.time()
    with open(os.path.abspath(__file__), "rb") as file:
        maker = hashlib.sha1(file.read()).hexdigest()  # another version draws in another way
    try:
        parts, starts, total = [], [], 0.0
        for i, scene in enumerate(scenes):
            file = scene.get("file")
            final, progress = i == len(scenes) - 1, bool(spec.get("progress"))
            key = json.dumps([maker, scene, size, fps, style, change, draft, final, round(total, 3), logo, round(whole, 3) if progress else 0,
                              [[os.path.getsize(used), os.path.getmtime(used)] for used in (file, logo, scene.get("picture")) if used]], sort_keys=True)
            part = os.path.join(CACHE, hashlib.sha1(key.encode()).hexdigest() + ".mp4")
            if os.path.isfile(part):
                os.utime(part)
                print("Scene %d of %d: ready from before" % (i + 1, len(scenes)), flush=True)
            else:
                print("Scene %d of %d: %.1f s..." % (i + 1, len(scenes), scene["duration"]), flush=True)
                make_scene(scene, size, fps, look_of(style), change, draft, part, work, total, whole, final, logo, progress)
            scene["duration"] = max(1, round(scene["duration"] * fps)) / fps
            starts.append(total)
            parts.append(part)
            total += scene["duration"]
        print("Sound...", flush=True)
        sound = os.path.join(work, "sound.m4a")
        has_sound = make_sound(spec, scenes, starts, total, work, sound)
        listing = os.path.join(work, "parts.txt")
        with open(listing, "w", encoding="utf-8") as file:
            file.writelines("file '%s'\n" % part.replace("\\", "/").replace("'", "'\\''") for part in parts)
        unfinished = os.path.join(os.path.dirname(output), "." + os.path.basename(output) + ".part.mp4")
        ffmpeg("-f", "concat", "-safe", 0, "-i", listing, *(["-i", sound] if has_sound else []), "-map", "0:v", *(["-map", "1:a"] if has_sound else []),
               "-c", "copy", "-movflags", "+faststart", unfinished)
        os.replace(unfinished, output)
    finally:
        for name in os.listdir(work):
            os.remove(os.path.join(work, name))
        os.rmdir(work)
        for name in os.listdir(CACHE):  # scenes nobody used in a week
            old = os.path.join(CACHE, name)
            if os.path.isfile(old) and time.time() - os.path.getmtime(old) > 7 * 86400:
                os.remove(old)
    done = probe(output)
    if abs(done["duration"] - total) > 0.5:
        raise Problem("The video lasts %.1f s and it should be %.1f s" % (done["duration"], total))
    print("Done in %d s: %s\n%dx%d, %.1f s, %.1f MB, %s" % (time.time() - began, output, done["width"], done["height"], done["duration"],
                                                          os.path.getsize(output) / 1e6, "with sound" if done["audio"] else "no sound"))


def sheet(path, target, count=9):
    from PIL import Image, ImageDraw
    info = probe(path)
    if not info["video"]:
        raise Problem("That file has no video")
    across = 3
    picture = None
    for i in range(count):
        at = info["duration"] * (i + 0.5) / count
        raw = ffmpeg("-ss", at, "-i", path, "-frames:v", 1, "-vf", "scale=360:-2", "-f", "image2pipe", "-c:v", "png", "-")
        import io
        frame = Image.open(io.BytesIO(raw)).convert("RGB")
        if picture is None:
            picture = Image.new("RGB", (across * frame.width, math.ceil(count / across) * frame.height))
        ImageDraw.Draw(frame).text((8, 6), "%.1f s" % at, font=fonts(24, "0"), fill="white", stroke_width=3, stroke_fill="black")
        picture.paste(frame, (i % across * frame.width, i // across * frame.height))
    picture.save(target, quality=88)
    print(target)


def split_voice(recording, texts, folder):
    """One recording of a person reading, with a pause between texts: a clean file for each one, with what it says."""
    import numpy as np
    with open(texts, encoding="utf-8") as file:
        lines = [line.strip() for line in file if line.strip()]
    if not probe(recording)["audio"] or not lines:
        raise Problem("It needs a recording with sound, and a file with one text in each line")
    os.makedirs(folder, exist_ok=True)
    clean_path = os.path.join(folder, "clean.wav")
    ffmpeg("-i", recording, "-vn", "-ac", 1, "-ar", RATE, "-af", "highpass=f=75,afftdn=nr=14:nf=-38:tn=1", "-c:a", "pcm_s16le", clean_path)
    with wave.open(clean_path) as sound:
        samples = np.frombuffer(sound.readframes(sound.getnframes()), "<i2")
    os.remove(clean_path)
    step = RATE // 100
    loud = np.sqrt((samples[:len(samples) // step * step].reshape(-1, step).astype("float32") ** 2).mean(1))
    if not len(loud):
        raise Problem("The recording is empty")
    talks = loud > max(float(np.percentile(loud, 10)) * 3, float(np.percentile(loud, 98)) * 0.06)
    # A click is not a voice: at least a few hundredths in a row.
    places = np.flatnonzero(np.convolve(talks, np.ones(8), "same") >= 6)
    if len(places) < 20:
        raise Problem("Nobody talks in that recording")
    gaps = sorted(((int(places[i] - places[i - 1]), i) for i in range(1, len(places))), reverse=True)
    many = len(lines) - 1
    if len(gaps) < many or many and gaps[many - 1][0] < 40:
        raise Problem("There are fewer pauses than texts: there have to be %d, of a second or more" % many)
    if many and len(gaps) > many and gaps[many][0] > gaps[many - 1][0] * 0.75:
        print("Listen to them: some pauses are nearly the same, and one may be in the wrong place")
    cuts = sorted(i for _, i in gaps[:many])
    # Cut in the wrong place, one text would be said much faster than the others.
    pace = [(places[last - 1] - places[first]) / (len(line) + 4) for first, last, line in zip([0] + cuts, cuts + [len(places)], lines)]
    if max(pace) > 2.2 * float(np.median(pace)) or min(pace) * 2.2 < float(np.median(pace)):
        raise Problem("The pauses are not between the texts: ask for another recording, with two seconds of silence between one text and the next")
    for number_of_text, (first, last) in enumerate(zip([0] + cuts, cuts + [len(places)]), 1):
        start, end = max(0, int(places[first]) - 9) * step, (int(places[last - 1]) + 14) * step
        part = samples[start:end].astype("float32")
        edge = min(len(part) // 2, step * 3)
        part[:edge] *= np.linspace(0, 1, edge)
        part[-edge:] *= np.linspace(1, 0, edge)
        name = os.path.join(folder, "s%d" % number_of_text)
        with wave.open(name + ".wav", "wb") as out:
            out.setnchannels(1)
            out.setsampwidth(2)
            out.setframerate(RATE)
            out.writeframes(part.astype("<i2").tobytes())
        with open(name + ".json", "w", encoding="utf-8") as out:
            json.dump({"text": lines[number_of_text - 1], "words": []}, out, ensure_ascii=False)
        print("%s.wav: %.1f to %.1f s, %s" % (name, start / RATE, end / RATE, lines[number_of_text - 1]))


def check():
    missing = []
    for program in ("ffmpeg", "ffprobe"):
        try:
            subprocess.run([program, "-version"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except OSError:
            missing.append("ffmpeg")
    for module, package in (("numpy", "python-numpy"), ("PIL", "python-pillow")):
        try:
            __import__(module)
        except ImportError:
            missing.append(package)
    if missing:
        raise Problem("Missing: pkg install -y " + " ".join(sorted(set(missing))))
    print("Everything is ready")


def main(args):
    try:
        if len(args) >= 2 and args[0] == "render":
            render(args[1], "--draft" in args)
        elif len(args) == 3 and args[0] == "sheet":
            sheet(args[1], args[2])
        elif len(args) == 4 and args[0] == "voices":
            split_voice(args[1], args[2], args[3])
        elif len(args) == 2 and args[0] == "info":
            print(json.dumps(probe(args[1])))
        elif args == ["check"]:
            check()
        else:
            print(__doc__)
            return 2
    except Problem as problem:
        print("ERROR: %s" % problem, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
