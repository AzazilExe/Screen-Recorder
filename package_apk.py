"""Keep the compact icon path used by Screen Recorder 1.2."""
from pathlib import Path
from sys import argv
from zipfile import ZipFile, ZIP_DEFLATED, ZIP_STORED

out = Path(argv[1])
icon = "res/drawable/record.xml"
# The global UTF-8 resource pool contains one string (the icon path).
# Replace in place with a shorter string, retaining all chunk offsets.
old = bytes([len(icon)] * 2) + icon.encode() + b"\0"
new = b"\x04\x04.xml\0".ljust(len(old), b"\0")
with ZipFile(out / "base.apk") as src, ZipFile(out / "unsigned.apk", "w", ZIP_DEFLATED, compresslevel=9) as dst:
    table = src.read("resources.arsc")
    if table.count(old) != 1:
        raise ValueError("Expected a single UTF-8 resource path for record.xml")
    for name in src.namelist():
        if name == "resources.arsc":
            continue
        dst.writestr(".xml" if name == icon else name, src.read(name))
    dst.write(out / "classes.dex", "classes.dex")
    dst.writestr("resources.arsc", table.replace(old, new), ZIP_STORED)
