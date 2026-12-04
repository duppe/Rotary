package no.haavald.streamsaver;

import android.content.Context;
import android.net.Uri;
import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegKitConfig;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;
import java.io.IOException;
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
        String output = FFmpegKitConfig.getSafParameterForWrite(context, Uri.parse(target.id()));
        if (output == null || output.isEmpty()) {
            safeDelete(target);
            throw new IOException("Kunne ikke åpne valgt lagringsmappe for sammenslått HLS.");
        }

        List<String> args = new ArrayList<>();
        args.add("-hide_banner");
        args.add("-loglevel"); args.add("warning");
        if (!requestContext.userAgent.isEmpty()) { args.add("-user_agent"); args.add(requestContext.userAgent); }
        String headers = buildHeaders();
        if (!headers.isEmpty()) { args.add("-headers"); args.add(headers); }
        if (maxDurationMillis > 0 && maxDurationMillis < 350L * 60L * 1000L) {
            args.add("-t"); args.add(String.format(java.util.Locale.ROOT, "%.3f", maxDurationMillis / 1000.0));
        }
        String inputUrl = normalizeUrl(masterUrl);
        args.add("-i"); args.add(inputUrl);
        args.add("-map"); args.add("0:v:0?");
        args.add("-map"); args.add("0:a:0?");
        args.add("-c"); args.add("copy");
        args.add("-max_muxing_queue_size"); args.add("4096");
        args.add("-f"); args.add("matroska");
        args.add(output);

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
        if (cancelRequested || ReturnCode.isCancel(rc)) return new Result(target, true);
        if (!ReturnCode.isSuccess(rc)) {
            String logs = safe(session.getAllLogsAsString());
            safeDelete(target);
            throw new IOException("Kunne ikke slå sammen HLS-lyd og bilde." + summarize(logs));
        }
        return new Result(target, false);
    }

    private String buildHeaders() {
        StringBuilder h = new StringBuilder();
        if (!requestContext.referer.isEmpty()) h.append("Referer: ").append(requestContext.referer).append("\r\n");
        if (!requestContext.cookie.isEmpty()) h.append("Cookie: ").append(requestContext.cookie).append("\r\n");
        if (!requestContext.origin.isEmpty()) h.append("Origin: ").append(requestContext.origin).append("\r\n");
        return h.toString();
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
