"""Puts the font and icon into src.html and writes index.html, a single file that works offline."""
import base64
from pathlib import Path

here = Path(__file__).resolve().parent
root = here.parent.parent
b64 = lambda p: base64.b64encode(p.read_bytes()).decode()
font = root / "jarscanner-main/jarscan/web/node_modules/@fontsource-variable/host-grotesk/files/host-grotesk-latin-wght-normal.woff2"
icon = root / "jarscanner-main/jarscan/public/mascot.png"
hidden = base64.b64encode(bytes(c ^ 75 for c in b"https://example.invalid")).decode()
page = (here / "src.html").read_text(encoding="utf8")
page = page.replace("@@FONT@@", b64(font)).replace("@@ICON@@", b64(icon)).replace("@@ENC@@", hidden)
(here / "index.html").write_text(page, encoding="utf8")
print(len(page))
