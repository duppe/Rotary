from pathlib import Path
import sys
root=Path(sys.argv[1])
p=root/'app/build.gradle'
s=p.read_text()
if "com.arthenica:smart-exception-java:0.2.1" not in s:
    s += "\n\ndependencies {\n    implementation 'com.arthenica:smart-exception-java:0.2.1'\n}\n"
p.write_text(s)
assert "com.arthenica:smart-exception-java:0.2.1" in p.read_text()
