from pathlib import Path
import sys
root=Path(sys.argv[1])
p=root/'app/build.gradle'
s=p.read_text().replace("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7","dev.ffmpegkit-maintained:ffmpeg-kit-https:8.1.7")
p.write_text(s)
assert "ffmpeg-kit-https:8.1.7" in p.read_text()
