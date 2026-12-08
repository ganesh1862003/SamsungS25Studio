#!/usr/bin/env python3
"""Turns failing JUnit test cases into GitHub annotations, so failures are readable from the PR
checks page (and through the API) without downloading the report artifact.
Usage: junit_annotations.py <dir> [<dir> ...]"""
import glob
import os
import sys
import xml.etree.ElementTree as ET

count = 0
failed = []
for root in sys.argv[1:]:
    for path in glob.glob(os.path.join(root, "**", "*.xml"), recursive=True):
        try:
            tree = ET.parse(path)
        except ET.ParseError:
            continue
        for case in tree.iter("testcase"):
            for kind in ("failure", "error"):
                for f in case.findall(kind):
                    failed.append(f"{case.get('classname', '').split('.')[-1]}.{case.get('name', '')}")
                    msg = (f.get("message") or f.text or "").strip()
                    body = msg[:3000].replace("%", "%25").replace("\r", "").replace("\n", "%0A")
                    title = f"{case.get('classname', '')}.{case.get('name', '')}"[-200:]
                    print(f"::error title={title}::{body}")
                    count += 1
                    if count >= 40:  # GitHub keeps at most 50 annotations per step
                        break
if failed:
    names = "%0A".join(sorted(set(failed)))[:6000]
    print(f"::error title=All failing tests ({len(set(failed))})::{names}")
print(f"{count} failing test case(s) annotated")
