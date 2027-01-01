# Port requests

Each request here is one phone's facts, sent from the app's **Request a port for this phone** as a pull request by an app
before 0.2.0. Apps from 0.2.0 to 0.2.3 sent it as an issue with the same block in it. Later apps have no such request: the
block comes with the answers of "How did it go?" after the rooted mode was tried on the phone; the **Port request issue** workflow writes those out on its run's
page. What follows is about the files here. The app
reads none of these files; a port is `ports/device/<maker>/<device>/port.toml` (../README.md).

```
requests/<maker>/<device>/<model>[-update]-<id>.md     the request; <id>: the first 8 hex digits of the SHA-256 of its block
requests/<maker>/<device>/<same name>.summary.md       written after the merge: the request, readable
requests/<maker>/<device>/<same name>.draft.toml       written after the merge: a draft port file. Not a port
```

## What a request file is

A title, one line that names the phone, and every fact in one packed block on one line:

````
# Rooted mode port request: SM-S938B

SM-S938B (pa3q), QTI SM8750, Android 17 (SDK 37). Floors: pass.

```
asoft-port-1:pVhrj9u2Ev2uXyFsvrSA9bL80AYQcPPYotvedLfdpM2tsRBokpJZ...
```
````

It is short because all of it rides in the link that opens GitHub. The block is the facts as text (sections `request`,
`phone`, `host`, `root`, `cpu`, `thermal`, `input`, `display`, `gpu`, `hal`, `init`, `nodes`, `radio`, `wifi`), deflated and
written in base64url. What is read, and what never is, is in the app's question before root is asked for
(`PortRequest.askText`); the commands are `PortProbe.COMMANDS`, and `PortFilter` drops any line that names a serial, an
IMEI, a MAC and the like before the user sees the facts. An update of a port says `port update` in its title, has the
reason at the end of its line, and `-update` in its name.

When a phone's facts are more than a link can carry (rare: a Galaxy S25 Ultra's take about half of the room), the app
saves the whole request to the phone's Downloads under the file's name. The pull request's file then carries the facts
shortened, under a note that names the saved file, and the user adds that file to the pull request's description (GitHub's
upload page needs push access, so a pull request cannot put it into this folder itself). The `<id>` in the name is the
whole block's.

## For whoever sends one

In 0.2.0 and newer: read the page, tap **Open it on GitHub**, and tap **Create** under the issue. The app sends nothing
itself: the issue is yours, from your account. A pull request from an older app is as welcome as before.

## What happens to it

On the pull request, **Port request check** runs (`.github/workflows/port-request-check.yml`,
`tools/port-request/ci.py check-pr`). It can only read. It checks that the pull request adds one request file and nothing
else (but the port file for the same phone, which a maintainer may push onto it), that the file is small plain text, that
its block unpacks into facts the app could have written, that the folders and the name are that phone's, and that the
`<id>` is the block's hash; then it writes the request out readably on the run's page: the rows the user saw, the floors,
the thermal zones, input devices, HAL interfaces, init services and files a port is written from. It does not comment and
does not judge the facts themselves: they are what a stranger's phone said.

After the merge, **Port request summary** runs on `main` (`port-request-merged.yml`, `ci.py after-merge`) and commits the
`.summary.md` and the `.draft.toml` next to the request. The draft has `[port]`, `[match]`, `[panel]` and an all-`untested`
`[status]` filled in, and everything else the facts suggest as comments. It stays here: nothing reads this folder, and a
phone gets the rooted mode only from a `port.toml` under `ports/device/` that someone wrote, ran on the phone and had
reviewed.

Both workflows are in effect once they are on `main`.

## For the maintainer

1. Read the check's page on the pull request. By hand, the same:
   `python tools/port-request/decode.py --check FILE --path ports/requests/<maker>/<device>/<name>.md`,
   `python tools/port-request/decode.py --summary FILE`, and `python tools/port-request/decode.py FILE` for the facts and
   the draft (FILE may also be an issue's text).
2. A request can be merged as it is: its file is only data, and the facts stay with the project.
3. To make the port, write `ports/device/<maker>/<device>/port.toml` from the draft and from what was seen on the phone,
   everything nobody ran in `[status]` left `untested`. It can be pushed onto the request's pull request (one from a fork
   allows it while "Allow edits by maintainers" is ticked, which it is unless its author unticked it) or be a pull request
   of its own.
4. Review the port as any other before merging: a port with a `[match]` makes the rooted mode offered on that phone.
