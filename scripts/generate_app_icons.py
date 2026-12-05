# /// script
# requires-python = ">=3.10"
# ///
"""Generate classic, splash and zodiac launcher icon resources and manifest aliases.

Reads images/new-design/icon_rounded.svg and images/new-design/zodiac/*.svg,
writes drawables and mipmaps under app/src/main/res-app-icons (the dedicated
resource root registered in app/build.gradle.kts) for the classic logo, the
splash logo and the 12 zodiac styles x 9 background colors, and refreshes the
generated alias block in AndroidManifest.xml. Output is deterministic: running it twice
produces identical files.

Zodiac styles are vertically centred on their measured visible outline so the
ear/horn tips do not push the body off-centre; see ZODIAC_CENTER_Y.
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res-app-icons"
SVG_DIR = ROOT / "images/new-design/zodiac"
CLASSIC_SVG = ROOT / "images/new-design/icon_rounded.svg"
MANIFEST = ROOT / "app/src/main/AndroidManifest.xml"

# 生肖缩放；0.58 让居中后的可见轮廓仍落在 66dp 安全圆内（实测最大半径约 134 / 156.4）
ZODIAC_SCALE = 0.58
ZODIAC_TRANSLATE_X = 107.52

# 每款可见轮廓（含描边与 transform）在 512 画布上的上下边界中点，
# 由 resvg 渲染 2048px 后取 alpha 包围盒测得；translateY = 256 - scale * 中点
ZODIAC_CENTER_Y = {
    "rat": 227.00,
    "ox": 218.38,
    "tiger": 233.75,
    "rabbit": 217.62,
    "dragon": 220.50,
    "snake": 249.50,
    "horse": 218.50,
    "goat": 225.75,
    "monkey": 223.88,
    "rooster": 220.62,
    "dog": 242.88,
    "pig": 235.00,
}

# 常规款前景沿用现有缩放平移
CLASSIC_GROUP = (
    '  <group android:scaleX="0.6"\n'
    '      android:scaleY="0.6"\n'
    '      android:translateX="102.4"\n'
    '      android:translateY="102.4">'
)

# 常规款三个前景与启动页图标，各自的填充色
CLASSIC_FOREGROUNDS = [
    ("ic_launcher_foreground", "@color/ic_launcher_foreground_color"),
    ("ic_launcher_foreground_on_color", "@color/ic_launcher_foreground_on_color"),
    ("ic_launcher_foreground_on_light", "@color/ic_launcher_foreground_on_light"),
    ("splash_foreground", "@color/splash_foreground"),
]

ZODIAC = [
    ("01_rat.svg", "rat", "Rat", "ic_launcher_rat"),
    ("02_ox.svg", "ox", "Ox", "ic_launcher_ox"),
    ("03_tiger.svg", "tiger", "Tiger", "ic_launcher_tiger"),
    ("04_rabbit.svg", "rabbit", "Rabbit", "ic_launcher_rabbit"),
    ("05_dragon.svg", "dragon", "Dragon", "ic_launcher_dragon"),
    ("06_snake.svg", "snake", "Snake", "ic_launcher_snake"),
    ("07_horse.svg", "horse", "Horse", "ic_launcher_horse"),
    ("08_goat.svg", "goat", "Goat", "ic_launcher_goat"),
    ("09_monkey.svg", "monkey", "Monkey", "ic_launcher_monkey"),
    ("10_rooster.svg", "rooster", "Rooster", "ic_launcher_rooster"),
    ("11_dog.svg", "dog", "Dog", "ic_launcher_dog"),
    ("12_pig.svg", "pig", "Pig", "ic_launcher_pig"),
]

# id, alias suffix, background color resource, foreground variant
COLORS = [
    ("system", "System", "@color/ic_launcher_background_color", ""),
    ("blue", "Blue", "@color/ic_launcher_bg_blue", "_on_color"),
    ("green", "Green", "@color/ic_launcher_bg_green", "_on_color"),
    ("orange", "Orange", "@color/ic_launcher_bg_orange", "_on_color"),
    ("red", "Red", "@color/ic_launcher_bg_red", "_on_color"),
    ("purple", "Purple", "@color/ic_launcher_bg_purple", "_on_color"),
    ("slate", "Slate", "@color/ic_launcher_bg_slate", "_on_color"),
    ("white", "White", "@color/ic_launcher_bg_white", "_on_light"),
    ("black", "Black", "@color/ic_launcher_bg_black", "_on_color"),
]

FILL_VARIANTS = {
    "": "@color/ic_launcher_foreground_color",
    "_on_color": "@color/ic_launcher_foreground_on_color",
    "_on_light": "@color/ic_launcher_foreground_on_light",
}

BEGIN_MARKER = "        <!-- BEGIN GENERATED ICON ALIASES"
END_MARKER = "        <!-- END GENERATED ICON ALIASES -->"

ATTR_RE = re.compile(r'([\w-]+)="([^"]*)"')


def normalize_path(d: str) -> str:
    d = " ".join(d.split())
    return re.sub(r"(?<=[0-9.]) ?([A-Za-z])", r" \1", d)


def circle_path(cx: float, cy: float, rx: float, ry: float) -> str:
    return (
        f"M{cx - rx} {cy}"
        f"A{rx} {ry} 0 1 0 {cx + rx} {cy}"
        f"A{rx} {ry} 0 1 0 {cx - rx} {cy}Z"
    )


def parse_svg(text: str):
    text = re.sub(r"<!--.*?-->", "", text, flags=re.S)
    body = text[text.index(">", text.index("<svg")) + 1 : text.rindex("</svg>")]
    shapes = []
    for raw in re.findall(r"<(path|circle|ellipse)\b([^>]*)/?>", body):
        tag, attr_text = raw
        attrs = dict(ATTR_RE.findall(attr_text))
        shapes.append((tag, attrs))
    return shapes


def shape_xml(tag: str, attrs: dict, fill: str, indent: str) -> list[str]:
    if tag == "circle":
        d = circle_path(
            float(attrs["cx"]), float(attrs["cy"]), float(attrs["r"]), float(attrs["r"])
        )
    elif tag == "ellipse":
        d = circle_path(
            float(attrs["cx"]), float(attrs["cy"]), float(attrs["rx"]), float(attrs["ry"])
        )
    else:
        d = normalize_path(attrs["d"])

    lines = [f"{indent}<path", f'{indent}    android:pathData="{d}"']
    if attrs.get("fill", "black") != "none":
        lines.append(f'{indent}    android:fillColor="{fill}"')
        if attrs.get("fill-rule") == "evenodd":
            lines.append(f'{indent}    android:fillType="evenOdd"')
    if "stroke" in attrs:
        lines.append(f'{indent}    android:strokeColor="{fill}"')
        lines.append(f'{indent}    android:strokeWidth="{attrs["stroke-width"]}"')
        if attrs.get("stroke-linecap"):
            lines.append(f'{indent}    android:strokeLineCap="{attrs["stroke-linecap"]}"')
        if attrs.get("stroke-linejoin"):
            lines.append(f'{indent}    android:strokeLineJoin="{attrs["stroke-linejoin"]}"')
    lines[-1] += "/>"
    return lines


def zodiac_group(center_y: float) -> str:
    translate_y = round(256 - ZODIAC_SCALE * center_y, 2)
    return (
        f'  <group android:scaleX="{ZODIAC_SCALE}"\n'
        f'      android:scaleY="{ZODIAC_SCALE}"\n'
        f'      android:translateX="{ZODIAC_TRANSLATE_X}"\n'
        f'      android:translateY="{translate_y}">'
    )


def vector_xml(svg_text: str, fill: str, group: str) -> str:
    inner = []
    for tag, attrs in parse_svg(svg_text):
        rotate = re.fullmatch(
            r"rotate\(([-\d.]+) ([-\d.]+) ([-\d.]+)\)", attrs.get("transform", "")
        )
        if rotate:
            angle, px, py = rotate.groups()
            inner.append(
                f'    <group android:rotation="{angle}" '
                f'android:pivotX="{px}" android:pivotY="{py}">'
            )
            inner.extend(shape_xml(tag, attrs, fill, "      "))
            inner.append("    </group>")
        else:
            inner.extend(shape_xml(tag, attrs, fill, "    "))
    body = "\n".join(inner)
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n'
        '    android:height="108dp"\n'
        '    android:viewportWidth="512"\n'
        '    android:viewportHeight="512">\n'
        f"{group}\n{body}\n"
        "  </group>\n"
        "</vector>\n"
    )


def mipmap_xml(bg: str, fg: str, mono: str) -> str:
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        f'    <background android:drawable="{bg}"/>\n'
        f'    <foreground android:drawable="@drawable/{fg}"/>\n'
        f'    <monochrome android:drawable="@drawable/{mono}"/>\n'
        "</adaptive-icon>\n"
    )


def alias_block(alias: str, icon: str) -> str:
    return (
        "        <activity-alias\n"
        f'            android:name="{alias}"\n'
        '            android:targetActivity=".ui.SettingsHostActivity"\n'
        f'            android:icon="@mipmap/{icon}"\n'
        f'            android:roundIcon="@mipmap/{icon}"\n'
        '            android:label="@string/app_name"\n'
        '            android:enabled="false"\n'
        '            android:exported="true">\n'
        "            <meta-data\n"
        '                android:name="android.app.shortcuts"\n'
        '                android:resource="@xml/shortcuts" />\n'
        "            <intent-filter>\n"
        '                <action android:name="android.intent.action.MAIN" />\n'
        '                <category android:name="android.intent.category.LAUNCHER" />\n'
        "            </intent-filter>\n"
        "        </activity-alias>\n"
    )


def write(path: Path, content: str) -> None:
    if path.exists() and path.read_text(encoding="utf-8") == content:
        return
    path.write_text(content, encoding="utf-8")


def main() -> int:
    drawable_dir = RES / "drawable"
    mipmap_dir = RES / "mipmap-anydpi-v26"
    aliases = []

    classic_svg = CLASSIC_SVG.read_text(encoding="utf-8")
    for name, fill in CLASSIC_FOREGROUNDS:
        write(drawable_dir / f"{name}.xml", vector_xml(classic_svg, fill, CLASSIC_GROUP))

    for svg_name, style_id, style_suffix, icon_stem in ZODIAC:
        svg_text = (SVG_DIR / svg_name).read_text(encoding="utf-8")
        group = zodiac_group(ZODIAC_CENTER_Y[style_id])
        for variant, fill in FILL_VARIANTS.items():
            fg = f"ic_launcher_foreground_{icon_stem.removeprefix('ic_launcher_')}{variant}"
            write(drawable_dir / f"{fg}.xml", vector_xml(svg_text, fill, group))
        mono = f"ic_launcher_foreground_{icon_stem.removeprefix('ic_launcher_')}"
        for color_id, color_suffix, bg, variant in COLORS:
            fg = f"{mono}{variant}"
            icon = icon_stem if color_id == "system" else f"{icon_stem}_bg_{color_id}"
            write(mipmap_dir / f"{icon}.xml", mipmap_xml(bg, fg, mono))
            aliases.append(
                alias_block(f".ui.icon.Icon{style_suffix}{color_suffix}", icon)
            )

    manifest = MANIFEST.read_text(encoding="utf-8")
    start = manifest.index(BEGIN_MARKER)
    start = manifest.index("\n", start) + 1
    end = manifest.index(END_MARKER)
    updated = manifest[:start] + "".join(aliases) + manifest[end:]
    write(MANIFEST, updated)
    print(f"generated {len(ZODIAC) * len(COLORS)} aliases and icon resources")
    return 0


if __name__ == "__main__":
    sys.exit(main())
