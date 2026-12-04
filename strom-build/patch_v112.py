from pathlib import Path
import sys
root=Path(sys.argv[1])

p=root/'app/build.gradle'
s=p.read_text()
s=s.replace("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.9","dev.ffmpegkit-maintained:ffmpeg-kit-https:8.1.9")
s=s.replace("versionCode 12","versionCode 13").replace("versionName '1.0.11'","versionName '1.0.12'")
p.write_text(s)

p=root/'app/src/main/java/no/haavald/streamsaver/MainActivity.java'
s=p.read_text().replace("StrømLagrer 1.0.11","StrømLagrer 1.0.12").replace("By Duppe · v1.0.11","By Duppe · v1.0.12")
p.write_text(s)

assert "ffmpeg-kit-https:8.1.9" in (root/'app/build.gradle').read_text()
assert "By Duppe · v1.0.12" in p.read_text()
