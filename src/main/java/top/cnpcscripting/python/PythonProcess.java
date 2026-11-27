package top.cnpcscripting.python;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import top.cnpcscripting.CnpcScripting;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Shared UTF-8 transport. Sources travel on stdin, not the Windows command line. */
final class PythonProcess implements AutoCloseable {
    static final class Timeout extends IOException {
        Timeout() { super("Python operation timed out; interpreter terminated."); }
    }
    private static final Gson JSON = new com.google.gson.GsonBuilder().serializeNulls().create();
    final Process process;
    private final PrintWriter input;
    private final BlockingQueue<JsonObject> messages = new LinkedBlockingQueue<>(128);

    PythonProcess(String resource) throws IOException {
        String executable = System.getProperty("cnpcscripting.python");
        if (executable == null) executable = CnpcScripting.pythonExecutable;
        if (executable.equals("auto")) {
            String local = System.getenv("LOCALAPPDATA");
            Path installed = local == null ? null : java.nio.file.Paths.get(local, "Programs", "Python", "Python315", "python.exe");
            executable = installed != null && Files.isRegularFile(installed) ? installed.toString() : "python3.15";
        }
        String source;
        try (var stream = PythonProcess.class.getResourceAsStream(resource)) {
            if (stream == null) throw new IOException("Missing Python resource: " + resource);
            source = new String(com.google.common.io.ByteStreams.toByteArray(stream), StandardCharsets.UTF_8);
        }
        process = new ProcessBuilder(executable, "-I", "-B", "-u", "-X", "utf8", "-c",
                "import sys,json;exec(compile(json.loads(sys.stdin.readline()),'<cnpc-worker>','exec'))")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        input = new PrintWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8), true);
        input.println(JSON.toJson(source));
        Thread reader = new Thread(() -> {
            try (var output = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = output.readLine()) != null) messages.put(JSON.fromJson(line, JsonObject.class));
            } catch (IOException | InterruptedException | RuntimeException failure) {
                // receive() reports the failed pipe to its owner.
            } finally {
                JsonObject ended = new JsonObject();
                ended.addProperty("kind", "eof");
                messages.offer(ended);
            }
        }, "CNPC Python pipe");
        reader.setDaemon(true);
        reader.start();
    }

    JsonObject receive(long deadline) throws IOException, InterruptedException {
        JsonObject message = messages.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        if (message == null) throw new Timeout();
        if (message.get("kind").getAsString().equals("eof")) throw new IOException("Python interpreter exited or its pipe failed.");
        return message;
    }

    void send(JsonObject message) throws IOException {
        input.println(JSON.toJson(message));
        if (input.checkError()) throw new IOException("Python input pipe closed.");
    }

    @Override public void close() {
        process.destroyForcibly();
        input.close();
    }
}
