"""Rebuild the generated parts of the Fu chat project page.

    python site/build_assets.py --shots <folder with 1080x2400 app captures>

Everything comes from the public edition's own sources:
  * character art, stickers and tree pieces are copied from app/src/main/res and assets
  * the splash calendar tables and colours are read out of the Kotlin files, so the page
    dresses 阿烈 the same way the app does
  * the page font is cut down to the characters the page really uses

Run it again after the app's splash art changes. After editing page text, --fonts-only is enough.
Leave out --shots to keep the current screenshots.
"""
import argparse
import json
import re
import shutil
import sys
from pathlib import Path

from PIL import Image

SITE = Path(__file__).resolve().parent
ROOT = SITE.parent
PUBLIC = SITE / "public"
ASSETS = PUBLIC / "assets"
MAIN = ROOT / "app/src/main"
ART = MAIN / "res/drawable-nodpi"
UI = MAIN / "java/com/simplechat/app/ui"
YEARS = range(2024, 2041)


def copy(src: Path, dst: Path):
    dst.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src, dst)


def shrink(src: Path, dst: Path, width: int, quality=84, box=None):
    dst.parent.mkdir(parents=True, exist_ok=True)
    im = Image.open(src)
    if box:
        im = im.convert("RGB").crop(box)
    if im.width > width:
        im = im.resize((width, round(im.height * width / im.width)), Image.LANCZOS)
    im.save(dst, "WEBP", quality=quality, method=6)


def art():
    # The four birthday outfits only appear once a birthday is set in the app.
    for pose in sorted(ART.glob("splash_pose_*.webp")):
        if "birthday_" in pose.name and "buddha" not in pose.name:
            continue
        copy(pose, ASSETS / "splash" / pose.name.removeprefix("splash_"))
    for knit in sorted(ART.glob("splash_knit_*.webp")):
        if "birthday_" in knit.name and "buddha" not in knit.name:
            continue
        copy(knit, ASSETS / "splash" / knit.name.removeprefix("splash_"))
    copy(ART / "splash_greeting.webp", ASSETS / "splash/letters.webp")
    for sticker in sorted((MAIN / "assets/stickers/alie").glob("*.webp")):
        shrink(sticker, ASSETS / "stickers" / sticker.name.removeprefix("alie_"), 320, 86)
    for name in ("goal", "agreement", "profile", "preference", "daily", "pinned"):
        copy(ART / f"memory_brain_{name}.webp", ASSETS / f"memory/{name}.webp")
    for name, out in {
        "memory_tree_trunk_top": "tree/top", "memory_tree_trunk_mid": "tree/mid",
        "memory_tree_trunk_roots": "tree/roots", "memory_history_branch": "tree/branch",
        "memory_history_leaf_1": "tree/leaf-1", "memory_history_leaf_2": "tree/leaf-2",
        "memory_history_leaf_3": "tree/leaf-3", "memory_drawer_ground_leaves": "tree/fallen",
        "guide_pose_setup": "alie/setup", "memory_empty_alie": "alie/writing",
        "assistant_avatar_default": "alie/avatar",
    }.items():
        copy(ART / f"{name}.webp", ASSETS / f"{out}.webp")


def shots(folder: Path):
    out = ASSETS / "shots"
    shrink(folder / "03_chat_bookmark.png", out / "chat-day.webp", 720)
    shrink(folder / "02_night_chat.png", out / "chat-night.webp", 720)
    # Inside the paper, below the header, which carries a city stamp.
    zine = (44, 556, 1036, 1985)
    shrink(folder / "07_zine_cover.png", out / "zine-sealed.webp", 860, box=zine)
    shrink(folder / "07_zine_cover_open.png", out / "zine-open.webp", 860, box=zine)
    shrink(folder / "06_checkin_reward.png", out / "checkin-today.webp", 760, box=(36, 424, 1048, 1674))
    shrink(folder / "06_checkin_stamps.png", out / "checkin-month.webp", 760, box=(36, 478, 1048, 1478))
    shrink(folder / "08_studio_markup.png", out / "edit-circled.webp", 1080, box=(0, 764, 1080, 1570))
    shrink(folder / "08_studio_after.png", out / "edit-done.webp", 1080, box=(0, 797, 1080, 1603))


