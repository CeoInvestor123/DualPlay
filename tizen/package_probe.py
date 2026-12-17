"""Build an unsigned WGT candidate; Samsung signing is required separately."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parent
manifest = ET.parse(root / "config.xml").getroot()
ns = {"w": "http://www.w3.org/ns/widgets", "t": "http://tizen.org/ns/widgets"}
entry = manifest.find("w:content", ns).attrib["src"]
assert entry == "index.html"
app = manifest.find("t:application", ns)
assert app.attrib["id"].startswith(app.attrib["package"] + ".")
assert len(app.attrib["package"]) == 10
assert any(m.attrib.get("key") == "http://samsung.com/tv/metadata/use.game.mode" and m.attrib.get("value") == "true" for m in manifest.findall("t:metadata", ns))
out = root / "dist" / "FirstSin-Tizen-v0.5.0-UNSIGNED.wgt"
out.parent.mkdir(exist_ok=True)
with ZipFile(out, "w", ZIP_DEFLATED) as archive:
    for name in ("config.xml", entry):
        archive.write(root / name, name)
with ZipFile(out) as archive:
    assert archive.testzip() is None
print(out)
print("Unsigned candidate only; not verified installable.")
