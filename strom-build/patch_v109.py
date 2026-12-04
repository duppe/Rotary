from pathlib import Path
import sys
root=Path(sys.argv[1])

p=root/'app/build.gradle'
s=p.read_text().replace("versionCode 9","versionCode 10").replace("versionName '1.0.8'","versionName '1.0.9'")
p.write_text(s)

p=root/'app/src/main/java/no/haavald/streamsaver/MainActivity.java'
s=p.read_text().replace("StrømLagrer 1.0.8","StrømLagrer 1.0.9").replace("By Duppe · v1.0.8","By Duppe · v1.0.9")
p.write_text(s)

assert "By Duppe · v1.0.9" in p.read_text()
