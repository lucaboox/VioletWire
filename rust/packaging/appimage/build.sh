#!/usr/bin/env bash
# Builds the VioletWire AppImage and its update manifest:
#   rust/target/appimage/VioletWire-x86_64.AppImage
#   rust/target/appimage/violetwire-linux.json
#
# Needs what building VioletWire needs (see the PKGBUILD's makedepends and
# the README), plus curl and sha256sum. Streamlink's own AppImage, which
# carries its Python and an FFmpeg, is unpacked into this one, so nothing
# has to be installed first.
#
# The file has no version in its name, so an AppImage that updates itself
# in place, and a launcher that points at it, keep one name.
set -euo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
rust=$(cd "$here/../.." && pwd)
target=${CARGO_TARGET_DIR:-$rust/target}
out=$target/appimage
appdir=$out/VioletWire.AppDir
tools=$target/appimage-tools

# appimagetool packs the folder; the runtime is the small program at the
# front of the file that mounts it. Both are pinned by hash.
appimagetool_url=https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage
appimagetool_sha256=ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0
runtime_url=https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64
runtime_sha256=2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d
# Streamlink with FFmpeg, as the Streamlink project publishes it.
streamlink_version=8.6.3-1
streamlink_url=https://github.com/streamlink/streamlink-appimage/releases/download/$streamlink_version/streamlink+ffmpeg-$streamlink_version-cp315-cp315-manylinux_2_28_x86_64.AppImage
streamlink_sha256=840cfdcc1f87323ef110b8a47fa551e605a3ffc857e1fa9bc01db1dbabeffe16

version=$(sed -n 's/^version = "\(.*\)"$/\1/p' "$rust/app/Cargo.toml" | head -n 1)
if [[ ! $version =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$ ]]; then
  echo "Unexpected version '$version'." >&2
  exit 1
fi
echo "VioletWire $version"

# Downloads $1 to $2 unless a copy with the hash $3 is already there.
fetch() {
  if [[ ! -f $2 ]] || ! echo "$3  $2" | sha256sum --check --status; then
    curl --fail --location --silent --show-error --output "$2" "$1"
    echo "$3  $2" | sha256sum --check --status || {
      echo "$1 did not match its pinned SHA-256." >&2
      rm -f "$2"
      exit 1
    }
  fi
}

# The libraries packed beside the program are found through an rpath, not
# LD_LIBRARY_PATH: that would also reach Streamlink, FFmpeg and the browser
# VioletWire starts, and hand them libraries built for another system.
cd "$rust"
cargo rustc --release --locked -p violetwire --bin violetwire -- \
  -C 'link-arg=-Wl,-rpath,$ORIGIN/../lib' \
  -C link-arg=-Wl,--disable-new-dtags
binary=$target/release/violetwire

rm -rf "$out"
mkdir -p "$appdir/usr/bin" "$appdir/usr/lib" "$appdir/usr/share/applications" \
  "$appdir/usr/share/icons/hicolor/256x256/apps" "$appdir/usr/share/licenses/violetwire" "$tools"
install -m755 "$binary" "$appdir/usr/bin/violetwire"

# Only the keyboard libraries a Wayland-only desktop may lack are packed.
# The rest (glibc, ALSA, X11, D-Bus, OpenSSL 3, and the Vulkan and Wayland
# libraries loaded at run time) must match the system and come from it.
ldd "$binary" | awk '$3 ~ /^\// { print $1, $3 }' | while read -r name path; do
  case $name in
    libxkbcommon.so.* | libxkbcommon-x11.so.* | libxcb-xkb.so.*)
      install -m644 "$(readlink -f "$path")" "$appdir/usr/lib/$name"
      echo "packed $name"
      ;;
  esac
done

