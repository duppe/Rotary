package no.haavald.streamsaver;

import android.content.Context;
import android.net.Uri;
import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;
import java.io.IOException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import no.haavald.streamsaver.core.StreamDownloader;

final class HlsMergeHelper {
    interface Callback { void status(String status, String detail); }
    static final class Result {
        final StreamDownloader.Target target;
        final boolean stopped;
        Result(StreamDownloader.Target target, boolean stopped) { this.target = target; this.stopped = stopped; }
    }

    private final Context context;
    private final SafStorage storage;
    private final StreamDownloader.RequestContext requestContext;
    private final Callback callback;
    private volatile long sessionId = -1;
    private volatile boolean cancelRequested;

    HlsMergeHelper(Context context, SafStorage storage, StreamDownloader.RequestContext requestContext, Callback callback) {
        this.context = context.getApplicationContext();
        this.storage = storage;
        this.requestContext = requestContext == null ? StreamDownloader.RequestContext.empty() : requestContext;
        this.callback = callback;
    }

    void cancel() {
        cancelRequested = true;
        long id = sessionId;
        if (id >= 0) FFmpegKit.cancel(id);
    }

    Result merge(String masterUrl, String baseName, long maxDurationMillis) throws IOException {
        callback.status("Henter lyd + bilde …", "Denne HLS-strømmen har separate spor. Slår dem sammen uten å kode videoen på nytt.");
        StreamDownloader.Target target = storage.create(baseName + ".mkv", "video/x-matroska");
        File localOutput = new File(context.getCacheDir(), "hls-merge-" + System.nanoTime() + ".mkv");
        if (localOutput.exists() && !localOutput.delete()) {
            safeDelete(target);
            throw new IOException("Kunne ikke klargjøre midlertidig videofil.");
        }

        List<String> args = new ArrayList<>();
        args.add("-hide_banner");
        args.add("-loglevel"); args.add("warning");
        if (maxDurationMillis > 0 && maxDurationMillis < 350L * 60L * 1000L) {
            args.add("-t"); args.add(String.format(java.util.Locale.ROOT, "%.3f", maxDurationMillis / 1000.0));
        }
        SplitInputs split = resolveSplitInputs(new URL(normalizeUrl(masterUrl)));
        addNetworkOptions(args);
        args.add("-i"); args.add(split.video.toExternalForm());
        addNetworkOptions(args);
        args.add("-i"); args.add(split.audio.toExternalForm());
        args.add("-map"); args.add("0:v:0");
        args.add("-map"); args.add("1:a:0");
        args.add("-c"); args.add("copy");
        args.add("-max_muxing_queue_size"); args.add("4096");
        args.add("-f"); args.add("matroska");
        args.add(localOutput.getAbsolutePath());

        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<FFmpegSession> completed = new AtomicReference<>();
        try {
            FFmpegSession started = FFmpegKit.executeWithArgumentsAsync(args.toArray(new String[0]), session -> {
                completed.set(session);
                done.countDown();
            });
            sessionId = started.getSessionId();
            if (cancelRequested) FFmpegKit.cancel(sessionId);
            while (!done.await(500, TimeUnit.MILLISECONDS)) {
                if (cancelRequested) FFmpegKit.cancel(sessionId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cancel();
            safeDelete(target);
            throw new IOException("Sammenslåingen ble avbrutt.", e);
        } catch (RuntimeException e) {
            safeDelete(target);
            throw new IOException("Kunne ikke starte HLS-sammenslåingen: " + safe(e.getMessage()), e);
        } finally {
            sessionId = -1;
        }

        FFmpegSession session = completed.get();
        if (session == null) {
            safeDelete(target);
            throw new IOException("HLS-sammenslåingen avsluttet uten resultat.");
        }
        ReturnCode rc = session.getReturnCode();
        boolean stopped = cancelRequested || ReturnCode.isCancel(rc);
        if (!ReturnCode.isSuccess(rc) && !stopped) {
            String logs = safe(session.getAllLogsAsString());
            localOutput.delete();
            safeDelete(target);
            throw new IOException("Kunne ikke slå sammen HLS-lyd og bilde. Video=" + split.video
                    + " Lyd=" + split.audio + ". " + summarize(logs));
        }

        if (!localOutput.isFile() || localOutput.length() <= 0) {
            localOutput.delete();
            safeDelete(target);
            throw new IOException(stopped
                    ? "Opptaket ble stoppet før noen videodata var lagret."
                    : "FFmpeg fullførte uten å lage en videofil.");
        }

        try {
            copyToTarget(localOutput, target);
        } catch (IOException e) {
            localOutput.delete();
            safeDelete(target);
            throw new IOException("Video og lyd ble slått sammen, men filen kunne ikke kopieres til valgt mappe.", e);
        }
        localOutput.delete();
        return new Result(target, stopped);
    }

    private void addNetworkOptions(List<String> args) {
        if (!requestContext.userAgent.isEmpty()) { args.add("-user_agent"); args.add(requestContext.userAgent); }
        String headers = buildHeaders();
        if (!headers.isEmpty()) { args.add("-headers"); args.add(headers); }
    }

    private static final class SplitInputs {
        final URL video, audio;
        SplitInputs(URL video, URL audio) { this.video = video; this.audio = audio; }
    }

    private static final class VariantChoice {
        final URL video;
        final String audioGroup;
        final long bandwidth;
        VariantChoice(URL video, String audioGroup, long bandwidth) {
            this.video = video;
            this.audioGroup = audioGroup;
            this.bandwidth = bandwidth;
        }
    }

    private static final Pattern ATTR = Pattern.compile("([A-Z0-9-]+)=(\\\"[^\\\"]*\\\"|[^,]*)");

    private SplitInputs resolveSplitInputs(URL master) throws IOException {
        String text = fetchText(master);
        Map<String, URL> audioGroups = new LinkedHashMap<>();
        List<VariantChoice> variants = new ArrayList<>();

        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        Map<String,String> pending = null;
        for (String line : lines) {
            String t = line.trim();
            if (t.startsWith("#EXT-X-MEDIA:")) {
                Map<String,String> a = parseAttributes(t.substring(t.indexOf(':') + 1));
                if ("AUDIO".equalsIgnoreCase(a.get("TYPE"))) {
                    String group = a.get("GROUP-ID");
                    String uri = a.get("URI");
                    if (group != null && uri != null && !uri.isEmpty()) {
                        audioGroups.put(group, resolveUrl(master, uri));
                    }
                }
            } else if (t.startsWith("#EXT-X-STREAM-INF:")) {
                pending = parseAttributes(t.substring(t.indexOf(':') + 1));
            } else if (!t.isEmpty() && !t.startsWith("#") && pending != null) {
                URL video = resolveUrl(master, t);
                long bw = parseLong(pending.get("BANDWIDTH"));
                variants.add(new VariantChoice(video, pending.get("AUDIO"), bw));
                pending = null;
            }
        }

        if (variants.isEmpty()) throw new IOException("Fant ingen videovariant i HLS-masteren.");
        VariantChoice chosen = variants.get(0);
        for (VariantChoice v : variants) {
            if (v.bandwidth > chosen.bandwidth) chosen = v;
        }
        if (chosen.audioGroup == null || chosen.audioGroup.isEmpty()) {
            throw new IOException("HLS-masteren oppgir ikke hvilket separat lydspor som hører til videoen.");
        }
        URL audio = audioGroups.get(chosen.audioGroup);
        if (audio == null) {
            throw new IOException("Fant ikke lyd-playlisten for HLS-gruppen " + chosen.audioGroup + ".");
        }
        return new SplitInputs(chosen.video, audio);
    }

    private static Map<String,String> parseAttributes(String text) {
        Map<String,String> out = new LinkedHashMap<>();
        Matcher m = ATTR.matcher(text);
        while (m.find()) {
            String value = m.group(2).trim();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            out.put(m.group(1), value);
        }
        return out;
    }

    private static long parseLong(String value) {
        if (value == null) return 0L;
        try { return Long.parseLong(value.trim()); }
        catch (Exception e) { return 0L; }
    }

    private static void copyToTarget(File source, StreamDownloader.Target target) throws IOException {
        try (FileInputStream in = new FileInputStream(source); OutputStream out = target.open()) {
            byte[] buffer = new byte[256 * 1024];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                if (n > 0) out.write(buffer, 0, n);
            }
            out.flush();
        }
    }

    private String buildHeaders() {
        StringBuilder h = new StringBuilder();
        if (!requestContext.referer.isEmpty()) h.append("Referer: ").append(requestContext.referer).append("\r\n");
        // FFmpeg rejects excessively long HTTP headers. Public CDNs such as LWCDN
        // normally do not require the page's advertising cookies, so omit an
        // abnormally large cookie string rather than sending a broken/truncated one.
        if (!requestContext.cookie.isEmpty() && requestContext.cookie.length() <= 4096)
            h.append("Cookie: ").append(requestContext.cookie).append("\r\n");
        if (!requestContext.origin.isEmpty()) h.append("Origin: ").append(requestContext.origin).append("\r\n");
        return h.toString();
    }

    private static final Pattern URI_ATTR = Pattern.compile("URI=\\\"([^\\\"]+)\\\"");

    private File materializePlaylist(URL remote, File dir, Map<String, File> cache, int depth) throws IOException {
        if (depth > 12) throw new IOException("HLS-playlisten har for mange nivåer.");
        String key = remote.toExternalForm();
        File existing = cache.get(key);
        if (existing != null) return existing;

        String text = fetchText(remote);
        File local = new File(dir, "playlist-" + cache.size() + ".m3u8");
        cache.put(key, local);

        StringBuilder out = new StringBuilder(text.length() + 1024);
        String[] lines = text.replace("\\r\\n", "\\n").replace('\r', '\n').split("\\n", -1);
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                Matcher m = URI_ATTR.matcher(line);
                StringBuffer sb = new StringBuffer();
                while (m.find()) {
                    String raw = m.group(1);
                    URL absolute = resolveUrl(remote, raw);
                    String replacement = absolute.toExternalForm();
                    if (looksLikePlaylist(absolute)) {
                        File child = materializePlaylist(absolute, dir, cache, depth + 1);
                        replacement = child.toURI().toString();
                    }
                    m.appendReplacement(sb, Matcher.quoteReplacement("URI=\\\"" + replacement + "\\\""));
                }
                m.appendTail(sb);
                out.append(sb);
            } else if (!trimmed.isEmpty()) {
                URL absolute = resolveUrl(remote, trimmed);
                if (looksLikePlaylist(absolute)) {
                    File child = materializePlaylist(absolute, dir, cache, depth + 1);
                    out.append(child.toURI().toString());
                } else {
                    out.append(absolute.toExternalForm());
                }
            } else {
                out.append(line);
            }
            out.append('\n');
        }

