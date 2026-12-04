from pathlib import Path
import sys
root=Path(sys.argv[1])

# app/build.gradle
p=root/'app/build.gradle'
s=p.read_text()
s=s.replace("versionCode 6", "versionCode 7").replace("versionName '1.0.5'", "versionName '1.0.6'")
if "dev.ffmpegkit-maintained:ffmpeg-kit-full" not in s:
    s += "\n\ndependencies {\n    implementation 'dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.9'\n}\n"
p.write_text(s)

# StreamDownloader
p=root/'app/src/main/java/no/haavald/streamsaver/core/StreamDownloader.java'
s=p.read_text()
marker="    public static final class Result {\n"
insert="""    /** Signals an HLS master where audio is carried in a separate rendition. */
    public static final class SeparateAudioException extends IOException {
        public final String masterUrl;
        public SeparateAudioException(String masterUrl) {
            super("Denne HLS-strømmen har separat lyd og bilde. Slår dem sammen …");
            this.masterUrl = masterUrl;
        }
    }

"""
if "class SeparateAudioException" not in s:
    s=s.replace(marker,insert+marker)
s=s.replace('throw new IOException("Denne HLS-varianten har et separat lydspor. Denne versjonen trenger lyd og bilde i samme strøm.");',
            'throw new SeparateAudioException(playlist.url.toExternalForm());')
p.write_text(s)

# MainActivity
p=root/'app/src/main/java/no/haavald/streamsaver/MainActivity.java'
s=p.read_text().replace("StrømLagrer 1.0.5","StrømLagrer 1.0.6").replace("By Duppe · v1.0.5","By Duppe · v1.0.6")
s=s.replace("• HLS (.m3u8), både ferdig video og live, med lyd og video i samme strøm. Ved format- eller tidslinjeskifte lagres flere deler.",
            "• HLS (.m3u8), både ferdig video og live. Vanlig HLS lagres direkte. HLS med separat lyd og bilde slås automatisk sammen uten ny videokoding.")
s=s.replace("Separat HLS-lydspor, DASH, UDP, RTSP, YouTube og DRM-beskyttet innhold støttes ikke i denne utgaven.",
            "DASH, UDP, RTSP, YouTube og DRM-beskyttet innhold støttes ikke i denne utgaven.")
p.write_text(s)

# DownloadService
p=root/'app/src/main/java/no/haavald/streamsaver/DownloadService.java'
s=p.read_text()
s=s.replace("private volatile StreamDownloader downloader;","private volatile StreamDownloader downloader;\n    private volatile HlsMergeHelper hlsMergeHelper;")
s=s.replace("downloader = null;","downloader = null;\n        hlsMergeHelper = null;",1)
old="""                downloader = new StreamDownloader(new SafStorage(getContentResolver(), Uri.parse(tree)), this::onProgress, temp, requestContext);
                if (stopRequested) downloader.stop(discardRequested);
                StreamDownloader.Result result = downloader.download(mediaUrl, name, best, duration);
                files = result.files;
                partial = result.stopped;
                status = result.discarded ? "Avbrutt og slettet" : result.stopped ? "Stoppet og beholdt" : "Ferdig";
                message = result.message;"""
new="""                SafStorage storage = new SafStorage(getContentResolver(), Uri.parse(tree));
                downloader = new StreamDownloader(storage, this::onProgress, temp, requestContext);
                if (stopRequested) downloader.stop(discardRequested);
                try {
                    StreamDownloader.Result result = downloader.download(mediaUrl, name, best, duration);
                    files = result.files;
                    partial = result.stopped;
                    status = result.discarded ? "Avbrutt og slettet" : result.stopped ? "Stoppet og beholdt" : "Ferdig";
                    message = result.message;
                } catch (StreamDownloader.SeparateAudioException separate) {
                    downloader = null;
                    hlsMergeHelper = new HlsMergeHelper(this, storage, requestContext, this::updateText);
                    if (stopRequested) hlsMergeHelper.cancel();
                    HlsMergeHelper.Result merged = hlsMergeHelper.merge(separate.masterUrl, name, duration);
                    files = Collections.singletonList(merged.target);
                    partial = merged.stopped;
                    if (merged.stopped) {
                        status = discardRequested ? "Avbrutt" : "Stoppet og beholdt";
                        message = discardRequested ? "Sammenslåingen ble avbrutt." : "Sammenslåingen ble stoppet. Filen kan være ufullstendig.";
                        if (discardRequested) { try { merged.target.delete(); } catch (Exception ignored) {} files = Collections.emptyList(); }
                    } else {
                        status = "Ferdig";
                        message = "Lyd og bilde ble slått sammen til én MKV-fil uten ny videokoding.";
                    }
                    hlsMergeHelper = null;
                }"""
if old not in s: raise SystemExit("download block not found")
s=s.replace(old,new)
needle="""        StreamDownloader d = downloader;
        if (d != null) d.stop(discardRequested);"""
replacement="""        StreamDownloader d = downloader;
        if (d != null) d.stop(discardRequested);
        HlsMergeHelper m = hlsMergeHelper;
        if (m != null) m.cancel();"""
s=s.replace(needle,replacement,1)
destroy_old="""            StreamDownloader d = downloader;
            if (d != null) d.stop(discardRequested);
        }
        if (wakeLock != null"""
destroy_new="""            StreamDownloader d = downloader;
            if (d != null) d.stop(discardRequested);
            HlsMergeHelper merge = hlsMergeHelper;
            if (merge != null) merge.cancel();
        }
        if (wakeLock != null"""
s=s.replace(destroy_old,destroy_new)
p.write_text(s)

# copy helper
helper=(Path(__file__).parent/'HlsMergeHelper.java').read_text()
(root/'app/src/main/java/no/haavald/streamsaver/HlsMergeHelper.java').write_text(helper)

assert "Åpne nettside og velg strøm" in (root/'app/src/main/java/no/haavald/streamsaver/MainActivity.java').read_text()
assert "HlsMergeHelper" in (root/'app/src/main/java/no/haavald/streamsaver/DownloadService.java').read_text()
assert "ffmpeg-kit-full:8.1.9" in (root/'app/build.gradle').read_text()
