#!/usr/bin/env python3
"""Generate the small PNG line icons used by the LanCast Android UI.

The app targets API 17, so it cannot rely on VectorDrawable (API 21). Icons are drawn
at 4x and downsampled into res/drawable-nodpi; ImageViews scale them to the required dp.
"""

from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "android/app/src/main/res/drawable-nodpi"


def canvas(size=128):
    s = size * 4
    return Image.new("RGBA", (s, s), (0, 0, 0, 0)), s


def font(size):
    for name in ("arialbd.ttf", "arial.ttf", "DejaVuSans-Bold.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            continue
    return ImageFont.load_default()


def save(img, s, name):
    img = img.resize((s // 4, s // 4), Image.LANCZOS)
    img.save(OUT / name)
    print("wrote", name)


def cast(color, name):
    img, s = canvas(256)
    d = ImageDraw.Draw(img)
    w = max(4, int(s * 0.045))
    m = int(s * 0.14)
    d.rounded_rectangle([m, int(s * 0.20), s - m, int(s * 0.74)], radius=int(s * 0.06),
                        outline=color, width=w)
    # stand
    d.rectangle([int(s * 0.44), int(s * 0.74), int(s * 0.56), int(s * 0.82)], fill=color)
    d.rounded_rectangle([int(s * 0.30), int(s * 0.82), int(s * 0.70), int(s * 0.87)],
                        radius=int(s * 0.025), fill=color)
    # cast waves
    cx, cy = int(s * 0.30), int(s * 0.57)
    for r in (int(s * 0.11), int(s * 0.19), int(s * 0.27)):
        d.arc([cx - r, cy - r, cx + r, cy + r], start=180, end=270, fill=color, width=w)
    d.ellipse([cx - w, cy - w, cx + w, cy + w], fill=color)
    save(img, s, name)


def help_icon(color, name):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(3, int(s * 0.055))
    d.ellipse([int(s * 0.10), int(s * 0.10), int(s * 0.90), int(s * 0.90)],
              outline=color, width=w)
    d.text((s // 2, int(s * 0.50)), "?", font=font(int(s * 0.50)), fill=color, anchor="mm")
    save(img, s, name)


def scan(color, name):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(3, int(s * 0.055))
    d.ellipse([int(s * 0.14), int(s * 0.14), int(s * 0.70), int(s * 0.70)],
              outline=color, width=w)
    d.line([int(s * 0.63), int(s * 0.63), int(s * 0.88), int(s * 0.88)], fill=color, width=w)
    save(img, s, name)


def chevron(color, name, direction="right"):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(4, int(s * 0.07))
    if direction == "right":
        pts = [(int(s * 0.40), int(s * 0.24)), (int(s * 0.64), int(s * 0.50)),
               (int(s * 0.40), int(s * 0.76))]
    else:
        pts = [(int(s * 0.60), int(s * 0.24)), (int(s * 0.36), int(s * 0.50)),
               (int(s * 0.60), int(s * 0.76))]
    d.line(pts, fill=color, width=w, joint="curve")
    save(img, s, name)


def record(color, name):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(3, int(s * 0.055))
    d.ellipse([int(s * 0.12), int(s * 0.12), int(s * 0.88), int(s * 0.88)],
              outline=color, width=w)
    d.ellipse([int(s * 0.31), int(s * 0.31), int(s * 0.69), int(s * 0.69)], fill=color)
    save(img, s, name)


def refresh(color, name):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(3, int(s * 0.055))
    d.arc([int(s * 0.15), int(s * 0.15), int(s * 0.85), int(s * 0.85)],
          start=35, end=320, fill=color, width=w)
    d.polygon([(int(s * 0.78), int(s * 0.10)), (int(s * 0.94), int(s * 0.28)),
               (int(s * 0.70), int(s * 0.32))], fill=color)
    save(img, s, name)


def tv(color, name):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(3, int(s * 0.055))
    d.rounded_rectangle([int(s * 0.08), int(s * 0.16), int(s * 0.92), int(s * 0.72)],
                        radius=int(s * 0.06), outline=color, width=w)
    d.line([int(s * 0.34), int(s * 0.84), int(s * 0.66), int(s * 0.84)], fill=color, width=w)
    d.line([int(s * 0.50), int(s * 0.72), int(s * 0.50), int(s * 0.84)], fill=color, width=w)
    save(img, s, name)


def wifi(color, name):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(3, int(s * 0.055))
    for r in (int(s * 0.18), int(s * 0.30), int(s * 0.42)):
        d.arc([s // 2 - r, int(s * 0.70) - r, s // 2 + r, int(s * 0.70) + r],
              start=225, end=315, fill=color, width=w)
    d.ellipse([s // 2 - w, int(s * 0.70) - w, s // 2 + w, int(s * 0.70) + w], fill=color)
    save(img, s, name)


def check(color, name):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(4, int(s * 0.075))
    d.line([(int(s * 0.18), int(s * 0.53)), (int(s * 0.42), int(s * 0.76)),
            (int(s * 0.84), int(s * 0.26))], fill=color, width=w, joint="curve")
    save(img, s, name)


def info(color, name):
    img, s = canvas(128)
    d = ImageDraw.Draw(img)
    w = max(3, int(s * 0.05))
    d.ellipse([int(s * 0.10), int(s * 0.10), int(s * 0.90), int(s * 0.90)],
              outline=color, width=w)
    d.ellipse([s // 2 - w, int(s * 0.30) - w, s // 2 + w, int(s * 0.30) + w], fill=color)
    d.line([(s // 2, int(s * 0.45)), (s // 2, int(s * 0.72))], fill=color, width=w)
    save(img, s, name)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    white = (255, 255, 255, 255)
    dark = (15, 23, 42, 255)
    gray = (100, 116, 139, 255)
    blue = (37, 99, 235, 255)
    pale = (226, 232, 240, 255)

    cast(white, "ic_cast_large.png")
    cast(blue, "ic_cast_blue.png")
    help_icon(white, "ic_help_light.png")
    help_icon(dark, "ic_help_dark.png")
    scan(dark, "ic_scan_dark.png")
    chevron(dark, "ic_back_dark.png", "left")
    chevron(gray, "ic_arrow_right.png", "right")
    chevron(white, "ic_arrow_right_white.png", "right")
    record(white, "ic_record_white.png")
    refresh(white, "ic_refresh_white.png")
    refresh(dark, "ic_refresh_dark.png")
    tv(white, "ic_tv_white.png")
    wifi(pale, "ic_wifi_light.png")
    check(white, "ic_check_white.png")
    info(blue, "ic_info_blue.png")


if __name__ == "__main__":
    main()
