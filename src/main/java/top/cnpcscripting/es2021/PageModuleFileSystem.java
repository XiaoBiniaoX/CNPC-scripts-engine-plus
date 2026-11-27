package top.cnpcscripting.es2021;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import org.graalvm.polyglot.io.FileSystem;

/** GraalJS 21.2 exposes a module namespace through import(), not eval().
 * Serve the unsaved editor page as one virtual file; real imports use the default FS. */
final class PageModuleFileSystem {
    static final Path PAGE = Paths.get(".cnpcscripting-page.mjs").toAbsolutePath().normalize();
    private PageModuleFileSystem() {}
    static FileSystem create(String source) {
        FileSystem disk = FileSystem.newDefaultFileSystem();
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        return (FileSystem)Proxy.newProxyInstance(FileSystem.class.getClassLoader(), new Class<?>[]{FileSystem.class}, (proxy, method, args) -> {
            if (args != null && args.length > 0 && args[0] instanceof Path
                    && ((Path)args[0]).toAbsolutePath().normalize().equals(PAGE)) {
                switch (method.getName()) {
                    case "toRealPath": return PAGE;
                    case "checkAccess": return null;
                    case "readAttributes": return Collections.singletonMap("size", (long)bytes.length);
                    case "newByteChannel": return new SeekableByteChannel() {
                        private int position;
                        private boolean open = true;
                        public int read(ByteBuffer target) throws IOException {
                            if (!open) throw new java.nio.channels.ClosedChannelException();
                            if (position >= bytes.length) return -1;
                            int size = Math.min(target.remaining(), bytes.length - position);
                            target.put(bytes, position, size); position += size; return size;
                        }
                        public int write(ByteBuffer source) { throw new NonWritableChannelException(); }
                        public long position() { return position; }
                        public SeekableByteChannel position(long next) { position = Math.toIntExact(next); return this; }
                        public long size() { return bytes.length; }
                        public SeekableByteChannel truncate(long size) { throw new NonWritableChannelException(); }
                        public boolean isOpen() { return open; }
                        public void close() { open = false; }
                    };
                }
            }
            if (method.getName().equals("getEncoding")) return StandardCharsets.UTF_8;
            if (method.getName().equals("newByteChannel")) {
                Path path = (Path)args[0];
                Es2021Runtime.checkModule(path.toString(), new String(java.nio.file.Files.readAllBytes(path), StandardCharsets.UTF_8));
            }
            try { return method.invoke(disk, args); }
            catch (InvocationTargetException failure) { throw failure.getCause(); }
        });
    }
}
