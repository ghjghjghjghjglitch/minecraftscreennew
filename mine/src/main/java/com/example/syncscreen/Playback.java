package com.example.syncscreen;

import javax.sound.sampled.*;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Decodes one entry with external ffmpeg, ffprobe and yt-dlp processes. */
class Playback {
    private static final int FPS = 30;
    final int width, height;
    final AtomicReference<byte[]> frame = new AtomicReference<>();
    private final AtomicReference<String> error = new AtomicReference<>();
    private final List<Process> processes = new ArrayList<>();
    private final PanelEntity panel; // null for gallery thumbnails
    private final String url;
    private boolean local;
    private volatile boolean closed;
    volatile float volume;
    volatile long duration;

    Playback(PanelEntity panel) {
        this.panel = panel;
        this.url = panel.current().split("\n")[0];
        int h = 854 * panel.num("height") / panel.num("width");
        this.height = Math.max(2, Math.min(854, h)) / 2 * 2;
        this.width = 854;
        thread(this::video);
    }

    Playback(String entry, int width, int height) {
        this.panel = null;
        this.url = entry.split("\n")[0];
        this.width = width;
        this.height = height;
        thread(this::video);
    }

    private static Path toolDir;

    /** Unpacks the programs packed in the jar (Windows). Null means use the ones installed on PATH. */
    private static synchronized Path tools() throws IOException {
        if (toolDir != null) return toolDir;
        if (!System.getProperty("os.name").startsWith("Windows")) return null;
        try (InputStream list = Playback.class.getResourceAsStream("/bin/files.txt")) {
            if (list == null) return null;
            byte[] names = list.readAllBytes();
            // A new folder for each different set of files, so updates are unpacked again
            Path dir = net.neoforged.fml.loading.FMLPaths.GAMEDIR.get()
                .resolve("syncscreen_tools").resolve(Integer.toHexString(Arrays.hashCode(names)));
            Files.createDirectories(dir);
            for (String name : new String(names).split("\\R")) {
                Path target = dir.resolve(name);
                if (Files.exists(target)) continue;
                Path part = dir.resolve(name + ".part");
                try (InputStream in = Playback.class.getResourceAsStream("/bin/" + name)) {
                    Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
                }
                Files.move(part, target);
            }
            return toolDir = dir;
        }
    }

    String takeError() { return error.getAndSet(null); }

    synchronized void close() {
        closed = true;
        processes.forEach(Process::destroyForcibly);
    }

    private interface Task { void run() throws Exception; }

    private void thread(Task task) {
        Thread t = new Thread(() -> {
            try { task.run(); }
            catch (Exception e) { if (!closed) error.set(e.getMessage()); }
        }, "syncscreen");
        t.setDaemon(true);
        t.start();
    }

    private synchronized Process start(List<String> command) throws IOException {
        if (closed) throw new IOException("closed");
        List<String> full = new ArrayList<>(command);
        Path tools = tools();
        if (tools != null) full.set(0, tools.resolve(full.get(0) + ".exe").toString());
        ProcessBuilder builder = new ProcessBuilder(full).redirectError(ProcessBuilder.Redirect.DISCARD);
        // Lets yt-dlp find the bundled deno and ffmpeg
        if (tools != null) builder.environment().merge("PATH", tools.toString(), (old, dir) -> dir + File.pathSeparator + old);
        Process p = builder.start();
        processes.add(p);
        return p;
    }

    private String firstLine(List<String> command) throws IOException {
        return new BufferedReader(new InputStreamReader(start(command).getInputStream())).readLine();
    }

