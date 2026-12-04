package no.haavald.streamsaver;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

import no.haavald.streamsaver.core.StreamDownloader;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class VgStreamDownloaderInstrumentedTest {
    private static final String PAGE = "https://www.vg.no/video/420241/siste-nytt-store-om-budsjettkaoset";

    @Test public void browserCapturedVgRequestFallsBackToPageResolver() {
        StreamDownloader.RequestContext ctx = new StreamDownloader.RequestContext(
                "Mozilla/5.0", PAGE, "", "https://www.vg.no");
        String chosen = DownloadService.vgResolverPage(
                "https://example.invalid/player/video/beacon", ctx);
        assertEquals(PAGE, chosen);
    }

    @Test public void exactVgPageResolvesAndDownloadsWithRealAppDownloader() throws Exception {
        VgResolver.Resolved resolved = VgResolver.resolve(PAGE, true);
        android.util.Log.i("VGAPPTEST", "RESOLVED=" + resolved.url);
        assertEquals("https://dd-vgtv.akamaized.net/vgtv/vod/2026/12/bqoavhqh1m47qpwhf9uuk/master.m3u8", resolved.url);

        File root = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), "vg-streamdownloader-test");
        deleteTree(root);
        assertTrue(root.mkdirs() || root.isDirectory());

        FileStorage storage = new FileStorage(root);
        StreamDownloader downloader = new StreamDownloader(
                storage,
                p -> android.util.Log.i("VGAPPTEST", "PROGRESS=" + p.status + " bytes=" + p.bytes + " seg=" + p.segments),
                root,
                StreamDownloader.RequestContext.empty());

        StreamDownloader.Result result = downloader.download(resolved.url, "vg-test", true, 5000L);
        android.util.Log.i("VGAPPTEST", "RESULT=" + result.message + " files=" + result.files.size());
        assertFalse(result.files.isEmpty());

        long total = 0;
        for (StreamDownloader.Target t : result.files) {
            FileTarget ft = (FileTarget)t;
            android.util.Log.i("VGAPPTEST", "FILE=" + ft.file + " bytes=" + ft.file.length() + " mime=" + ft.mime());
            total += ft.file.length();
        }
        assertTrue("Output too small: " + total, total > 100000L);
    }

    private static final class FileStorage implements StreamDownloader.Storage {
        private final File dir;
        FileStorage(File dir){this.dir=dir;}
        @Override public StreamDownloader.Target create(String name, String mime) throws IOException {
            File f = new File(dir, name);
            return new FileTarget(f, mime);
        }
    }

    private static final class FileTarget implements StreamDownloader.Target {
        final File file;
        final String mime;
        FileTarget(File file,String mime){this.file=file;this.mime=mime;}
        @Override public OutputStream open() throws IOException { return new FileOutputStream(file); }
        @Override public void delete() throws IOException { if(file.exists()&&!file.delete()) throw new IOException("delete failed"); }
        @Override public String id(){return file.getAbsolutePath();}
        @Override public String name(){return file.getName();}
        @Override public String mime(){return mime;}
    }

    private static void deleteTree(File f){
        if(f==null||!f.exists()) return;
        if(f.isDirectory()){File[] xs=f.listFiles(); if(xs!=null) for(File x:xs) deleteTree(x);}
        f.delete();
    }
}
