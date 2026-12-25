set -eu
N="$L/android-ndk-r27d/toolchains/llvm/prebuilt/darwin-x86_64/bin"
cd "$D"
if ! test -f git.tar.xz; then
  curl -fLsS https://www.kernel.org/pub/software/scm/git/git-2.49.1.tar.xz -o git.tar.xz
fi
echo '310831de967f1c8c5e8ff55f92807dea89f83dc3d3d2a5d16c209bd01a31def1  git.tar.xz' | shasum -a 256 -c -
test -d git-2.49.1 || tar -xJf git.tar.xz
cd git-2.49.1
make -j4 git uname_S=Linux uname_M=aarch64 CC="$N/aarch64-linux-android28-clang" AR="$N/llvm-ar" \
  CFLAGS="-Os -fPIE -ffunction-sections -fdata-sections -Wno-error=implicit-function-declaration" \
  LDFLAGS="-pie -Wl,-z,max-page-size=16384,--gc-sections" \
  NEEDS_LIBRT= NO_PTHREADS=1 NO_CURL=1 NO_GETTEXT=1 NO_OPENSSL=1 NO_ICONV=1 NO_PERL=1 NO_TCLTK=1 NO_PYTHON=1 NO_REGEX=1 \
  NO_LIBGEN_H=1 NO_STRCHRNUL=1 NO_POSIX_GOODIES=1 NO_SYS_POLL_H=1 NO_MEMMEM=1 NO_INSTALL_HARDLINKS=1 \
  NO_PREAD=1 NO_MKDTEMP=1 NO_STRLCPY=1 NO_FNMATCH_CASEFOLD=1 NO_EXPAT=1 SHELL=/bin/sh
"$N/llvm-strip" git
