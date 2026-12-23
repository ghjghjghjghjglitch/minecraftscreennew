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
    volatile int width, height;
    volatile float screenW, screenH; // size of the picture in blocks
    private volatile String lastError = "";
    private record Source(String video, String audio, long duration, long expires) {}
    private static final Map<String, Source> CACHE = new java.util.concurrent.ConcurrentHashMap<>();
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
        resize(panel.num("width"), panel.num("height"));
        thread(this::video);
    }

    Playback(String entry, int width, int height) {
        this.panel = null;
        this.url = entry.split("\n")[0];
        this.width = width;
        this.height = height;
        thread(this::video);
    }

    private void resize(float w, float h) {
        screenW = w;
        screenH = h;
        width = Math.max(2, Math.round(w >= h ? 854 : 854 * w / h) / 2 * 2);
        height = Math.max(2, Math.round(w >= h ? 854 * h / w : 854) / 2 * 2);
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

    private synchronized Process start(List<String> command) throws IOException {
        if (closed) throw new IOException("closed");
        List<String> full = new ArrayList<>(command);
        Path tools = tools();
        if (tools != null) full.set(0, tools.resolve(full.get(0) + ".exe").toString());
        ProcessBuilder builder = new ProcessBuilder(full);
        // Lets yt-dlp find the bundled deno and ffmpeg
        if (tools != null) builder.environment().merge("PATH", tools.toString(), (old, dir) -> dir + File.pathSeparator + old);
        Process p = builder.start();
        processes.add(p);
        // Keep the last error line so failures can be explained
        thread(() -> {
            try (var reader = new BufferedReader(new InputStreamReader(p.getErrorStream()))) {
                String line;
                while ((line = reader.readLine()) != null) if (!line.isBlank()) lastError = line;
            }
        });
        return p;
    }

    private List<String> lines(List<String> command) throws IOException {
        return new BufferedReader(new InputStreamReader(start(command).getInputStream())).lines().toList();
    }

    private Source resolve() throws Exception {
        if (url.startsWith("file:")) {
            local = true;
            String id = url.substring(5);
            Path path = null;
            while (!closed && path == null) {
                var mc = net.minecraft.client.Minecraft.getInstance();
                Path found = mc.submit(() -> ClientMedia.file(id)).join();
                path = found;
                if (path == null) Thread.sleep(250);
            }
            if (path == null) throw new IOException("closed");
            return new Source(path.toString(), path.toString(), 0, 0);
        }
        URI uri = URI.create(url);
        if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()))
            throw new IOException("Only web links are allowed");
        String host = String.valueOf(uri.getHost());
        boolean site = List.of("youtube.com", "youtu.be", "vimeo.com", "twitch.tv").stream()
            .anyMatch(d -> host.equals(d) || host.endsWith("." + d));
        if (!site) return new Source(url, url, 0, 0);
        Source cached = CACHE.get(url);
        if (cached != null && cached.expires > System.currentTimeMillis()) return cached;
        // Segmented (m3u8) streams first: they can jump around long videos
        List<String> out = lines(List.of("yt-dlp", "--no-playlist", "--no-warnings", "-f",
            "bv*[height<=720][protocol^=m3u8]+ba[protocol^=m3u8]/b[height<=720][protocol^=m3u8]/bv*[height<=720]+ba/b",
            "-O", "duration", "-O", "urls", "--", url));
        if (out.size() < 2) throw new IOException("yt-dlp failed: " + lastError);
        long length = out.get(0).matches("[0-9.]+") ? (long) (Double.parseDouble(out.get(0)) * 1000) : 0;
        Source source = new Source(out.get(1), out.get(out.size() > 2 ? 2 : 1), length,
            System.currentTimeMillis() + 3600_000);
        CACHE.put(url, source);
        return source;
    }

    private String protocols() { return local ? "file" : "http,https,tcp,tls,crypto"; }

    private List<String> ffmpeg(String source, long offset, boolean loop) {
        List<String> c = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-loglevel", "error",
            "-protocol_whitelist", protocols()));
        if (!local && !source.contains("m3u8"))
            c.addAll(List.of("-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5"));
        if (offset > 0) c.addAll(List.of("-ss", String.valueOf(offset / 1000.0)));
        if (loop) c.addAll(List.of("-ignore_loop", "0")); // the GIF reader’s own loop switch
        c.addAll(List.of("-i", source));
        return c;
    }

    private List<String> probe(String source, String entries) throws IOException {
        return lines(List.of("ffprobe", "-v", "error", "-protocol_whitelist", protocols(),
            "-select_streams", "v:0", "-show_entries", entries, "-of", "csv=p=0", source));
    }

    /** Shrinks the picture to the media's shape, staying inside the panel's width and height. */
    private void autoSize(String source, boolean wholeBlocks) throws IOException {
        List<String> out = probe(source, "stream=width,height");
        if (out.isEmpty() || !out.get(0).matches("[0-9]+,[0-9]+.*")) return;
        String[] size = out.get(0).split(",");
        float ratio = Float.parseFloat(size[0]) / Math.max(1, Float.parseFloat(size[1]));
        int maxW = panel.num("width"), maxH = panel.num("height");
        if (!wholeBlocks) {
            float w = Math.min(maxW, maxH * ratio);
            resize(w, w / ratio);
            return;
        }
        int bestW = 1, bestH = 1;
        double best = Double.MAX_VALUE;
        for (int w = 1; w <= maxW; w++)
            for (int h = 1; h <= maxH; h++) {
                double off = Math.abs(Math.log((double) w / h / ratio));
                if (off < best - 0.001 || off < best + 0.001 && w * h > bestW * bestH) {
                    best = off; bestW = w; bestH = h;
                }
            }
        resize(bestW, bestH);
    }

    private void video() throws Exception {
        Source source = resolve();
        String path = local ? url : String.valueOf(URI.create(url).getPath()).toLowerCase();
        boolean gif = path.toLowerCase().endsWith(".gif");
        boolean still = Net.isImage(path) && !gif;
        boolean image = still || gif;
        boolean paused = panel != null && panel.flag("paused") && !image;

        if (panel != null && !image) {
            duration = source.duration;
            if (duration == 0) thread(() -> {
                List<String> out = lines(List.of("ffprobe", "-v", "error", "-protocol_whitelist", protocols(),
                    "-show_entries", "format=duration", "-of", "csv=p=0", source.video));
                if (!out.isEmpty() && out.get(0).matches("[0-9.]+"))
                    duration = (long) (Double.parseDouble(out.get(0)) * 1000);
            });
        }
        if (Net.isAudio(path)) {
            if (paused || panel == null) frame.set(new byte[width * height * 4]);
            else audio(source.audio, true);
            return;
        }
        int fit = panel == null ? 0 : panel.num("fit");
        if (fit >= 3) autoSize(source.video, fit == 4);
        if (panel != null && !paused && !image) thread(() -> audio(source.audio, false));

        String size = width + ":" + height;
        String filter = switch (fit) {
            case 1, 3 -> "scale=" + size;
            case 2, 4 -> "scale=" + size + ":force_original_aspect_ratio=increase,crop=" + size;
            default -> "scale=" + size + ":force_original_aspect_ratio=decrease,pad=" + size + ":(ow-iw)/2:(oh-ih)/2";
        };
        boolean single = still || paused || panel == null;
        if (!single) filter += ",fps=" + FPS;
        String input = source.video;

        // Restarts from the current time if a stream drops early
        for (int attempt = 0; attempt < 3 && !closed; attempt++) {
            long offset = panel == null || image ? 0 : panel.position();
            List<String> c = ffmpeg(input, offset, gif && !single);
            if (single) c.addAll(List.of("-frames:v", "1"));
            c.addAll(List.of("-an", "-vf", filter, "-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"));
            long started = System.currentTimeMillis();
            long n = 0;
            try (InputStream in = start(c).getInputStream()) {
                for (; !closed; n++) {
                    byte[] data = in.readNBytes(width * height * 4);
                    if (data.length < width * height * 4) break;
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
            if (closed) return;
            boolean finished = single ? n > 0 : duration > 0 ? offset + n * 1000 / FPS >= duration - 3000 : n > 0;
            if (finished) return;
            CACHE.remove(url); // the link may have expired
            input = resolve().video;
        }
        if (!closed) error.set("Could not load " + url + " - " + lastError);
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
