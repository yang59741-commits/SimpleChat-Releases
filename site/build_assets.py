"""Rebuild the download page mascot from the public app's happy sticker."""
import argparse
from pathlib import Path

from PIL import Image

SITE = Path(__file__).resolve().parent
SOURCE = SITE.parent / "app/src/main/assets/stickers/alie/alie_happy.webp"
OUTPUT = SITE / "public/assets/stickers/happy.webp"


def build_mascot():
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with Image.open(SOURCE) as sticker:
        width = 320
        if sticker.width > width:
            height = round(sticker.height * width / sticker.width)
            sticker = sticker.resize((width, height), Image.LANCZOS)
        sticker.save(OUTPUT, "WEBP", quality=86, method=6)


if __name__ == "__main__":
    argparse.ArgumentParser(description=__doc__).parse_args()
    build_mascot()
