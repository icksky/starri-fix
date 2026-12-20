import os, subprocess, zipfile, shutil, struct

proj = r'C:\Users\SkyChen\.gemini\antigravity\scratch\starri-fix-lsposed'
build = os.path.join(proj, 'build')
os.makedirs(build, exist_ok=True)
classes_dir = os.path.join(build, 'classes')
dex_dir = os.path.join(build, 'dex')
res_flat = os.path.join(build, 'res_flat')
tools_out = os.path.join(build, 'tools_classes')
fw_dir = os.path.join(build, 'fw_stub')
for d in (classes_dir, dex_dir, res_flat, tools_out, os.path.join(fw_dir, 'res', 'values')):
    os.makedirs(d, exist_ok=True)

ANDROID_JAR = r'C:\Users\SkyChen\.gradle\caches\8.9\transforms\1ac2aed687318a264c9e86fe9b8453f6\transformed\android.jar'
XPOSED_JAR = r'C:\Users\SkyChen\.gradle\caches\modules-2\files-2.1\de.robv.android.xposed\api\82\35866b507b360d4789ff389ad7386b6e8bbf6cc4\api-82.jar'
AAPT2 = r'C:\Users\SkyChen\.gradle\caches\transforms-4\d3dbb0457e6c3ddb83d90257c3af0a6c\transformed\aapt2-8.5.2-11315950-windows\aapt2.exe'
BUILDER_JAR = r'C:\Users\SkyChen\.gradle\caches\modules-2\files-2.1\com.android.tools.build\builder\8.5.2\e25f77efb95983b9e7f93575e86468a43e6d5784\builder-8.5.2.jar'
APKSIG_JAR = r'C:\Users\SkyChen\.gradle\caches\modules-2\files-2.1\com.android.tools.build\apksig\8.5.2\d51ecbc4a5b7a2c7832586a4dde18f61d92810a4\apksig-8.5.2.jar'

def run(cmd):
    print('>', ' '.join(cmd))
    subprocess.run(cmd, check=True)

# 0. Build minimal android framework stub APK with exact AOSP android.R.attr IDs
with open(os.path.join(fw_dir, 'AndroidManifest.xml'), 'w', encoding='utf-8') as f:
    f.write('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="android"/>\n')
with open(os.path.join(fw_dir, 'res', 'values', 'attrs.xml'), 'w', encoding='utf-8') as f:
    f.write('''<resources>
    <attr name="label" format="reference|string"/>
    <attr name="name" format="string"/>
    <attr name="hasCode" format="boolean"/>
    <attr name="value" format="string|integer|boolean|float|color|reference"/>
    <attr name="resource" format="reference"/>
    <attr name="minSdkVersion" format="integer|string"/>
    <attr name="versionCode" format="integer"/>
    <attr name="versionName" format="string"/>
    <attr name="targetSdkVersion" format="integer|string"/>
    <public type="attr" name="label" id="0x01010001"/>
    <public type="attr" name="name" id="0x01010003"/>
    <public type="attr" name="hasCode" id="0x0101000c"/>
    <public type="attr" name="value" id="0x01010024"/>
    <public type="attr" name="resource" id="0x01010025"/>
    <public type="attr" name="minSdkVersion" id="0x0101020c"/>
    <public type="attr" name="versionCode" id="0x0101021b"/>
    <public type="attr" name="versionName" id="0x0101021c"/>
    <public type="attr" name="targetSdkVersion" id="0x01010270"/>
</resources>
''')
fw_res_zip = os.path.join(fw_dir, 'fw_res.zip')
fw_apk = os.path.join(fw_dir, 'framework_stub.apk')
run([AAPT2, 'compile', '--dir', os.path.join(fw_dir, 'res'), '-o', fw_res_zip])
run([AAPT2, 'link', '--allow-reserved-package-id',
     '--manifest', os.path.join(fw_dir, 'AndroidManifest.xml'), '-o', fw_apk, fw_res_zip])

# 1. aapt2 compile module res
run([AAPT2, 'compile', '--dir', os.path.join(proj, 'res'), '-o', os.path.join(res_flat, 'res.zip')])

# 2. aapt2 link module APK
base_apk = os.path.join(build, 'base.apk')
run([
    AAPT2, 'link',
    '-I', fw_apk,
    '--manifest', os.path.join(proj, 'AndroidManifest.xml'),
    '-A', os.path.join(proj, 'assets'),
    '-o', base_apk,
    os.path.join(res_flat, 'res.zip'),
])

