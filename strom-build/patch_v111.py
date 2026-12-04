from pathlib import Path
import sys
root=Path(sys.argv[1])

p=root/'app/build.gradle'
s=p.read_text().replace("versionCode 11","versionCode 12").replace("versionName '1.0.10'","versionName '1.0.11'")
p.write_text(s)

p=root/'app/src/main/java/no/haavald/streamsaver/MainActivity.java'
s=p.read_text().replace("StrømLagrer 1.0.10","StrømLagrer 1.0.11").replace("By Duppe · v1.0.10","By Duppe · v1.0.11")
p.write_text(s)

assert "By Duppe · v1.0.11" in p.read_text()
