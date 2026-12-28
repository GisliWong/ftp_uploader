"""Rebuild the bitmap launcher icons with Pillow. The APK build uses the checked-in PNGs."""
from pathlib import Path
from PIL import Image, ImageDraw

for module, direction, size in [('app', -1, 96), ('phone', 1, 192)]:
    image = Image.new('RGBA', (512, 512))
    pen = ImageDraw.Draw(image)
    green, bg = '#D3F574', '#171D20'
    pen.rounded_rectangle((8, 8, 504, 504), 114, fill=bg)
    pen.rounded_rectangle((84, 125, 428, 394), 53, fill=green)
    pen.rounded_rectangle((135, 90, 261, 176), 34, fill=green)
    pen.ellipse((140, 144, 372, 376), fill=bg)
    pen.ellipse((376, 154, 400, 178), fill=bg)
    pen.line((256, 260 - 65 * direction, 256, 260 + 58 * direction), width=31, fill=green)
    pen.line([(197, 260 + 6 * direction), (256, 260 + 65 * direction),
              (315, 260 + 6 * direction)], width=31, fill=green, joint='curve')
    folder = Path(__file__).resolve().parents[1] / module / 'src/main/res/drawable-nodpi'
    folder.mkdir(parents=True, exist_ok=True)
    image.resize((size, size), Image.Resampling.LANCZOS).save(folder / 'ic_launcher.png')