    private String resolve() throws Exception {
        if (url.startsWith("file:")) {
            local = true;
            // Thumbnails may wait for the download
            Path path = null;
            String id = url.substring(5);
            while (!closed && path == null) {
                var mc = net.minecraft.client.Minecraft.getInstance();
                var found = mc.submit(() -> ClientMedia.file(id)).join();
                path = found;
                if (path == null) Thread.sleep(250);
            }
            if (path == null) throw new IOException("closed");
            return path.toString();
        }
        URI uri = URI.create(url);
        if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()))
            throw new IOException("Only web links are allowed");
        String host = String.valueOf(uri.getHost());
        boolean site = List.of("youtube.com", "youtu.be", "vimeo.com", "twitch.tv").stream()
            .anyMatch(d -> host.equals(d) || host.endsWith("." + d));
        if (!site) return url;
        String direct = firstLine(List.of("yt-dlp", "--no-playlist", "-f", "b[height<=720]/b", "-g", "--", url));
        if (direct == null) throw new IOException("yt-dlp could not read that link (try updating it)");
        return direct;
    }

    private String protocols() { return local ? "file" : "http,https,tcp,tls,crypto"; }

    private List<String> ffmpeg(String source, long offset, boolean loop) {
        List<String> c = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-loglevel", "error",
            "-protocol_whitelist", protocols()));
        if (offset > 0) c.addAll(List.of("-ss", String.valueOf(offset / 1000.0)));
        if (loop) c.addAll(List.of("-stream_loop", "-1"));
        c.addAll(List.of("-i", source));
        return c;
    }

    private void video() throws Exception {
        String source = resolve();
        String path = local ? url : String.valueOf(URI.create(url).getPath());
        boolean gif = path.toLowerCase().endsWith(".gif");
        boolean still = Net.isImage(path) && !gif;
        boolean image = still || gif;
        boolean paused = panel != null && panel.flag("paused") && !image;
        long offset = panel == null || image ? 0 : panel.position();

        if (panel != null && !image) thread(() -> {
            String s = firstLine(List.of("ffprobe", "-v", "error", "-protocol_whitelist", protocols(),
                "-show_entries", "format=duration", "-of", "csv=p=0", source));
            if (s != null && s.matches("[0-9.]+")) duration = (long) (Double.parseDouble(s) * 1000);
        });
        if (Net.isAudio(path)) {
            if (paused || panel == null) frame.set(new byte[width * height * 4]);
            else audio(source, true);
            return;
        }
        if (panel != null && !paused && !image) thread(() -> audio(source, false));

        int fit = panel == null ? 0 : panel.num("fit");
        String size = width + ":" + height;
        String filter = switch (fit) {
            case 1 -> "scale=" + size;
            case 2 -> "scale=" + size + ":force_original_aspect_ratio=increase,crop=" + size;
            default -> "scale=" + size + ":force_original_aspect_ratio=decrease,pad=" + size + ":(ow-iw)/2:(oh-ih)/2";
        };
        boolean single = still || paused || panel == null;
        List<String> c = ffmpeg(source, offset, gif && !single);
        if (single) c.addAll(List.of("-frames:v", "1"));
        else filter += ",fps=" + FPS;
        c.addAll(List.of("-an", "-vf", filter, "-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"));

        long started = System.currentTimeMillis();
        try (InputStream in = start(c).getInputStream()) {
            for (long n = 0; !closed; n++) {
                byte[] data = in.readNBytes(width * height * 4);
                if (data.length < width * height * 4) {
                    if (n == 0 && !closed) error.set("Could not load " + url);
                    return;
                }
                if (gif && !single) {
                    while (!closed && n * 1000 / FPS > System.currentTimeMillis() - started) Thread.sleep(5);
                } else if (!single) {
                    long time = offset + n * 1000 / FPS;
                    while (!closed && time > panel.position()) Thread.sleep(5);
                    if (panel.position() - time > 200) continue; // behind: skip
                }
                frame.set(data);
            }
        }
    }

    private void audio(String source, boolean visualize) throws Exception {
        long offset = panel.position();
        double speed = panel.num("speed") / 100.0;
        List<String> c = ffmpeg(source, offset, false);
        c.addAll(List.of("-vn", "-af", "atempo=" + speed, "-ac", "2", "-ar", "48000", "-f", "s16le", "pipe:1"));
        AudioFormat format = new AudioFormat(48000, 16, 2, true, false);
        float[] bars = new float[24];
        try (InputStream in = start(c).getInputStream();
             SourceDataLine line = AudioSystem.getSourceDataLine(format)) {
            line.open(format, 38400);
            line.start();
            byte[] chunk = new byte[3840]; // 20 ms
            for (long n = 0; !closed; n++) {
                if (in.readNBytes(chunk, 0, chunk.length) < chunk.length) break;
                long time = offset + (long) (n * 20 * speed);
                while (!closed && time > panel.position() + 200) Thread.sleep(5);
                if (panel.position() - time > 200) continue;
                if (visualize) frame.set(draw(chunk, bars));
                for (int i = 0; i < chunk.length; i += 2) {
                    int out = (int) (sample(chunk, i) * volume);
                    chunk[i] = (byte) out;
                    chunk[i + 1] = (byte) (out >> 8);
                }
                line.write(chunk, 0, chunk.length);
            }
        }
    }

    private static short sample(byte[] b, int i) {
        return (short) ((b[i] & 0xff) | (b[i + 1] << 8));
    }

    /** 24-band spectrum using the Goertzel algorithm. */
    private byte[] draw(byte[] chunk, float[] bars) {
        byte[] out = new byte[width * height * 4];
        for (int i = 3; i < out.length; i += 4) out[i] = (byte) 255;
        for (int band = 0; band < bars.length; band++) {
            double k = 2 * Math.cos(2 * Math.PI * 60 * Math.pow(200, band / 23.0) / 48000);
            double a = 0, b = 0;
            for (int i = 0; i < chunk.length; i += 4) {
                double next = sample(chunk, i) / 32768.0 + k * a - b;
                b = a;
                a = next;
            }
            double power = Math.sqrt(Math.max(0, a * a + b * b - k * a * b)) / 480;
            float level = (float) Math.min(1, Math.sqrt(power) * 2);
            bars[band] = Math.max(level, bars[band] * 0.85f);
            int x0 = band * width / 24 + 2, x1 = (band + 1) * width / 24 - 2;
            int top = height - Math.max(2, (int) (bars[band] * height * 0.9f));
            for (int y = top; y < height; y++)
                for (int x = x0; x < x1; x++) {
                    int at = (y * width + x) * 4;
                    out[at] = (byte) (60 + band * 8);
                    out[at + 1] = (byte) 200;
                    out[at + 2] = (byte) (255 - band * 6);
                }
        }
        return out;
    }
}
