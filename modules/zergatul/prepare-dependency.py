"""Build the pinned, relocated Zergatul compiler for Java 17; never run scripts/tests."""
import hashlib
from pathlib import Path
import re
import subprocess
from urllib.request import urlopen
import zipfile

ROOT = Path(__file__).resolve().parents[2]
COMMIT = "1a29d05b2006916d5865d1f20239df2a3e3c52b9"
VERSION = "0.0.0-1a29d05b-java17-3"
WORK = ROOT / "Temp/port-1.21.1-20261126/zergatul-java17"
REPO = ROOT / "libs/engines"
JAVAC = Path("C:/BinApps/Java/jdk21/bin/javac.exe")

def central(coordinate):
    base = "https://repo.maven.apache.org/maven2/" + coordinate
    target = REPO / (coordinate + ".jar")
    for suffix in (".jar", ".pom"):
        dest = REPO / (coordinate + suffix)
        data = dest.read_bytes() if dest.exists() else urlopen(base + suffix, timeout=60).read()
        expected = urlopen(base + suffix + ".sha1", timeout=30).read().decode().split()[0]
        assert hashlib.sha1(data).hexdigest() == expected, dest
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(data)
    print(target.relative_to(ROOT), hashlib.sha256(target.read_bytes()).hexdigest())
    return target

asm = central("org/ow2/asm/asm/9.6/asm-9.6")
annotations = central("org/jspecify/jspecify/1.0.0/jspecify-1.0.0")
central("org/luaj/luaj-jse/3.0.1/luaj-jse-3.0.1")
WORK.mkdir(parents=True, exist_ok=True)
archive = WORK / (COMMIT + ".zip")
if not archive.exists():
    archive.write_bytes(urlopen("https://codeload.github.com/Zergatul/java-scripting-language/zip/" + COMMIT, timeout=90).read())
print("Upstream ZIP SHA256", hashlib.sha256(archive.read_bytes()).hexdigest())
assert hashlib.sha256(archive.read_bytes()).hexdigest() == "ac590e144a24907ef4c296255134630aff62e04947ed70341db75cbb04802b00"
sources = []
with zipfile.ZipFile(archive) as upstream:
    license_text = upstream.read("java-scripting-language-" + COMMIT + "/LICENSE")
    for entry in upstream.namelist():
        if "/src/main/java/" not in entry or not entry.endswith(".java"):
            continue
        relative = entry.split("/src/main/java/", 1)[1]
        text = upstream.read(entry).decode("utf-8").replace("\r\n", "\n")
        text = text.replace("com.zergatul.scripting", "top.cnpcscripting.internal.zergatul")
        text = text.replace("com/zergatul/scripting", "top/cnpcscripting/internal/zergatul")
        # Java 21 collection convenience calls -> the same Java 17 List operations.
        receiver = r"([A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*(?:\(\))?)*)"
        text = re.sub(receiver + r"\.getFirst\(\)", r"\1.get(0)", text)
        text = re.sub(receiver + r"\.getLast\(\)", lambda m: m[1] + ".get(" + m[1] + ".size() - 1)", text)
        text = text.replace("return chain.reversed();", "java.util.Collections.reverse(chain);\n        return chain;")
        text = text.replace("CLASS_FILE_VERSION = V21", "CLASS_FILE_VERSION = V17")
        text = text.replace("parameters.addFirst(", "parameters.add(0, ")
        text = text.replace("if (type instanceof SClassType && getFunctionalInterface(type) instanceof SFunctionalInterface funcInterface) {",
                            "SFunctionalInterface funcInterface = getFunctionalInterface(type);\n            if (type instanceof SClassType && funcInterface != null) {")
        if relative.endswith("TypeDisplayFormatter.java"):
            text = re.sub(r"return switch \(type\) \{(.*?)\n        };", lambda m:
                "\n".join("        if (type instanceof " + match[1] + " " + match[2] + ") return " + match[3] + ";"
                          for match in re.finditer(r"case (\w+) (\w+) -> (.*?);", m[1]))
                + "\n        return type.toString();", text, flags=re.S)
        # A language compiler in its own NeoForge module must read the accessed mod.
        if relative.endswith("/Binder.java"):
            text = re.sub(r"MethodHandles\.privateLookupIn\(([^,]+), lookup\);",
                          r"Binder.class.getModule().addReads(\1.getModule());\n                MethodHandles.privateLookupIn(\1, lookup);", text)
        # Generated roots and mod types must use the caller's NeoForge class loader.
        if relative.endswith("ClassLoaderContext.java"):
            text = text.replace("new DynamicCompilerClassLoader()", "new DynamicCompilerClassLoader(javaTypeClassLoader)")
        if relative.endswith("DynamicCompilerClassLoader.java"):
            text = text.replace("    public DynamicCompilerClassLoader() {", "    public DynamicCompilerClassLoader(ClassLoader parent) { super(parent); }\n\n    public DynamicCompilerClassLoader() {")
        dest = WORK / "sources" / relative.replace("com/zergatul/scripting", "top/cnpcscripting/internal/zergatul")
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_text(text, encoding="utf-8")
        sources.append(dest)
classes = WORK / "classes"
classes.mkdir(exist_ok=True)
arguments = WORK / "javac.args"
arguments.write_text("\n".join('"' + str(p).replace("\\", "/") + '"' for p in sources), encoding="utf-8")
subprocess.run([str(JAVAC), "-J-Dfile.encoding=UTF-8", "--release", "17", "-encoding", "UTF-8", "-parameters", "-cp",
                str(asm) + ";" + str(annotations), "-d", str(classes), "@" + str(arguments)], check=True)
target = REPO / "top/cnpcscripting/embedded/zergatul" / VERSION
target.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(target / ("zergatul-" + VERSION + ".jar"), "w", zipfile.ZIP_DEFLATED) as jar:
    jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nAutomatic-Module-Name: top.cnpcscripting.internal.zergatul\r\nFMLModType: LIBRARY\r\n\r\n")
    jar.writestr("META-INF/LICENSE-zergatul", license_text)
    for file in sorted(classes.rglob("*.class")):
        jar.write(file, file.relative_to(classes).as_posix())
with zipfile.ZipFile(target / ("zergatul-" + VERSION + "-sources.jar"), "w", zipfile.ZIP_DEFLATED) as jar:
    jar.writestr("META-INF/LICENSE-zergatul", license_text)
    for file in sources:
        jar.write(file, file.relative_to(WORK / "sources").as_posix())
(target / ("zergatul-" + VERSION + ".pom")).write_text(
    '<project><modelVersion>4.0.0</modelVersion><groupId>top.cnpcscripting.embedded</groupId>'
    '<artifactId>zergatul</artifactId><version>' + VERSION + '</version></project>', encoding="utf-8")
print("Built Zergatul Java 17 dependency:", len(sources), "sources")
