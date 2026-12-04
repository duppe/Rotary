from pathlib import Path
import sys
root=Path(sys.argv[1])

p=root/'app/build.gradle'
s=p.read_text().replace("versionCode 10","versionCode 11").replace("versionName '1.0.9'","versionName '1.0.10'")
p.write_text(s)

p=root/'app/src/main/java/no/haavald/streamsaver/MainActivity.java'
s=p.read_text().replace("StrømLagrer 1.0.9","StrømLagrer 1.0.10").replace("By Duppe · v1.0.9","By Duppe · v1.0.10")
p.write_text(s)

assert "By Duppe · v1.0.10" in p.read_text()
