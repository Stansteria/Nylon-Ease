#!/usr/bin/env bash
# One-click debug APK build without Gradle (Java network is proxied here).
# Pipeline: extract AARs from libs/ -> aapt2 compile/link (app + library
# resources, R classes for library packages) -> javac -> d8 (multidex)
# -> add assets + native libs -> zipalign -> apksigner (debug key).
set -euo pipefail
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/android-toolchain/jdk-17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/workspace/android-toolchain/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
BT="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
export PATH="$JAVA_HOME/bin:$BT:$ANDROID_HOME/platform-tools:$PATH"

# Defaults are the formal 1.22 release; override for local betas, e.g.
#   OUT=nylon-ease-1.22-beta-debug.apk VERSION_CODE=66 \
#   VERSION_NAME='1.22(beta)' ./build.sh
OUT="${OUT:-nylon-ease-1.22-debug.apk}"
VERSION_CODE="${VERSION_CODE:-65}"
VERSION_NAME="${VERSION_NAME:-1.22}"
rm -rf build
mkdir -p build/gen build/classes build/dex build/aar build/res-compiled

# --- extract AARs, collect library packages / jars / assets / jni ---
python3 - <<'PY'
import glob, os, re, zipfile
packages = []
for aar in sorted(glob.glob('libs/*.aar')):
    name = os.path.splitext(os.path.basename(aar))[0]
    dest = os.path.join('build/aar', name)
    os.makedirs(dest, exist_ok=True)
    with zipfile.ZipFile(aar) as z:
        z.extractall(dest)
        if 'AndroidManifest.xml' in z.namelist():
            man = z.read('AndroidManifest.xml').decode('utf-8', 'ignore')
            m = re.search(r'package="([^"]+)"', man)
            if m:
                packages.append(m.group(1))
open('build/extra-packages.txt', 'w').write(':'.join(sorted(set(packages))))
print('library packages:', len(set(packages)))
PY

# --- compile resources (app + libraries that ship res/) ---
RES_ZIPS=()
aapt2 compile --dir res -o build/res-compiled/app.zip
RES_ZIPS+=(build/res-compiled/app.zip)
for d in build/aar/*/; do
  if [ -d "$d/res" ]; then
    name="$(basename "$d")"
    aapt2 compile --dir "$d/res" -o "build/res-compiled/$name.zip"
    RES_ZIPS+=("build/res-compiled/$name.zip")
  fi
done

EXTRA_PACKAGES="$(cat build/extra-packages.txt)"
aapt2 link -o build/unsigned.apk \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java build/gen \
  --extra-packages "$EXTRA_PACKAGES" \
  --min-sdk-version 34 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  "${RES_ZIPS[@]}"

# --- compile app sources against library classes ---
CP=""
for j in build/aar/*/classes.jar libs/*.jar; do
  [ -f "$j" ] && CP="$CP:$j"
done
# shellcheck disable=SC2046
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -cp "${CP#:}" \
  -d build/classes \
  $(find src build/gen -name '*.java')

# --- dex everything (app classes + library jars, multidex) ---
DEX_INPUTS=()
while IFS= read -r f; do DEX_INPUTS+=("$f"); done < <(find build/classes -name '*.class')
for j in build/aar/*/classes.jar libs/*.jar; do
  [ -f "$j" ] && DEX_INPUTS+=("$j")
done
d8 --lib "$ANDROID_JAR" --min-api 34 --output build/dex "${DEX_INPUTS[@]}"

# --- assemble APK: dex + ML Kit model assets + native libs (arm only) ---
cp build/unsigned.apk build/with-dex.apk
(cd build/dex && zip -q ../with-dex.apk classes*.dex)

STAGE=build/stage
mkdir -p "$STAGE"
if [ -d assets ]; then
  mkdir -p "$STAGE/assets"
  cp -r assets/. "$STAGE/assets/"
fi
for d in build/aar/*/; do
  if [ -d "$d/assets" ]; then
    mkdir -p "$STAGE/assets"
    cp -r "$d/assets/." "$STAGE/assets/"
  fi
  for abi in arm64-v8a armeabi-v7a; do
    if [ -d "$d/jni/$abi" ]; then
      mkdir -p "$STAGE/lib/$abi"
      cp "$d/jni/$abi/"*.so "$STAGE/lib/$abi/" 2>/dev/null || true
    fi
  done
done
if [ -d "$STAGE/assets" ] || [ -d "$STAGE/lib" ]; then
  (cd "$STAGE" && zip -qr ../with-dex.apk assets lib 2>/dev/null || zip -qr ../with-dex.apk assets)
fi

zipalign -f -p 4 build/with-dex.apk build/aligned.apk

if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi

apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out "$OUT" build/aligned.apk

echo "=== apksigner verify ==="
apksigner verify --verbose "$OUT"
echo "=== aapt2 dump badging ==="
# No pipe to head: SIGPIPE made successful builds exit 141.
aapt2 dump badging "$OUT" > build/badging.txt
sed -n '1,20p' build/badging.txt
ls -lh "$OUT"