def splash_data():
    look = (UI / "SplashLook.kt").read_text(encoding="utf-8")
    looks = {}
    entry = re.compile(
        r"(?:Season\.)?([A-Z][A-Z_0-9]*) -> SplashLook\(\s*Art\.splash_pose_(\w+), Art\.splash_pose_peek_(\w+), "
        r"Art\.splash_knit_(\w+),\s*Color\(0xFF([0-9A-F]{6})\), SplashFlourish\.([A-Z]+)")
    for key, pose, peek, knit, color, flourish in entry.findall(look):
        if pose.startswith("birthday_"):
            continue
        assert pose == peek, (pose, peek)
        looks[key] = [pose, knit, "#" + color, flourish]
    china = (UI / "SplashChineseFestivals.kt").read_text(encoding="utf-8")
    regional = (UI / "SplashCalendar.kt").read_text(encoding="utf-8")

    def table(text, call):
        rows = re.findall(r"(\d{4}) -> " + call + r"\(([\d, ]+)\)", text)
        return {int(y): [int(n) for n in v.split(",")] for y, v in rows if int(y) in YEARS}

    data = {
        "looks": looks,
        "lunar": table(china, "LunarDates"),
        "terms": table(china, "intArrayOf"),
        "regional": table(regional, "RegionalDates"),
    }
    for name in ("lunar", "terms", "regional"):
        assert set(data[name]) == set(YEARS), name
    lines = ["// Generated by site/build_assets.py from the app's Splash*.kt files. Do not edit.",
             "window.FU_SPLASH = {"]
    for name, value in data.items():
        lines.append(f"  {name}: {{")
        lines += [f"    {key}: {json.dumps(row)}," for key, row in value.items()]
        lines.append("  },")
    lines.append("};\n")
    (PUBLIC / "js/splash-data.js").write_text("\n".join(lines), encoding="utf-8", newline="\n")
    print(len(looks), "splash looks")


def fonts():
    text = "".join(p.read_text(encoding="utf-8") for p in
                   [PUBLIC / "index.html", *sorted((PUBLIC / "js").glob("*.js"))] if p.exists())
    text += "".join(chr(c) for c in range(0x20, 0x7F)) + "，。、；：？！「」『』（）《》…—·“”‘’0123456789"
    chars = SITE / ".font-chars.txt"
    chars.write_text("".join(sorted(set(text) - {"\n", "\r", "\t"})), encoding="utf-8")
    # fontTools only uses lxml when it is there, and a broken install crashes the import.
    sys.modules.setdefault("lxml", None)
    from fontTools import subset

    out = ASSETS / "fonts"
    out.mkdir(parents=True, exist_ok=True)
    for weight in ("regular", "medium"):
        subset.main([str(MAIN / f"res/font/lxgw_wenkai_{weight}.ttf"), f"--text-file={chars}",
                     "--flavor=woff2", "--layout-features=*",
                     f"--output-file={out / f'wenkai-{weight}.woff2'}"])
    chars.unlink()
    copy(MAIN / "assets/licenses/LXGWWenKai-OFL.txt", out / "OFL.txt")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--shots", type=Path)
    parser.add_argument("--fonts-only", action="store_true", help="only refresh the font after a text edit")
    args = parser.parse_args()
    if not args.fonts_only:
        art()
        splash_data()
        if args.shots:
            shots(args.shots)
    fonts()
    total = sum(p.stat().st_size for p in PUBLIC.rglob("*") if p.is_file())
    print(f"site/public is {total / 1048576:.1f} MB")
