"""patch.py <source folder> [version]: lets a copy of the app find the rebuilt projector services, and gives it another version."""
import re, sys
root = sys.argv[1] + '/'; app = root + 'src/com/xgimi/dynamicengine/'

def change(path, pattern, by, count=1):
    text = open(path, newline='').read()
    text, n = re.subn(pattern, by, text)
    if n != count: sys.exit(f'{path}: found {n} times, expected {count}: {pattern}')
    open(path, 'w', newline='').write(text)

change(app + 'XgimiHardwareBridge.java', r'Class<\?> smCls = Class\.forName\("android\.os\.ServiceManager"\);\s*Method getSvc = [^;]*;\s*Object res = getSvc\.invoke\(null, name\);', 'Object res = HalProvider.get(name);')
change(app + 'VssLumaCapture.java', r'File nativeDir = stageNativeLibs\((\w+)\);\s*ClassLoader cl = getOrCreateClassLoader\(\w+, nativeDir\);', r'ClassLoader cl = \1.getClassLoader();')
change(root + 'AndroidManifest.xml', '</application>', '<provider android:name=".HalProvider" android:authorities="com.xgimi.dynamicengine.hal" android:exported="false" android:process=":hal" /></application>')
if len(sys.argv) > 2:
    v = sys.argv[2]; a, b, c = map(int, v.split('.'))
    change(root + 'AndroidManifest.xml', r'versionName="[^"]*"', f'versionName="{v}"')
    change(root + 'AndroidManifest.xml', r'versionCode="\d+"', f'versionCode="{a * 1000000 + b * 10000 + c * 100 + 99}"')
    change(app + 'WebControlServer.java', r' VERSION = "[^"]*"', f' VERSION = "{v}"')
