set -eu
here=$(cd "$(dirname "$0")" && pwd)
d=$(mktemp -d)
mkdir "$d/home" "$d/work"
cp "$here/config.toml" "$d/home/"
cd "$d/work"
prefix="Title: "
if test "${SINGLE:-false}" = true;then prefix="";fi
printf '%sBlue\n' "$prefix" >note.txt
echo "$d"
env -i NO_PROXY=127.0.0.1,localhost no_proxy=127.0.0.1,localhost PATH=/usr/bin:/bin:/opt/homebrew/bin HOME="$d/home" CODEX_HOME="$d/home" codex exec --ephemeral --skip-git-repo-check --json "Change the title in note.txt from Blue to $1, preserving the rest of the file. Work in the current directory."
printf '%s%s\n' "$prefix" "$1" |cmp - note.txt && echo VERIFIED
