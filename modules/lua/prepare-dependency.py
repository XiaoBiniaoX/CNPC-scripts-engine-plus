"""Build the private LuaJ copy using cached ASM; never executes a Lua script.

Usage: python prepare-dependency.py --jdk <JDK21> --asm <asm.jar> --commons <asm-commons.jar>
"""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument("--jdk", required=True, type=Path)
parser.add_argument("--asm", required=True, type=Path)
parser.add_argument("--commons", required=True, type=Path)
args = parser.parse_args()
root = Path(__file__).resolve().parents[2]
repository = root / "libs/engines"
original = repository / "org/luaj/luaj-jse/3.0.1/luaj-jse-3.0.1.jar"
assert hashlib.sha256(original.read_bytes()).hexdigest() == (
    "9b1f0a3e8f68427c6d74c2bf00ae0e6dbfce35994d3001fed4cef6ecda50be55")
work = root / "Temp/port-1.21.1-20261126/luaj-relocation"
work.mkdir(parents=True, exist_ok=True)
classpath = os.pathsep.join(map(str, (args.asm, args.commons)))
subprocess.run([str(args.jdk / "bin/javac.exe"), "-encoding", "UTF-8", "--release", "17",
                "-cp", classpath, "-d", str(work), str(Path(__file__).with_name("tools") / "RelocateLuaJ.java")], check=True)
version = "3.0.1-internal-2"
target = repository / f"top/cnpcscripting/embedded/luaj/{version}/luaj-{version}.jar"
target.parent.mkdir(parents=True, exist_ok=True)
subprocess.run([str(args.jdk / "bin/java.exe"), "-cp", os.pathsep.join((str(work), classpath)),
                "RelocateLuaJ", str(original), str(target)], check=True)
target.with_suffix(".pom").write_text(f'''<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>top.cnpcscripting.embedded</groupId><artifactId>luaj</artifactId><version>{version}</version>
  <name>LuaJ 3.0.1 - CNPC Scripting internal package</name>
  <licenses><license><name>MIT License</name><url>https://opensource.org/licenses/MIT</url></license></licenses>
</project>
''', encoding="utf-8")
print(f"{target}: {target.stat().st_size} bytes; SHA256={hashlib.sha256(target.read_bytes()).hexdigest()}")
