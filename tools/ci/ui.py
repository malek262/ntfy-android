#!/usr/bin/env python3
"""Tiny UIAutomator helper for the screenshot tour.

Usage:
  ui.py dump <path>                     save a fresh, validated UI hierarchy
  ui.py tap-id <resource-id-suffix>     tap the centre of the first node whose resource-id ends with the value
  ui.py tap-text <exact text>           tap the centre of the first node with that text
  ui.py tap-contains <substring>        tap the centre of the first node whose text contains the value
  ui.py wait-id <resource-id-suffix>    wait until such a node exists (no tap)
  ui.py wait-text <exact text>          wait until a node with that text exists (no tap)
  ui.py scroll <dy>                     swipe up (positive) or down (negative) by dy pixels
  ui.py reveal-id|reveal-text <value>   scroll until the target is clear of the viewport edges
  ui.py tap-id-contains <id> <text>     tap the node whose resource-id ends with <id> and whose text contains <text>
"""
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

DUMP_PATH = "/sdcard/ui.xml"
BOUNDS = re.compile(r"\[(\d+),(\d+)]\[(\d+),(\d+)]")


def adb(*args: str) -> str:
    try:
        result = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=25)
    except subprocess.TimeoutExpired:
        raise SystemExit(f"adb timed out: {args}")
    return result.stdout if result.returncode == 0 else ''


def dump() -> ET.Element:
    for _ in range(5):
        xml = adb("shell", f"rm -f {DUMP_PATH} && uiautomator dump {DUMP_PATH} >/dev/null && cat {DUMP_PATH}")
        if xml.strip().startswith("<?xml"):
            try:
                return ET.fromstring(xml)
            except ET.ParseError:
                pass
        time.sleep(1)
    raise SystemExit("could not dump the UI hierarchy")


def find(root: ET.Element, kind: str, value: str, text: str = ""):
    for node in root.iter("node"):
        if kind == "id" and (node.get("resource-id") or "").endswith(value):
            if not text or text in (node.get("text") or ""):
                return node
        if kind == "text" and (node.get("text") or "") == value:
            return node
        if kind == "contains" and value in (node.get("text") or ""):
            return node
    return None


def center(node: ET.Element):
    match = BOUNDS.match(node.get("bounds") or "")
    if not match:
        raise SystemExit("node has no bounds")
    x1, y1, x2, y2 = map(int, match.groups())
    return (x1 + x2) // 2, (y1 + y2) // 2


def reveal(kind: str, value: str) -> None:
    # A 320dp-wide sheet can require more than seven short swipes to reach its last row.
    for _ in range(14):
        root = dump()
        containers = [n for n in root.iter('node') if n.get('scrollable') == 'true'
                      and n.get('class', '').endswith('ScrollView')]
        if not containers:
            if find(root, kind, value) is not None:
                return
            raise SystemExit(f'No scrollable viewport for {value}')
        viewport = containers[0]
        left, top, right, bottom = map(int, BOUNDS.fullmatch(viewport.get('bounds')).groups())
        target = find(viewport, kind, value)
        if target is not None:
            _, y1, _, y2 = map(int, BOUNDS.fullmatch(target.get('bounds')).groups())
            if top < y1 and y2 < bottom:
                return
        x = str((left + right) // 2)
        height = bottom - top
        adb('shell', 'input', 'swipe', x, str(bottom - height // 5), x, str(top + height // 4), '530')
        time.sleep(0.6)
    raise SystemExit(f'Could not reveal {kind}={value!r}')


def wait(kind: str, value: str, timeout: float = 20.0, text: str = ""):
    deadline = time.time() + timeout
    while time.time() < deadline:
        node = find(dump(), kind, value, text)
        if node is not None:
            return node
        time.sleep(1)
    raise SystemExit(f"timed out waiting for {kind}={value!r}")


def main() -> None:
    command, value = sys.argv[1], sys.argv[2]
    if command == 'dump':
        ET.ElementTree(dump()).write(Path(value), encoding='utf-8', xml_declaration=True)
        return
    text = sys.argv[3] if len(sys.argv) > 3 else ""
    if command.startswith('reveal-'):
        reveal(command[7:], value)
        return
    if command == "scroll":
        dy = int(value)
        adb("shell", "input", "swipe", "540", "1400", "540", str(1400 - dy), "300")
        return
    if command.startswith("wait-"):
        wait(command[5:], value)
        return
    kind = {"tap-id": "id", "tap-text": "text", "tap-contains": "contains", "tap-id-contains": "id"}[command]
    node = wait(kind, value, text=text)
    x, y = center(node)
    adb("shell", "input", "tap", str(x), str(y))


if __name__ == "__main__":
    main()
