#!/usr/bin/env python3
"""Generate the MultiMovies launcher icons into res/mipmap-*."""

import os
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "res")
BASE = 1024


def lerp(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def gradient(size, top, bottom):
    img = Image.new("RGB", (size, size))
    draw = ImageDraw.Draw(img)
    for y in range(size):
        draw.line([(0, y), (size, y)], fill=lerp(top, bottom, y / (size - 1)))
    return img


def add_glow(img, cx, cy, radius, color=(229, 9, 34), strength=95, blur=90):
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).ellipse(
        [cx - radius, cy - radius, cx + radius, cy + radius],
        fill=color + (strength,),
    )
    layer = layer.filter(ImageFilter.GaussianBlur(blur))
    return Image.alpha_composite(img.convert("RGBA"), layer)


def disc(size, radius, top=(255, 64, 80), bottom=(178, 4, 16)):
    diameter = radius * 2
    circle = gradient(diameter, top, bottom).convert("RGBA")
    mask = Image.new("L", (diameter, diameter), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, diameter - 1, diameter - 1], fill=255)
    circle.putalpha(mask)
    return circle


def play_mark(img, size, scale=1.0, center=(0.5, 0.5)):
    """White play triangle with a soft shadow."""
    cx, cy = center[0] * size, center[1] * size
    w = 0.235 * size * scale
    h = 0.300 * size * scale
    points = [
        (cx - w * 0.52, cy - h / 2),
        (cx - w * 0.52, cy + h / 2),
        (cx + w * 0.78, cy),
    ]

    shadow = Image.new("RGBA", img.size, (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    sp = [(x + 0.008 * size, y + 0.014 * size) for x, y in points]
    sd.polygon(sp, fill=(0, 0, 0, 130))
    shadow = shadow.filter(ImageFilter.GaussianBlur(max(2, int(0.012 * size))))
    img.alpha_composite(shadow)

    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).polygon(points, fill=(255, 255, 255, 255))
    img.alpha_composite(layer)
    return img


def rounded_mask(size, radius):
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, size - 1, size - 1], radius=radius, fill=255
    )
    return mask


def circle_mask(size):
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
    return mask


def legacy_icon(round_shape=False):
    img = add_glow(gradient(BASE, (26, 32, 51), (5, 6, 10)).convert("RGBA"),
                   BASE / 2, BASE / 2, BASE * 0.30)
    radius = int(BASE * 0.315)
    art = disc(radius * 2, radius)
    img.alpha_composite(art, (BASE // 2 - radius, BASE // 2 - radius))

    d = ImageDraw.Draw(img)
    d.ellipse(
        [BASE / 2 - radius, BASE / 2 - radius, BASE / 2 + radius, BASE / 2 + radius],
        outline=(255, 255, 255, 40),
        width=max(2, int(BASE * 0.006)),
    )
    img = play_mark(img, BASE)

    mask = circle_mask(BASE) if round_shape else rounded_mask(BASE, int(BASE * 0.215))
    img.putalpha(mask)
    return img


def adaptive_foreground():
    img = Image.new("RGBA", (BASE, BASE), (0, 0, 0, 0))
    radius = int(BASE * 0.245)
    art = disc(radius * 2, radius)
    img.alpha_composite(art, (BASE // 2 - radius, BASE // 2 - radius))
    d = ImageDraw.Draw(img)
    d.ellipse(
        [BASE / 2 - radius, BASE / 2 - radius, BASE / 2 + radius, BASE / 2 + radius],
        outline=(255, 255, 255, 46),
        width=max(2, int(BASE * 0.007)),
    )
    return play_mark(img, BASE, scale=0.80)


DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}


def save(img, folder, name, pixels):
    out_dir = os.path.join(RES, folder)
    os.makedirs(out_dir, exist_ok=True)
    resized = img.resize((pixels, pixels), Image.LANCZOS)
    path = os.path.join(out_dir, name + ".png")
    resized.save(path, "PNG", optimize=True)
    print("wrote", path)


def main():
    square = legacy_icon(round_shape=False)
    round_icon = legacy_icon(round_shape=True)
    foreground = adaptive_foreground()

    for density, factor in DENSITIES.items():
        save(square, "mipmap-" + density, "ic_launcher", int(48 * factor))
        save(round_icon, "mipmap-" + density, "ic_launcher_round", int(48 * factor))
        save(foreground, "mipmap-" + density, "ic_launcher_foreground", int(108 * factor))


if __name__ == "__main__":
    main()
