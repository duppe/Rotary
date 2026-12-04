from pathlib import Path
import sys
root=Path(sys.argv[1])

p=root/'app/build.gradle'
s=p.read_text()
s=s.replace("dev.ffmpegkit-maintained:ffmpeg-kit-https:8.1.9","dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7")
s=s.replace("versionCode 13","versionCode 14").replace("versionName '1.0.12'","versionName '1.0.13'")
p.write_text(s)

p=root/'app/src/main/java/no/haavald/streamsaver/MainActivity.java'
s=p.read_text().replace("StrømLagrer 1.0.12","StrømLagrer 1.0.13").replace("By Duppe · v1.0.12","By Duppe · v1.0.13")
p.write_text(s)

assert "ffmpeg-kit-full:8.1.7" in (root/'app/build.gradle').read_text()
assert "By Duppe · v1.0.13" in p.read_text()
