#!/usr/bin/env bash
set -euo pipefail
apk=$1
out=$2
shift 2
tools="$ANDROID_HOME/build-tools/35.0.0"
test -s "$apk"
unzip -tq "$apk"
"$tools/apksigner" verify --verbose --print-certs "$apk"
"$tools/zipalign" -c -P 16 -v 4 "$apk"
badging=$("$tools/aapt" dump badging "$apk")
printf '%s\n' "$badging"
grep -F "package: name='com.hdrdualcontroller.app.v48test'" <<< "$badging"
grep -F "versionCode='677'" <<< "$badging"
grep -F "versionName='59-Beta49.26'" <<< "$badging"
grep -F "application-label:'First Sin'" <<< "$badging"
grep -E "application-icon(-[0-9]+)?:'[^']*first_sin_art[^']*'" <<< "$badging"
manifest=$("$tools/aapt" dump xmltree "$apk" AndroidManifest.xml)
grep -F 'android.intent.category.LEANBACK_LAUNCHER' <<< "$manifest"
if grep -E 'android:testOnly.*(0xffffffff|true)' <<< "$manifest"; then
  echo "::error::APK is marked testOnly and cannot be installed normally"
  exit 1
fi
expected=$(printf '%s' "$EXPECTED_CERT" | tr -d '[:space:]:' | tr '[:upper:]' '[:lower:]')
# Pin the certificate observed in both successful v56 and v57.1 builds,
# independently of any accidentally changed repository variable.
test "$expected" = c698981ddf3ab5dad3269aaf02ecb81877cc21a7f1a2a05a2d8e5e3df2177a35
certs=$("$tools/apksigner" verify --print-certs "$apk")
grep -Fi "certificate SHA-256 digest: $expected" <<< "$certs"
python3 - "$apk" "$@" <<'PY'
import struct, subprocess, sys, tempfile, zipfile
from pathlib import Path
apk, *expected = sys.argv[1:]
with zipfile.ZipFile(apk) as z, open(apk, 'rb') as raw:
    names = z.namelist()
    assert len(names) == len(set(names)), 'Duplicate APK entry'
    assert 'AndroidManifest.xml' in names and 'classes.dex' in names
    libs = [i for i in z.infolist() if i.filename.startswith('lib/') and i.filename.endswith('.so')]
    assert {i.filename.split('/')[1] for i in libs} == set(expected), 'Unexpected ABI set'
    for abi in expected:
        for name in ('libchiaki-jni.so', 'libc++_shared.so', 'liboboe.so', 'libandroidx.graphics.path.so'):
            assert f'lib/{abi}/{name}' in names, f'Missing {abi}/{name}'
    for i in libs:
        raw.seek(i.header_offset + 26)
        n, extra = struct.unpack('<HH', raw.read(4))
        offset = i.header_offset + 30 + n + extra
        assert i.compress_type == zipfile.ZIP_STORED and offset % 16384 == 0, f'Unaligned/compressed {i.filename}'
        data = z.read(i)
        assert data[:4] == b'\x7fELF' and data[5] == 1, f'Invalid ELF {i.filename}'
        arm64 = i.filename.startswith('lib/arm64-v8a/')
        assert data[4] == (2 if arm64 else 1)
        assert struct.unpack_from('<H', data, 18)[0] == (183 if arm64 else 40)
        if arm64:
            phoff = struct.unpack_from('<Q', data, 32)[0]
            phentsize, phnum = struct.unpack_from('<HH', data, 54)
            for p in range(phnum):
                pos = phoff + p * phentsize
                if struct.unpack_from('<I', data, pos)[0] == 1:
                    off, addr = struct.unpack_from('<QQ', data, pos + 8)
                    align = struct.unpack_from('<Q', data, pos + 48)[0]
                    assert align >= 16384 and (addr - off) % 16384 == 0, f'ARM64 ELF alignment: {i.filename}'
        if i.filename.endswith('/libchiaki-jni.so'):
            # Both shipped ABIs must dynamically import real MediaCodec from
            # Android's Media NDK, not define the mock from host-only tests.
            with tempfile.TemporaryDirectory() as tmp:
                jni = Path(tmp) / 'libchiaki-jni.so'
                jni.write_bytes(data)
                dynamic = subprocess.check_output(['readelf', '-d', str(jni)], text=True)
                symbols = subprocess.check_output(['readelf', '--dyn-syms', '--wide', str(jni)], text=True)
                assert '[libmediandk.so]' in dynamic, f'Media NDK not linked: {i.filename}'
                for symbol in ('AMediaCodec_createDecoderByType', 'AMediaCodec_dequeueInputBuffer',
                               'AMediaCodec_queueInputBuffer', 'AMediaCodec_dequeueOutputBuffer'):
                    rows = [row.split() for row in symbols.splitlines()
                            if row.split() and row.split()[-1].split('@')[0] == symbol]
                    # GNU readelf can add a trailing version index to the name.
                    if not rows:
                        rows = [row.split() for row in symbols.splitlines()
                                if any(col.split('@')[0] == symbol for col in row.split())]
                    assert rows and all('UND' in row for row in rows), f'Missing real NDK import: {symbol} ({i.filename})'
                print(f'Validated real MediaCodec imports: {i.filename}')
        print(f'Validated {i.filename}')
PY
mkdir -p "$(dirname "$out")"
cp "$apk" "$out"
cmp "$apk" "$out"
(
  cd "$(dirname "$out")"
  sha256sum "$(basename "$out")" | tee SHA256SUMS.txt
  sha256sum -c SHA256SUMS.txt
)
stat -c 'APK size: %s bytes' "$out"



