import base64
import pathlib
import sys
import xml.etree.ElementTree as ET

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

for folder in sys.argv[1:]:
    for f in sorted(pathlib.Path(folder).rglob("*.xml")):
        for out in ET.parse(f).iter("system-out"):
            print("\n".join("SAID " + line for line in (out.text or "").splitlines() if line.startswith(("live ", "dragged ", "video "))))
        for case in ET.parse(f).iter("testcase"):
            if case.find("skipped") is not None:
                print("SKIPPED", case.get("name"))
            for node in case.findall("failure"):
                print("FAILED", case.get("classname"), case.get("name"))
                print("\n".join((node.text or "").splitlines()[:25]))
    for f in sorted(pathlib.Path(folder).rglob("*.jpg")):
        data = base64.b64encode(f.read_bytes()).decode()
        for i in range(0, len(data), 4000):
            print(f"PICTURE {f.stem} {data[i:i + 4000]}")
