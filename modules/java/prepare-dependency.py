"""Repackage ECJ 3.38.0 (Java 21 capable) for the loader's service metadata reader.

Compiler bytecode and resources are retained. Only service-line comments and the
now invalid upstream JAR signature/digest sections are removed. No Java is run.
"""
import hashlib
from pathlib import Path
import zipfile
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
repository = ROOT / "libs/engines"
original = repository / "org/eclipse/jdt/ecj/3.38.0/ecj-3.38.0.jar"
if not original.exists():
    data = urllib.request.urlopen('https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.38.0/ecj-3.38.0.jar').read()
    assert hashlib.sha1(data).hexdigest() == '86b2e4ab1d6aef91cb21f4d2ec364afb75d05b2c'
    original.parent.mkdir(parents=True, exist_ok=True)
    original.write_bytes(data)
assert hashlib.sha1(original.read_bytes()).hexdigest() == '86b2e4ab1d6aef91cb21f4d2ec364afb75d05b2c'
version = "3.38.0-neoforge-1"
target = repository / f"top/cnpcscripting/embedded/ecj/{version}/ecj-{version}.jar"
target.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(original) as source, zipfile.ZipFile(target, "w") as dest:
    for info in source.infolist():
        name = info.filename
        if name.startswith("META-INF/") and name.rsplit(".", 1)[-1] in {"SF", "RSA", "DSA"}:
            continue
        data = source.read(name)
        if name == "META-INF/MANIFEST.MF":
            data = data.split(b"\r\n\r\n", 1)[0] + b"\r\n\r\n"
        elif name.startswith("META-INF/services/") and not name.endswith("/"):
            providers = [line.split("#", 1)[0].strip() for line in data.decode("utf-8").splitlines()]
            data = ("\n".join(line for line in providers if line) + "\n").encode("utf-8")
        dest.writestr(info, data)
    info = zipfile.ZipInfo("META-INF/CNPCScripting-ECJ.txt", (2026, 11, 25, 0, 0, 0))
    dest.writestr(info, "ECJ 3.38.0; original copyright/license retained.\n"
                  "Repackaged for NeoForge: removed service comments and obsolete JAR signature.\n"
                  "Reproduce with modules/java/prepare-dependency.py. Compiler classes unchanged.\n")
target.with_suffix(".pom").write_text(f'''<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>top.cnpcscripting.embedded</groupId><artifactId>ecj</artifactId><version>{version}</version>
  <name>ECJ 3.38.0 - NeoForge service metadata fix</name>
  <licenses><license><name>Eclipse Public License 2.0</name>
    <url>https://www.eclipse.org/legal/epl-2.0/</url></license></licenses>
</project>
''', encoding="utf-8")
print(f"{target}: {target.stat().st_size} bytes; SHA256={hashlib.sha256(target.read_bytes()).hexdigest()}")
