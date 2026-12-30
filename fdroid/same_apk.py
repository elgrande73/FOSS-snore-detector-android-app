#!/usr/bin/env python3
"""Says whether two APKs have the same content, whatever their signatures are.

    python3 fdroid/same_apk.py app-release.apk app-release-unsigned.apk

F-Droid builds the app itself and only publishes a version if its result is the same as the signed app on GitHub.
"""
import hashlib
import re
import sys
import zipfile

SIGNATURE = re.compile(r"META-INF/([^/]+\.(SF|RSA|DSA|EC)|MANIFEST\.MF)")


def content(path):
    with zipfile.ZipFile(path) as apk:
        return {name: hashlib.sha256(apk.read(name)).hexdigest() for name in apk.namelist() if not SIGNATURE.fullmatch(name)}


if len(sys.argv) != 3:
    sys.exit(__doc__)
one, other = (content(path) for path in sys.argv[1:])
different = sorted(name for name in one.keys() | other.keys() if one.get(name) != other.get(name))
for name in different:
    print("only in the second:" if name not in one else "only in the first: " if name not in other else "different:         ", name)
print(f"NOT the same: {len(different)} of {len(one.keys() | other.keys())} files" if different else f"The same: {len(one)} files")
sys.exit(1 if different else 0)
