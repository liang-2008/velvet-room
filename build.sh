#!/bin/bash
# 一键构建（需要 aapt2 / zipalign / apksigner / d8 / javac 17+）
#
# 环境变量：
#   AJ       android.jar 路径（默认 dl/p32/android-12/android.jar）
#   BT       build-tools 目录（默认 dl/bt/android-14）
#   KS       签名库（默认 shelf.jks，仓库里不带）
#   KSPASS   签名库口令（不给就产出未签名 APK）
set -e
cd "$(dirname "$0")"

AJ=${AJ:-$PWD/dl/p32/android-12/android.jar}
BT=${BT:-$PWD/dl/bt/android-14}
KS=${KS:-shelf.jks}
KSPASS=${KSPASS:-}

[ -f "$AJ" ] || { echo "缺 android.jar：把它放到 dl/p32/android-12/android.jar 或设 AJ=<路径>"; exit 1; }
command -v javac >/dev/null || { echo "缺 javac"; exit 1; }

rm -rf classes dexout && mkdir -p classes dexout
javac -encoding UTF-8 -source 8 -target 8 -nowarn -bootclasspath "$AJ" -d classes \
  $(find src gen -name '*.java')

# javac 17/21 会给内部类构造器写 MethodParameters，老版 d8 解析它会 NPE，
# 打 dex 之前先把这个属性删掉（详见 README「构建」一节）。
python3 strip_mpp.py classes

"$BT/d8" --lib "$AJ" --min-api 24 --output dexout \
  $(find classes -name '*.class')

rm -f base.apk unsigned.apk aligned.apk
"$BT/aapt2" link -o base.apk -I "$AJ" --manifest AndroidManifest.xml -A assets \
  --min-sdk-version 24 --target-sdk-version 34 compiled.zip
cp base.apk unsigned.apk && (cd dexout && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 unsigned.apk aligned.apk

if [ -f "$KS" ] && [ -n "$KSPASS" ]; then
  "$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
    --out Velvet.apk aligned.apk
  "$BT/apksigner" verify Velvet.apk
  echo "OK -> Velvet.apk（已签名）"
else
  cp aligned.apk Velvet.apk
  echo "OK -> Velvet.apk（未签名：没有 shelf.jks 或没给 KSPASS）"
fi
