"""Fetch pinned GraalJS libraries into the local Maven repository; never execute JS.

Use the Central mirror because this machine cannot currently reach Central directly.
Each original POM/JAR is verified against its published SHA-1 before saving.
Only js-language and its required dependencies are included: no JSR-223 provider,
Node.js, native platform libraries, or optional optimizing compiler/runtime.
"""
from concurrent.futures import ThreadPoolExecutor
import hashlib
import io
import json
from pathlib import Path
from urllib.request import urlopen
import xml.etree.ElementTree as ET
import zipfile

VERSION = "24.1.2"
REPOSITORY = "https://maven.aliyun.com/repository/central/"
ROOT = Path(__file__).resolve().parents[2]
LOCAL = ROOT / "libs/engines"
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def fetch(path):
    target = LOCAL / path
    expected = urlopen(REPOSITORY + path + ".sha1", timeout=45).read().decode().strip().split()[0]
    data = target.read_bytes() if target.exists() else urlopen(REPOSITORY + path, timeout=90).read()
    assert hashlib.sha1(data).hexdigest() == expected, path
    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.exists():
        target.write_bytes(data)
    return data


pending = [("org.graalvm.js", "js-language", VERSION)]
coordinates = {}
while pending:
    group, artifact, version = pending.pop()
    key = f"{group}:{artifact}:{version}"
    if key in coordinates:
        continue
    assert group.startswith("org.graalvm.") and version == VERSION, key
    path = f"{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}"
    pom = ET.fromstring(fetch(path + ".pom"))
    coordinates[key] = path
    for dependency in pom.findall("m:dependencies/m:dependency", NS):
        if dependency.findtext("m:optional", "false", NS) == "true":
            continue
        if dependency.findtext("m:scope", "compile", NS) not in {"compile", "runtime"}:
            continue
        pending.append(tuple(dependency.findtext("m:" + part, namespaces=NS)
                             for part in ("groupId", "artifactId", "version")))


def jar_entry(item):
    coordinate, path = item
    data = fetch(path + ".jar")
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        names = jar.namelist()
        assert "META-INF/services/javax.script.ScriptEngineFactory" not in names, coordinate
        for name in names:
            if name.endswith(".class") and not name.startswith("META-INF/versions/"):
                assert int.from_bytes(jar.read(name)[6:8], "big") <= 61, (coordinate, name)
    entry = {"path": path + ".jar", "bytes": len(data),
             "sha256": hashlib.sha256(data).hexdigest()}
    print(f"{coordinate}: {entry['bytes']} bytes; SHA256={entry['sha256']}", flush=True)
    return coordinate, entry


with ThreadPoolExecutor(max_workers=4) as pool:
    manifest = dict(pool.map(jar_entry, sorted(coordinates.items())))
Path(__file__).with_name("dependencies.json").write_text(
    json.dumps({"repository": REPOSITORY, "artifacts": manifest}, indent=2) + "\n", encoding="utf-8")
