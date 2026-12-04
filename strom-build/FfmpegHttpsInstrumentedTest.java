package no.haavald.streamsaver;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class FfmpegHttpsInstrumentedTest {
    private static final String VIDEO = "https://lw-amedia-cf.lwcdn.com/cmaf/a0a75f56-c34d-4104-aad4-c08427b7baf4/playlist_1080_0_3_3.m3u8";
    private static final String AUDIO = "https://lw-amedia-cf.lwcdn.com/cmaf/a0a75f56-c34d-4104-aad4-c08427b7baf4/playlist_audio_en_1.m3u8";

    @Test public void exactSbStreamsWorkInsideAndroidFfmpegKit() throws Exception {
        FFmpegSession protocols = FFmpegKit.executeWithArguments(new String[]{"-hide_banner","-protocols"});
        String protocolLog = protocols.getAllLogsAsString();
        android.util.Log.i("SBTEST", "PROTOCOLS=" + protocolLog);
        assertTrue("FFmpegKit Android build lacks https protocol. Protocols: " + protocolLog,
                protocolLog != null && protocolLog.toLowerCase().contains("https"));

        File out = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), "sb-android-test.mkv");
        if (out.exists()) out.delete();

        String ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36";
        String ref = "Referer: https://www.sb.no/vis/reels/reels?selected=80-73-49617\r\n";
        String[] args = new String[]{
                "-hide_banner","-loglevel","warning",
                "-user_agent",ua,"-headers",ref,"-i",VIDEO,
                "-user_agent",ua,"-headers",ref,"-i",AUDIO,
                "-t","5",
                "-map","0:v:0","-map","1:a:0",
                "-c","copy","-f","matroska",
                out.getAbsolutePath()
        };
        FFmpegSession session = FFmpegKit.executeWithArguments(args);
        String logs = session.getAllLogsAsString();
        android.util.Log.i("SBTEST", "RETURN=" + session.getReturnCode());
        android.util.Log.i("SBTEST", "LOGS=" + logs);
        assertTrue("FFmpegKit failed. Logs: " + logs, ReturnCode.isSuccess(session.getReturnCode()));
        assertTrue("Output missing", out.isFile());
        assertTrue("Output too small: " + out.length(), out.length() > 100000);
    }
}
