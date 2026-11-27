import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import java.nio.file.Files;

/** Build tool only: rewrites class metadata without loading or executing LuaJ classes. */
public final class RelocateLuaJ {
    public static void main(String[] args) throws Exception {
        Remapper remapper = new Remapper() {
            @Override public String map(String name) {
                return name.startsWith("org/luaj/")
                        ? "top/cnpcscripting/internal/luaj/" + name.substring(9) : name;
            }
            @Override public Object mapValue(Object value) {
                if (value instanceof String text) {
                    return text.replace("org.luaj.", "top.cnpcscripting.internal.luaj.")
                            .replace("org/luaj/", "top/cnpcscripting/internal/luaj/");
                }
                return super.mapValue(value);
            }
        };
        try (ZipFile source = new ZipFile(args[0]);
             ZipOutputStream target = new ZipOutputStream(Files.newOutputStream(Path.of(args[1])))) {
            var entries = source.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                // Command-line launchers in the unnamed package are not part of the engine library.
                if (name.endsWith(".class") && !name.contains("/")) continue;
                byte[] data = source.getInputStream(entry).readAllBytes();
                if (name.endsWith(".class")) {
                    ClassWriter writer = new ClassWriter(0);
                    new ClassReader(data).accept(new ClassRemapper(writer, remapper), 0);
                    data = writer.toByteArray();
                } else if (name.startsWith("META-INF/services/") && !entry.isDirectory()) {
                    data = new String(data, StandardCharsets.UTF_8)
                            .replace("org.luaj.", "top.cnpcscripting.internal.luaj.")
                            .getBytes(StandardCharsets.UTF_8);
                }
                String mapped = name.replace("org/luaj/", "top/cnpcscripting/internal/luaj/")
                        .replace("org.luaj.", "top.cnpcscripting.internal.luaj.");
                ZipEntry output = new ZipEntry(mapped);
                output.setTime(0);
                target.putNextEntry(output);
                target.write(data);
                target.closeEntry();
            }
        }
    }
}
