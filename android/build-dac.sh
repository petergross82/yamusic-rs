#!/bin/bash
# Собирает статическую libampdac и libusb для arm64 Android.
# Каталог результата — первый аргумент. Повторный запуск не качает libusb заново.
set -euo pipefail
OUT="${1:?каталог сборки}"
SRC="${AMPDAC_SRC:-/home/peter/libampdac_18.10}"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-${ANDROID_NDK:-}}}"
if [ -z "$NDK" ] && [ -n "${ANDROID_HOME:-}" ]; then
  NDK="$ANDROID_HOME/ndk/30.0.16248370"
fi
if [ ! -d "$NDK" ]; then
  echo "Нет NDK: задайте ANDROID_NDK_HOME или ANDROID_HOME" >&2
  exit 1
fi
if [ ! -f "$SRC/src/ampdac.cpp" ]; then
  echo "Нет libampdac в $SRC" >&2
  exit 1
fi

PREBUILT="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
CC="$PREBUILT/bin/aarch64-linux-android26-clang"
CXX="$PREBUILT/bin/aarch64-linux-android26-clang++"
AR="$PREBUILT/bin/llvm-ar"
RANLIB="$PREBUILT/bin/llvm-ranlib"
mkdir -p "$OUT"

USB_SRC="$OUT/libusb-1.0.27"
USB_PREFIX="$OUT/libusb"
if [ ! -f "$USB_PREFIX/lib/libusb-1.0.a" ]; then
  if [ ! -f "$USB_SRC/configure" ]; then
    mkdir -p "$OUT/src"
    TAR="$OUT/src/libusb-1.0.27.tar.bz2"
    if [ ! -f "$TAR" ]; then
      curl -fsSL -o "$TAR" https://github.com/libusb/libusb/releases/download/v1.0.27/libusb-1.0.27.tar.bz2
    fi
    tar -xjf "$TAR" -C "$OUT"
  fi
  (
    cd "$USB_SRC"
    ./configure --host=aarch64-linux-android --prefix="$USB_PREFIX" \
      --enable-static --disable-shared --disable-udev \
      CC="$CC" AR="$AR" RANLIB="$RANLIB" \
      CFLAGS="-fPIC -O2"
    make -j"$(nproc)"
    make install
  )
fi

WRAP="$OUT/wrap"
mkdir -p "$WRAP/libusb"
cat > "$WRAP/libusb/libusb.h" <<'EOF'
#pragma once
#include <libusb-1.0/libusb.h>
EOF

CXXFLAGS="-std=c++17 -fPIC -O2 -Wall -Wextra -Werror=return-type -Wno-unused-parameter -D_GNU_SOURCE"
INCLUDES="-I$SRC/include -I$SRC/native -I$SRC/compat -I$WRAP -I$USB_PREFIX/include"
SRCS="
  src/ampdac.cpp
  src/ampdac_kernel.cpp
  native/usb_session_transport.cpp
  native/usb_teardown.cpp
  native/uac2_descriptor_parser.cpp
  native/uac2_dsd_detector.cpp
  native/uac2_clock_control.cpp
  native/uac2_feature_volume.cpp
  native/usb_device_controller.cpp
  native/usb_iso_transfer_pool.cpp
  native/spsc_ring_buffer.cpp
  native/pcm_wire_formatter.cpp
  native/usb_playback_state.cpp
  native/usb_producer_coordinator.cpp
  native/dop_formatter.cpp
  native/native_dsd_formatter.cpp
  native/dsd_playback_manager.cpp
  native/libusb_event_thread.cpp
  native/decoder_to_ring_bridge.cpp
"
OBJS=()
for src in $SRCS; do
  obj="$OUT/obj/$(basename "${src%.cpp}").o"
  mkdir -p "$(dirname "$obj")"
  if [ ! -f "$obj" ] || [ "$SRC/$src" -nt "$obj" ]; then
    echo "cxx $src"
    "$CXX" $CXXFLAGS $INCLUDES -c "$SRC/$src" -o "$obj"
  fi
  OBJS+=("$obj")
done
"$AR" rcs "$OUT/libampdac.a" "${OBJS[@]}"
cp -f "$USB_PREFIX/lib/libusb-1.0.a" "$OUT/libusb-1.0.a"
echo "dac libs in $OUT"