        try (FileOutputStream fos = new FileOutputStream(local)) {
            fos.write(out.toString().getBytes(StandardCharsets.UTF_8));
        }
        return local;
    }

    private String fetchText(URL url) throws IOException {
        URL current = url;
        for (int redirects = 0; redirects < 8; redirects++) {
            HttpURLConnection c = (HttpURLConnection) current.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", requestContext.userAgent.isEmpty() ? "StreamSaver/1.0 (Android)" : requestContext.userAgent);
            c.setRequestProperty("Accept", "application/vnd.apple.mpegurl,application/x-mpegURL,text/plain,*/*");
            if (!requestContext.referer.isEmpty()) c.setRequestProperty("Referer", requestContext.referer);
            if (!requestContext.cookie.isEmpty()) c.setRequestProperty("Cookie", requestContext.cookie);
            if (!requestContext.origin.isEmpty()) c.setRequestProperty("Origin", requestContext.origin);
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null || location.trim().isEmpty()) throw new IOException("HLS-videresending mangler adresse.");
                current = resolveUrl(current, location);
                continue;
            }
            if (code < 200 || code >= 300) {
                c.disconnect();
                throw new IOException("HLS-serveren svarte HTTP " + code + ".");
            }
            try (InputStream in = c.getInputStream()) {
                byte[] bytes = readAll(in, 8 * 1024 * 1024);
                return new String(bytes, StandardCharsets.UTF_8);
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("For mange videresendinger i HLS-playlisten.");
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int total = 0, n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > max) throw new IOException("HLS-playlisten er uventet stor.");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static URL resolveUrl(URL base, String raw) throws IOException {
        if (raw == null) throw new IOException("Tom HLS-adresse.");
        String value = raw.trim();
        if (value.startsWith("https://") || value.startsWith("http://")) return new URL(value);
        if (value.startsWith("//")) return new URL(base.getProtocol() + ":" + value);
        if (value.matches("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(/.*)?$")) return new URL(base.getProtocol() + "://" + value);
        return new URL(base, value);
    }

    private static boolean looksLikePlaylist(URL url) {
        String p = url.getPath();
        return p != null && p.toLowerCase(java.util.Locale.ROOT).endsWith(".m3u8");
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        try { f.delete(); } catch (Exception ignored) {}
    }

    private static String normalizeUrl(String url) throws IOException {
        if (url == null) throw new IOException("HLS-adressen mangler.");
        String value = url.trim();
        if (value.startsWith("https://") || value.startsWith("http://")) return value;
        if (value.startsWith("//")) return "https:" + value;
        if (value.matches("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(/.*)?$")) return "https://" + value;
        throw new IOException("Ugyldig HLS-adresse: " + value);
    }

    private static String summarize(String logs) {
        if (logs == null || logs.trim().isEmpty()) return "";
        String one = logs.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (one.length() > 240) one = one.substring(one.length() - 240);
        return " " + one;
    }
    private static String safe(String s) { return s == null ? "" : s; }
    private static void safeDelete(StreamDownloader.Target t) { try { t.delete(); } catch (Exception ignored) {} }
}