# 3. javac StarriFixHook.java
run([
    'javac', '--release', '11',
    '-cp', f'{ANDROID_JAR};{XPOSED_JAR}',
    '-d', classes_dir,
    os.path.join(proj, 'src', 'io', 'fix', 'starrifix', 'StarriFixHook.java')
])

# 4. D8 -> classes.dex
class_files = []
for root, _, files in os.walk(classes_dir):
    for f in files:
        if f.endswith('.class'):
            class_files.append(os.path.join(root, f))
run([
    'java', '-cp', BUILDER_JAR,
    'com.android.tools.r8.D8',
    '--min-api', '30',
    '--lib', ANDROID_JAR,
    '--classpath', XPOSED_JAR,
    '--output', dex_dir,
] + class_files)

# 5. Repack APK with 4-byte alignment for STORED entries (resources.arsc & classes.dex)
def write_aligned_zip(out_path, entries):
    # entries: list of (filename, bytes_data, compress_type, align)
    with zipfile.ZipFile(out_path, 'w') as zout:
        for fname, data, ctype, align in entries:
            zi = zipfile.ZipInfo(fname)
            zi.compress_type = ctype
            zi.date_time = (2026, 12, 20, 16, 0, 0)
            if ctype == zipfile.ZIP_STORED and align > 1:
                cur_pos = zout.fp.tell()
                # local file header is 30 + len(fname) + len(extra)
                header_len = 30 + len(fname.encode('utf-8'))
                pad = (align - ((cur_pos + header_len) % align)) % align
                if pad:
                    zi.extra = b'\x00' * pad
            zout.writestr(zi, data, compress_type=ctype)

entries = []
with zipfile.ZipFile(base_apk, 'r') as zin:
    for item in zin.infolist():
        data = zin.read(item.filename)
        if item.filename == 'resources.arsc':
            entries.append((item.filename, data, zipfile.ZIP_STORED, 4))
        else:
            entries.append((item.filename, data, zipfile.ZIP_DEFLATED, 1))
dex_bytes = open(os.path.join(dex_dir, 'classes.dex'), 'rb').read()
entries.append(('classes.dex', dex_bytes, zipfile.ZIP_STORED, 4))

unsigned_apk = os.path.join(build, 'unsigned.apk')
write_aligned_zip(unsigned_apk, entries)

# Verify 4-byte alignment of resources.arsc and classes.dex
with zipfile.ZipFile(unsigned_apk, 'r') as zchk:
    with open(unsigned_apk, 'rb') as fchk:
        for info in zchk.infolist():
            if info.compress_type == zipfile.ZIP_STORED:
                fchk.seek(info.header_offset + 26)
                fn_len, ex_len = struct.unpack('<HH', fchk.read(4))
                data_off = info.header_offset + 30 + fn_len + ex_len
                print(f'ALIGN CHECK: {info.filename:20s} data_off={data_off} mod4={data_off % 4}')
                assert data_off % 4 == 0, f'{info.filename} not 4-byte aligned!'

# 6. Create keystore if needed
ks = os.path.join(build, 'starrifix.p12')
if not os.path.exists(ks):
    run([
        'keytool', '-genkeypair', '-v',
        '-keystore', ks, '-storetype', 'PKCS12',
        '-alias', 'starrifix',
        '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
        '-storepass', 'starrifix123', '-keypass', 'starrifix123',
        '-dname', 'CN=StarriFix, O=Local, C=CN'
    ])

# 7. Compile & run SignApk (v1 + v2 + v3)
run(['javac', '--release', '11', '-cp', APKSIG_JAR, '-d', tools_out, os.path.join(proj, 'tools', 'SignApk.java')])
dist_dir = os.path.join(proj, 'dist')
os.makedirs(dist_dir, exist_ok=True)
final_apk = os.path.join(dist_dir, 'StarriFix-LSPosed-v1.0.apk')
run(['java', '-cp', f'{tools_out};{APKSIG_JAR}', 'SignApk', unsigned_apk, final_apk, ks, 'starrifix123', 'starrifix'])

# 8. Dump badging & xmltree to verify manifest
run([AAPT2, 'dump', 'badging', final_apk])
run([AAPT2, 'dump', 'xmltree', final_apk, '--file', 'AndroidManifest.xml'])

# Copy to Downloads for user convenience
dl_apk = r'C:\Users\SkyChen\Downloads\StarriFix-LSPosed-v1.0.apk'
shutil.copy2(final_apk, dl_apk)
print('\nSUCCESS! Built and verified:', final_apk)
print('Copied to:', dl_apk)
