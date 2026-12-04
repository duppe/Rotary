from pathlib import Path
import sys
root=Path(sys.argv[1])
p=root/'app/build.gradle'
s=p.read_text()
# add runner inside defaultConfig if absent
if 'testInstrumentationRunner' not in s:
    s=s.replace('targetSdk 36', 'targetSdk 36\n        testInstrumentationRunner "androidx.test.runner.AndroidJUnitRunner"')
if "androidx.test.ext:junit" not in s:
    s += "\n\ndependencies {\n    androidTestImplementation 'androidx.test.ext:junit:1.2.1'\n    androidTestImplementation 'androidx.test:runner:1.6.2'\n}\n"
p.write_text(s)
