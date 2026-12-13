#!/bin/sh
# Usage: scripts/release.sh 0.2.0
#
# Sets mod_version, commits, tags v0.2.0 and pushes. GitHub Actions then builds the
# jar and publishes the release. Write the CHANGELOG.md section for the version first.
set -eu

version="${1:-}"
case "$version" in
	[0-9]*.[0-9]*.[0-9]*) ;;
	*) echo "Usage: $0 X.Y.Z" >&2; exit 1 ;;
esac

cd "$(dirname "$0")/.."

if ! grep -q "^## \[$version\]" CHANGELOG.md; then
	echo "CHANGELOG.md has no '## [$version]' section yet. Add one first." >&2
	exit 1
fi
if git rev-parse -q --verify "refs/tags/v$version" >/dev/null; then
	echo "Tag v$version already exists." >&2
	exit 1
fi

if [ -n "$(git status --porcelain -- . ':!CHANGELOG.md' ':!gradle.properties')" ]; then
	echo "There are uncommitted changes besides CHANGELOG.md. Commit or stash them, then run this again." >&2
	exit 1
fi

sed -i "s/^mod_version=.*/mod_version=$version/" gradle.properties
git add gradle.properties CHANGELOG.md
if ! git diff --cached --quiet; then
	git commit -m "Release v$version"
fi

git tag -a "v$version" -m "Basecamp $version"
git push origin HEAD "v$version"
echo "Pushed v$version. The release appears at https://github.com/Folgue02/basecamp/releases once the build finishes."
