---
name: release
description: Publish a GitHub release of CalenCue. The version is the previous one with its patch number raised, unless the user names a version or asks for a minor or major release. The release is titled with its tag and lists every commit since the previous release, each linked.
argument-hint: "[patch | minor | major | <version such as 1.2.3>]"
disable-model-invocation: true
---

# Release

Publishing a release starts `.github/workflows/release.yaml`, which builds the installers, attaches them to the
release and publishes the web app. This skill only creates the release.

The work is done by `release.sh` beside this file. It needs the GitHub CLI, `gh`, signed in to the repository.

## Steps

1. Work out the argument for the script from what the user asked:
   - nothing said about the version: `patch`
   - "minor" or "major": that word
   - a version such as `1.2.3` (a leading `v` is dropped): that version
2. Show the plan. This changes nothing:

   ```shell
   .claude/skills/release/release.sh <argument>
   ```

   It prints the version, the commit that will be released and the release notes, or says why it cannot go on.
3. If the script stops with a problem, tell the user what it said and stop. Do not work around it:
   - never push commits, move tags or delete a release unless the user asks for that in so many words;
   - "commits that are not pushed" means the user has to push first, or tell you to.
4. If the plan is what the user asked for, publish it:

   ```shell
   .claude/skills/release/release.sh <argument> --publish
   ```

   Ask first only if something in the plan is surprising: no commits since the previous release, a version lower
   than one that exists, or notes that look wrong.
5. Tell the user the version, the address of the release that the script printed, and that the release workflow
   is now building the files. Do not wait for the workflow unless asked.

## What the script guarantees

- The tag and the title are the bare version, such as `0.0.2`. Existing tags with a leading `v` are understood.
- The release is made from `origin/main`, after fetching, and only if the local `main` has nothing that is not
  pushed.
- The body is one line per commit since the previous release, oldest first, each starting with a link to the
  commit. The first release lists every commit.
- A version that already has a tag is refused.