install -m644 "$here/../arch/violetwire.desktop" "$appdir/usr/share/applications/violetwire.desktop"
echo "X-AppImage-Version=$version" >>"$appdir/usr/share/applications/violetwire.desktop"
cp "$appdir/usr/share/applications/violetwire.desktop" "$appdir/violetwire.desktop"
install -m644 "$rust/app/assets/violetwire-256.png" "$appdir/usr/share/icons/hicolor/256x256/apps/violetwire.png"
cp "$rust/app/assets/violetwire-256.png" "$appdir/violetwire.png"
ln -s violetwire.png "$appdir/.DirIcon"
install -m644 "$rust/../THIRD_PARTY_NOTICES.md" "$rust/app/assets/fonts/Inter-LICENSE.txt" \
  "$appdir/usr/share/licenses/violetwire/"
cat >"$appdir/AppRun" <<'APPRUN'
#!/bin/sh
here=$(dirname "$(readlink -f "$0")")
exec "$here/usr/bin/violetwire" "$@"
APPRUN
chmod 755 "$appdir/AppRun"

# Streamlink's AppImage unpacks itself (into squashfs-root, where it is
# run). VioletWire runs its Python directly, as `python -m streamlink_cli`
# and with scripts of its own, so `python` here sets up what Streamlink's
# AppRun would: where its packages and its certificates are.
fetch "$streamlink_url" "$tools/streamlink.AppImage" "$streamlink_sha256"
chmod 755 "$tools/streamlink.AppImage"
rm -rf "$tools/squashfs-root"
(cd "$tools" && ./streamlink.AppImage --appimage-extract >/dev/null)
packed=$appdir/usr/lib/streamlink
mv "$tools/squashfs-root" "$packed"
rm -f "$packed/AppRun" "$packed/.DirIcon" "$packed"/*.desktop "$packed"/*.svg
[[ -x $packed/usr/bin/python && -x $packed/usr/bin/ffmpeg ]] || {
  echo "Streamlink's AppImage is not laid out as expected." >&2
  exit 1
}
cat >"$packed/python" <<'PYTHON'
#!/bin/sh
here=$(dirname "$(readlink -f "$0")")
python=$(readlink -f "$here/usr/bin/python")
PYTHONPATH=$(dirname "$python")/../lib/$(basename "$python")/site-packages
SSL_CERT_FILE=${SSL_CERT_FILE:-$PYTHONPATH/certifi/cacert.pem}
export PYTHONPATH SSL_CERT_FILE
exec "$python" "$@"
PYTHON
chmod 755 "$packed/python"
# A check that the packed Streamlink starts and has its Kick plugin.
"$packed/python" -c 'import streamlink, streamlink.plugins.kick; print("packed Streamlink", streamlink.__version__)'
"$packed/usr/bin/ffmpeg" -hide_banner -version | head -n 1
cat >"$appdir/usr/share/licenses/violetwire/PACKED-PROGRAMS.txt" <<NOTICE
usr/lib/streamlink is the Streamlink project's "streamlink+ffmpeg" AppImage
$streamlink_version, unpacked: Streamlink (BSD 2-Clause), Python and the
packages it uses, each with its licence in its .dist-info folder, and FFmpeg
(GPL version 3 or later), built from https://github.com/streamlink/FFmpeg-Builds.
Source: https://github.com/streamlink/streamlink-appimage
NOTICE

fetch "$appimagetool_url" "$tools/appimagetool" "$appimagetool_sha256"
fetch "$runtime_url" "$tools/runtime-x86_64" "$runtime_sha256"
chmod 755 "$tools/appimagetool"

# appimagetool is an AppImage itself; unpacking it to run needs no FUSE,
# which build machines and containers often lack.
image=$out/VioletWire-x86_64.AppImage
ARCH=x86_64 VERSION=$version "$tools/appimagetool" --appimage-extract-and-run \
  --no-appstream --runtime-file "$tools/runtime-x86_64" "$appdir" "$image"
chmod 755 "$image"

sha256=$(sha256sum "$image" | cut -d ' ' -f 1)
printf '{\n  "version": "%s",\n  "file": "VioletWire-x86_64.AppImage",\n  "sha256": "%s"\n}\n' \
  "$version" "$sha256" >"$out/violetwire-linux.json"
echo "Built $image"
echo "SHA-256 $sha256"
