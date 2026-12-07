#!/bin/sh
# AI Sticker Search: describes the stickers in this folder with a model on this Mac.
# Double-click to start. The first time, macOS may warn it's from an unidentified developer:
# right-click this file, choose Open, then Open again.
# The first time, it offers to download what it needs (Python if missing, Ollama and the model)
# into the "AI model" folder here. Nothing is installed anywhere else.
cd "$(dirname "$0")" || exit 1

works() { "$1" -c 'import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)' >/dev/null 2>&1; }

if [ -x "AI model/python/bin/python3" ]; then exec "AI model/python/bin/python3" describe.py "$@"; fi
for p in python3 python; do
    found=$(command -v "$p" 2>/dev/null) || continue
    # macOS: /usr/bin/python3 is only a stub until Apple's developer tools are installed (it pops up their installer).
    if [ "$(uname -s)" = Darwin ] && [ "$found" = /usr/bin/python3 ] && ! xcode-select -p >/dev/null 2>&1; then continue; fi
    if works "$found"; then exec "$found" describe.py "$@"; fi
done

# No Python: offer a private copy in this folder (python-build-standalone, checked against a pinned checksum).
REL="https://github.com/astral-sh/python-build-standalone/releases/download/20261201"
case "$(uname -s)-$(uname -m)" in
    Darwin-arm64) T=aarch64-apple-darwin; H=2b0c3a141c5af9ea19383ecfc42fd52158e9ef74cfdaf5a18050534436bf27b1; MB=26 ;;
    Darwin-x86_64) T=x86_64-apple-darwin; H=2ed9f2af4634f6bf424ef4b0f931a8df5fca11c5f2bf102f1663b7c10dc5b423; MB=25 ;;
    Linux-x86_64) T=x86_64-unknown-linux-gnu; H=74476ed07c13f985dec8d55715c71154c1b2e88c9bcd0ef3c3ed39e8e14fef0c; MB=77 ;;
    Linux-aarch64 | Linux-arm64) T=aarch64-unknown-linux-gnu; H=2607b2f0e8ba0147d54cd84ae1f046d5acaadf3f0450322fac9e03b35e87d283; MB=59 ;;
    *) T= ;;
esac
manual() {
    echo "To set it up yourself, install Python 3 (https://www.python.org/downloads/, or your package manager),"
    echo "then start this again."
    printf "Press Enter to close. "
    read -r _
    exit 1
}
if [ -z "$T" ]; then echo "Python 3 isn't installed."; manual; fi
echo "Python 3 isn't on this computer. This needs it to run, once, from this folder."
echo "It can download a private copy of Python (about $MB MB) into:"
echo "  $(pwd)/AI model/python"
echo "Nothing is installed anywhere else; deleting the folder removes it."
printf "Download it now? [Y/n] "
read -r answer
case "$answer" in [Nn]*) echo "Nothing was downloaded."; manual ;; esac

mkdir -p "AI model" || manual
echo "Downloading Python..."
if ! curl -fL --progress-bar -o "AI model/python.tar.gz" "$REL/cpython-3.13.18%2B20261201-$T-install_only.tar.gz"; then
    rm -f "AI model/python.tar.gz"; echo "Python couldn't be downloaded. Check the internet connection."; manual
fi
if command -v shasum >/dev/null 2>&1; then
    SUM=$(shasum -a 256 "AI model/python.tar.gz" | cut -d' ' -f1)
else
    SUM=$(sha256sum "AI model/python.tar.gz" | cut -d' ' -f1)
fi
if [ "$SUM" != "$H" ]; then
    rm -f "AI model/python.tar.gz"; echo "The Python download is damaged (its checksum doesn't match)."; manual
fi
# The archive unpacks into "AI model/python".
if ! tar -xzf "AI model/python.tar.gz" -C "AI model"; then
    rm -f "AI model/python.tar.gz"; echo "Python couldn't be unpacked."; manual
fi
rm -f "AI model/python.tar.gz"
echo "Python is ready."
exec "AI model/python/bin/python3" describe.py "$@"
