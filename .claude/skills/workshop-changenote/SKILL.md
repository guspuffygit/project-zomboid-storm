---
name: workshop-changenote
description: Write a Steam Workshop change note for a prod upload of Storm or a java-mod, and hand the user the upload command. Use when the user asks for a change note, a deployment note, or a prod Workshop/CDN publish command.
---

# Workshop change notes

## Rules

- Write the note to a file in the session scratchpad and pass it with `-Pchangenote="$(cat <file>)"`.
- Never inline the note in the command. Single quotes break on apostrophes, and multi-line text is fragile on the command line.
- Never put double quotes in the note. `writeWorkshopVdf` turns them into single quotes.
- Use Steam BBCode. Plain text and Markdown dashes render as one flat paragraph.
- Print the note in chat as well, so the user can review it before running the command.
- Never run the upload yourself. Hand the user the command to run with `!` (see `feedback_no_prod_publish_without_explicit_request` in memory).

## Scope

A note covers everything players get that they didn't get from the last prod Workshop upload. Storm releases that went out only through the CDN still count, because Workshop subscribers never saw a note for them.

1. Get the time of the last Workshop upload:
   ```sh
   curl -s -X POST https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/ \
     -d itemcount=1 -d 'publishedfileids[0]=<workshopIdProd>' \
     | python3 -c "import json,sys,datetime as d;print(d.datetime.fromtimestamp(json.load(sys.stdin)['response']['publishedfiledetails'][0]['time_updated'],d.UTC))"
   ```
   `workshopIdProd` is in `gradle.properties`.
2. Get the version the CDN serves: `curl -sI https://guspuffy.com/storm/core/<pzVersion>/storm.jar | grep -i x-amz-meta-version`.
3. Read `git log` since that upload time. Each `rev version to X` commit is one release.

## Format

- Storm release header: `[h2]Storm <version> for Project Zomboid <pzVersion>[/h2]`.
- Themed release header: `[b]Storm: <theme>[/b]`, e.g. `[b]Storm: animal disappearance fixes[/b]`.
- java-mod header: `[b]<Mod name>: <theme>[/b]`, or `[b]Update for Project Zomboid <pzVersion>[/b]` for a PZ bump.
- One short paragraph under the header when compatibility or opt-in matters, e.g. which PZ build it needs, the minimum Storm version, or that new options default off.
- Sections are `[b]Name[/b]` followed by `[list][*]...[/list]`. Pick the sections that fit:
  - Joining
  - Fixes
  - Always on / New sandbox options (Storm page, server only, ...)
  - Removed because <pzVersion> fixes them in vanilla
  - For mod authors (always last in a Storm release, and leads with `Maven coordinate: com.sentientsimulations:project-zomboid-storm:<pzVersion>_<stormVersion>`)
- An optional trailing line follows a list, e.g. `All five options take effect immediately, with no restart needed.`

## Writing

- Write for server admins and players. Say what changed in play, then why it matters.
- Use one or two plain sentences per bullet. `Before, ...` gives the old behaviour when the contrast helps.
- Keep class and patch names out of everything except For mod authors. Sandbox option names, log file names and commands are fine.
- Leave out internal-only changes such as refactors, tests, docs, and build tooling.
- When a release folds in CDN-only versions, say so in the intro paragraph.

## Templates

Storm release:
```
[h2]Storm 2.17.0 for Project Zomboid 42.23.0[/h2]

This build runs on 42.23.0 only. Servers still on 42.22.2 must stay on Storm 2.16.9.

[b]Joining[/b]
[list]
[*]A Lua checksum mismatch now stops the join at the checksum step and names the kind of file that differs. Before, the player loaded the whole world and was then kicked with an invalid checksum message.
[/list]

[b]Fixes[/b]
[list]
[*]Far exterior walls no longer flicker between full height and cut stubs while a mod draws the world.
[/list]

[b]For mod authors[/b]
[list]
[*]Maven coordinate: com.sentientsimulations:project-zomboid-storm:42.23.0_2.17.0
[/list]
```

java-mod with a rebuild only:
```
[b]Update for Project Zomboid 42.23.0[/b]

Built for 42.23.0 and Storm 2.17.0. It no longer runs on 42.22.2. No other changes.
```

## Commands

Storm, from this repo, uploads to the Workshop and deploys to the CDN in one Gradle run:
```sh
./gradlew clean spotlessApply installStorm publishToMavenLocal uploadWorkshop deployStormJar -Penv=prod -Pchangenote="$(cat <scratchpad>/storm-<version>-changenote.txt)"
```
- Gradle runs `deployStormJar` after `uploadWorkshop`, so a failed Workshop upload stops the run before the CDN deploy.
- The four `STORM_SIGN_*` variables and an `az login` must be live in the shell that runs it, or `signAgentlib` fails the build. Check the variables with `[ -n "$VAR" ]`, never by printing them.
- After the upload, look for `Signed .../build/signed/agentlib.dll as ... Sentient Simulations LLC` in the output.
- `installStorm` fails with Permission denied while a client or server has the jar mapped. Stop it first.

java-mods, from `../project-zomboid-java-mod`, with one note file and one command per mod:
```sh
./gradlew clean :<mod>:uploadWorkshop -Penv=prod -Pchangenote="$(cat <scratchpad>/java-mod-changenotes/<mod>.txt)"
```
Never add a shared or universal note mechanism to the java-mod build. The user uploads mods one at a time.

## Final step

Copy the upload command to the user's clipboard with `pbcopy`, a function in `~/.commands.sh` that `~/.zshrc` sources and that wraps `clip.exe`. Quote the command so `$(cat ...)` stays unexpanded:
```sh
printf '%s' './gradlew clean spotlessApply installStorm publishToMavenLocal uploadWorkshop deployStormJar -Penv=prod -Pchangenote="$(cat <file>)"' | pbcopy
```
Copy one command per call. For java-mods, copy the next mod's command after the user runs the previous one.
