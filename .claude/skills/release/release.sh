#!/usr/bin/env bash
# Plans or publishes a GitHub release. See SKILL.md beside this file.
#
#   release.sh [patch|minor|major|<version>] [--publish]
#
# Without --publish it prints the plan and changes nothing.
set -euo pipefail

bump="patch"
publish=false
for argument in "$@"; do
  case "$argument" in
    --publish) publish=true ;;
    *) bump="${argument#v}" ;;
  esac
done

fail() {
  echo "Cannot release: $1" >&2
  exit 1
}

version_pattern='^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$'

cd "$(git rev-parse --show-toplevel)"
git fetch --quiet --tags origin main || fail "origin could not be reached."

[ -z "$(git status --porcelain --untracked-files=no)" ] || fail "there are changes that are not committed."
[ "$(git rev-parse --abbrev-ref HEAD)" = "main" ] || fail "the current branch is not main."
target="$(git rev-parse origin/main)"
unpushed="$(git rev-list --count origin/main..main)"
[ "$unpushed" = "0" ] || fail "main has $unpushed commits that are not pushed."

# The address of the repository on GitHub, from either form of the remote's address.
remote="$(git remote get-url origin)"
repository="$(echo "$remote" | sed -E 's#^(git@github\.com:|https://github\.com/)##; s#\.git$##')"
[[ "$repository" =~ ^[^/]+/[^/]+$ ]] || fail "origin is not a GitHub repository."

# The highest version among the tags, with or without a leading v.
previous_tag=""
previous_version=""
while read -r tag; do
  [[ "${tag#v}" =~ $version_pattern ]] || continue
  previous_tag="$tag"
  previous_version="${tag#v}"
done < <(git tag --list | sed -E 's/^v?(.*)$/\1 &/' | sort -t. -k1,1n -k2,2n -k3,3n | awk '{print $2}')

case "$bump" in
  patch | minor | major)
    if [ -z "$previous_version" ]; then
      version="0.0.1"
    else
      IFS=. read -r major minor patch <<< "$previous_version"
      case "$bump" in
        patch) version="$major.$minor.$((patch + 1))" ;;
        minor) version="$major.$((minor + 1)).0" ;;
        major) version="$((major + 1)).0.0" ;;
      esac
    fi
    ;;
  *)
    version="$bump"
    [[ "$version" =~ $version_pattern ]] || fail "'$version' is not a version of three numbers, such as 1.2.3."
    ;;
esac

if git rev-parse --quiet --verify "refs/tags/$version" > /dev/null || git rev-parse --quiet --verify "refs/tags/v$version" > /dev/null; then
  fail "version $version already has a tag."
fi

range="$target"
[ -z "$previous_tag" ] || range="$previous_tag..$target"
notes="$(git log --reverse --no-merges --format="- [\`%h\`](https://github.com/$repository/commit/%H) %s" "$range")"
count="$(git rev-list --count --no-merges "$range")"

echo "Version:  $version"
echo "Previous: ${previous_tag:-none}"
echo "Commit:   $target"
echo "Commits:  $count"
echo
echo "$notes"

if [ "$publish" != true ]; then
  echo
  echo "Nothing was published. Run again with --publish to create the release."
  exit 0
fi

command -v gh > /dev/null || fail "the GitHub CLI (gh) is not installed."
[ "$count" != "0" ] || fail "there are no commits since $previous_tag."

notes_file="$(mktemp)"
trap 'rm -f "$notes_file"' EXIT
echo "$notes" > "$notes_file"
echo
gh release create "$version" --repo "$repository" --target "$target" --title "$version" --notes-file "$notes_file"
