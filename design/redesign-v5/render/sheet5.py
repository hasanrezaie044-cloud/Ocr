import os, sys
sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parent))
from kit import font, shape
from PIL import Image, ImageDraw
OUT = str(__import__("pathlib").Path(__file__).resolve().parents[1] / "previews")
files = sorted(f for f in os.listdir(OUT) if f.endswith(".png"))
cols, tw, th, gap, cap, pad = 5, 330, 715, 22, 44, 34
rows = (len(files) + cols - 1) // cols
HEAD = 200
W = pad * 2 + cols * tw + (cols - 1) * gap
H = HEAD + rows * (th + cap + gap) + pad
sheet = Image.new("RGB", (W, H), "#F6F3EC")
d = ImageDraw.Draw(sheet, "RGBA")
d.text((W - pad, 62), shape("طراحی مجدد — نسخهٔ ۵"), font=font(26, "b"), fill="#0A1613", anchor="rm")
d.text((W - pad, 116), shape("۲۷ نما • ۳۶۰dp • RTL • کارت‌های پاستلی، شیشه، نوار تیره"),
       font=font(12), fill="#5B6A65", anchor="rm")
d.text((pad, 116), "Atieh Form OCR · redesign v5", font=font(10), fill="#98A49E", anchor="lm")
d.line([pad, HEAD - 34, W - pad, HEAD - 34], fill="#0A161318", width=2)
for i, f in enumerate(files):
    col, row = i % cols, i // cols
    x = W - pad - tw - col * (tw + gap)
    y = HEAD + row * (th + cap + gap)
    im = Image.open(os.path.join(OUT, f)).convert("RGB").resize((tw, th), Image.LANCZOS)
    mask = Image.new("L", (tw, th), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, tw - 1, th - 1], radius=16, fill=255)
    sheet.paste(im, (x, y), mask)
    d.rounded_rectangle([x, y, x + tw, y + th], radius=16, outline="#0A161314", width=1)
    d.text((x + tw, y + th + 12), f[:-4], font=font(9, "m"), fill="#5B6A65", anchor="ra")
sheet.save(str(__import__("pathlib").Path(__file__).resolve().parents[1] / "contact-sheet.jpg"), "JPEG", quality=88)
print(sheet.size)
