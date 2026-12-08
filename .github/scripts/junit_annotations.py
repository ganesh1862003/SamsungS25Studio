#!/usr/bin/env python3
"""Turns failing JUnit test cases into GitHub annotations, so failures are readable from the PR
checks page (and through the API) without downloading the report artifact.
Usage: junit_annotations.py <dir> [<dir> ...]"""
import glob
import os
import sys
import xml.etree.ElementTree as ET

failed = []
details = []
for root in sys.argv[1:]:
    for path in glob.glob(os.path.join(root, "**", "*.xml"), recursive=True):
        try:
            cases = list(ET.parse(path).iter("testcase"))
        except ET.ParseError:
            continue
        for case in cases:
            for kind in ("failure", "error"):
                for f in case.findall(kind):
                    name = f"{case.get('classname', '').split('.')[-1]}.{case.get('name', '')}"
                    failed.append(name)
                    msg = (f.get("message") or f.text or "").strip()
                    details.append(f"[{name}] {msg[:1500]}")

def esc(t):
    return t.replace("%", "%25").replace("\r", "").replace("\n", "%0A")

# GitHub shows only 10 error annotations per step: one with every failing test's name, then the
# messages packed into at most 8 more.
if failed:
    print(f"::error title=All failing tests ({len(failed)})::" + esc("\n".join(sorted(set(failed))))[:8000])
chunk, chunks = "", []
for d in details:
    if len(chunk) + len(d) > 3800:
        chunks.append(chunk); chunk = ""
    chunk += d + "\n"
if chunk:
    chunks.append(chunk)
for i, c in enumerate(chunks[:8]):
    print(f"::error title=Failures part {i + 1}/{min(len(chunks), 8)}::{esc(c)}")
print(f"{len(failed)} failing test case(s)")
