# brodgar-io-client — Project Instructions

Customized Haven & Hearth ("Hafen") client, forked from `dolda2000/hafen-client`. Active work: a
World-of-Warcraft-style Lua (LuaJ) AddOn system in `src/io/brodgar/addon/`. `master` is the trunk,
and a feature is built on a branch of its own (see *Branches and releases*).

## The tree — the places there are, and no others

| Path | What it holds |
|---|---|
| `docs/addons/**` | **The contract.** What the API *is*, always current. The only model `/plan` and `/implement` need |
| `docs/client/**` | **The map of the upstream `haven` engine**: where each subsystem lives, what owns what, and the gotchas that cost time. Written only by the task that had to read that source anyway |
| `docs/changelog/**` | **What each version changed**, one page a version and an index, for players and addon authors. The next release's page grows with the commits (*The cycle*); `/changelog` writes one whole. Never read by `/plan` or `/implement`: it is history, not what is in force |
| `src/` | The `haven` engine (upstream) and `src/io/brodgar/**` (ours) |
| `addons/` | The task suite in flight, and nothing else. The maintainer's own addons live in the sibling repository `brodgar-io-client-addons` (`../brodgar-io-client-addons`, `build.xml`'s `addons.repo`); `etc/release-addons` names the ones a release ships |
| `bin/addons/` | What the running client actually scans, beside the jar. `ant bin` fills it from the sibling repository and from `addons/`; a suite is copied here to be run, and gitignored |
| `specs/ROADMAP.md` | The maintainer's own long-term queue. `/plan` reads it; **no command writes it** |
| `specs/NNN-<feature>/` | `spec.md` · `plan.md` (its *Discarded alternatives* are the decision record) · `tasks.md`, plus the archived suites. Written once, then frozen |
| `tools/` | The checkers that hold `docs/` to `src/`: every documented verb resolved against its own **receiver's** vocabulary, and every verb a refusal offers as a replacement. Run them when either side moves — they exit non-zero, and they state their own blind spots |
| `docs/README.md` · `docs/_config.yml` · `docs/_layouts/` · `docs/assets/` · `.github/workflows/pages.yml` | The site, `irongete.github.io/brodgar-io-client`: `docs/` as of the newest release, built by Jekyll. The front page (*How to play*, the downloads, the index), the theme and its light/dark switch, and the workflow — `/plan` and `/implement` never touch them; a page under `docs/` is written for the reader, never for Jekyll |
| `publish.ps1` · `etc/release-addons` · `.github/workflows/publish.yml` · `discord.yml` | The release: the script that builds, tags and publishes from `master` — the maintainer runs it, or CI does on a push to `master`; no command does — the list of addons a release ships, the workflow, and the one that announces each beta and release on Discord |
| `DOCUMENTATION.md` | How a page under `docs/` is written |

**If a fact is true of the API today, it lives in `docs/` and `src/` — nowhere else.** `ls specs/`
is the index, and a second copy of a live fact is the copy that goes stale. While a feature is in
flight its `spec.md` and `tasks.md` carry what its own later tasks need, and freeze with it.

`docs/client/` is the one exception, and it earns it: it maps **upstream `haven` only**, where the
sole other copy is 100k lines of unannotated Java. **Nothing about `io.brodgar` is ever written
there** — that is already said by `docs/addons/` and by your own code, and the third copy is the
one that claims a class deleted two features ago. It is a **map, not an authority**: when it
disagrees with `src/`, `src/` wins and the task that found the discrepancy fixes the page.

A `NNN-` folder is **frozen**: never swept, never re-read unless a plan names it as prior art. It
tells you what was rejected and why — never what is in force. It also cites paths and numbers from
the day it was written, so **take the reason, never the pointer**: never follow a path out of a
frozen folder. If the reason does not stand on its own words, it is not prior art.

## Branches and releases

- **`master` is the trunk, and it holds closed features only** — every task of every feature on it
  has been `/end`ed — so a beta can be cut from it on any day. Upstream lands there (`/merge`).
- **A feature is a branch**, `feature/<NNN>-<feature>`, cut from `master` by `/plan` as it writes
  the feature's folder. Its tasks' `/end` commits land on it, and the `/end` that closes its last
  task fast-forwards it into `master` and deletes it. A half-built feature is never on `master`.
- **A release is a tag on `master`**, cut by `publish.ps1`. A release is a number, `v6`, a plain GitHub
  release, which both channels install; a beta is `v6.1-beta`, `v6.2-beta`, … — the betas since release
  6 — a GitHub pre-release, which the launcher's **Beta** channel installs (`v5 < v5.1-beta < v6`). The
  script counts from the newest version on GitHub: `-Beta` the next beta, `-Release` the next number;
  `-Version` names one instead. Every other build is version `dev`. The script refuses any other branch.
  CI runs the same script (`.github/workflows/publish.yml`): **a push to `master` publishes the next
  beta**, the workflow's *Run workflow* button the next release; a commit already tagged by hand is left
  alone.
- **`release/<x.y>` exists only to fix a published release** while `master` already carries the
  next betas: cut from the release's tag, fixed there, released with `-Release -Version <n>
  -Branch release/<x.y>` (off `master` the number is named, never counted), and merged back into
  `master`. Until that day there is no such branch.
- **Three repositories**: this one; `brodgar-io-client-addons`, the maintainer's addons, of which
  `etc/release-addons` names the ones a release ships; `brodgar-io-client-launcher`, what a player
  installs, with tags of its own.

## Rules (obey always)

- **NEVER `git push`.** Everything stays local.
- **`/end` makes the only self-driven commit**, and it lands the whole task at once — code, docs,
  specs, addons — *after* the maintainer's verification; the fast-forward into `master` at a
  feature's close is its too. `/plan` creates the feature's branch and commits nothing; `/implement`
  commits nothing.
- **Everything in English**: the docs, the specs, the code and its comments.
- **A feature ships whole, and closes with nothing of its own left open.** A gap or a defect in the
  surface the feature itself ships is a **task of that feature**, never a note left somewhere for
  later. A defect or a trap in upstream `haven` is a **gotcha on its `docs/client/` page**. A page
  your own writing pushes over a ceiling is **split in the task that wrote it**. Everything else — a
  capability the client has not got, an idea past this feature's boundary — is **reported to the
  maintainer at the close**, and is theirs to queue.
- **`/archive` is a frozen backup — NEVER read it.**
- Core edits to `haven` stay minimal, centralized, and tagged `// addon:`.
- Read nothing outside what the running command lists, unless the maintainer names it.
- **No command looks for information in the history.** What is in force is in `docs/` and `src/`,
  and within a feature still in flight, in its own `spec.md` and `tasks.md`.
- These four files are written the way `docs/` is: present tense, no note of what a rule used to be.

## Build and verification

- `ant hafen-client` → `BUILD SUCCESSFUL`. `ant get-luaj` fetches dependencies, `ant bin` packages,
  `ant run` launches.
- An incremental build hides a symbol that moved between files — `rm -rf build/classes` first for a
  true compile check.
- Java compiles at source/target **1.8** (no `var`, no `Files.readString`, no switch expressions)
  and runs on Java 23.
- **A Java change needs an `ant` rebuild AND a full client restart.** Only Lua addon *files* reload
  live, with `:reload`.
- Pre-check logic headlessly where you can: `jshell`, or the in-game `:lua` REPL.
- Final verification is in-game, by the maintainer, through the task's own suite.

## The API grammar — invariant, every feature obeys it

- **One canonical way** per operation, no dual styles. Namespaced `hafen.*`. **The client is
  released and third-party addons exist, so every change is transparent to a published addon**:
  - a published verb keeps its name, its arguments, its return and its refusals;
  - a place or value an addon wrote keeps its meaning;
  - whatever hangs off something a change moves keeps following it;
  - a value a new build stores reads in an older build as a default, never as an error.

  New capability is additive. A published spelling is never renamed, reshaped or cut: a rename
  leaves a published addon calling a verb that throws, and a reshape leaves it reading an answer it
  cannot parse. A retired spelling throws, naming its replacement (`Refusal`, checked by
  `tools/refusalverbs.py`).
- A **section** is called and is a per-addon singleton; everything after it is a **colon verb**; a
  set is a **collection**, and a relation whose members are objects is one too.
- **Arity is the verb** — one name per property, no `getX`/`setX`, a bare adjective for a boolean.
  It binds a verb that names a **property**: three families take an argument without being a write,
  and `conventions.md` names them — **addressing** (`coll:get(key)`), **actions** (`item:drop(n)`,
  `sound:play(volume)`), **conversions** (`p:distance(other)`).
- **Every index is 1-based**, whatever the wire says. Where the server's own number differs it is a
  separate verb naming itself as the wire's (`slot:index()` is the position, `slot:wire()` is the
  server's), never the same verb counting from somewhere else.
- **Reference-based accessors**: a read takes the thing it reads and hands back a **live interned
  object**, with `:info()` as its only snapshot. Three kinds carry none, and none of the three is a
  gap: a **builder**, whose state is what you have set and whose end is the dispatch; something
  **already a snapshot** — an event payload, an HTTP result; and a **carrier of an ending**, whose
  whole state is that it has not ended. A live object outside those three that has no `:info()`
  lacks one by omission, never by rule. An explicit `nil` raises, except where a page documents a
  meaning for it.
- **One notification verb**: `X:on(key, fn)` → a `Sub`, ended with `sub:off()`. The address picks
  the door — hold the object, subscribe on it; otherwise on the bus.
- **An event key is a subject and an edge**, and `conventions.md`'s table is the edges: `Added`,
  `Removed`, `Changed`, `EnteredWorld` for a threshold crossed (`SessionEnteredWorld`), `Selected`
  for a selection made (`SessionSelected`, `ChannelSelected`), `Clicked` for a click on an entity of
  yours (`GhostClicked`, `SpriteClicked`, `ObjectClicked`, `PatchClicked`). A new key takes the
  first of them true of its moment, and where none is — your addon's own `Load` and `Disable` — the
  word is the moment. The subject is **singular**; where an **outcome** differs the **key**
  differs (`QuestCompleted`/`QuestFailed`, never one key and a field to check); one word per edge
  **at every level** (a frame is `Update` on the bus and on a surface of yours). A key the client
  fires is PascalCase and its set is **closed**; a key you or the protocol chose — a command, a
  hotkey, a `wdgmsg` — is lower case and open.
- **An ending's word is the receiver's kind**: `:off()` a subscription · `:remove(member)` on the
  **collection**, never the member · `:release()` a hold over what the client owns · `:destroy()` a
  thing you built · `:cancel()` something in flight · `:stop()` a sound · `:finish()` a scope. Every
  ending hands the receiver back.
- A **builder** is constructed bare, configured by chained setters, and **dispatched on purpose** —
  never by a tick, so every setter is legal until the dispatch and none after. A place is a
  **Position**.
- **Protected tier**: a write verb sits behind a **per-verb permission key**, declared exactly or as
  a `<prefix>.*` group, with enable-time consent and no global switch. Everything else observes, or
  writes client-local only.

## Testing — one task, one self-checking suite

Every task ships its own addon at `addons/<NNN>-<feature>.<X>/` (task `033.2` of
`specs/033-ui-stylesheet/` → `addons/033-ui-stylesheet.2/`; the folder name IS the manifest `id`).
It asserts **through the very API the task just shipped** and prints one verdict line per check:

```text
[pass] the sheet accepts a positional colour
[fail] an unknown property is refused -- got: <no error>
[manual] open the chat and read a line -- expect: grey-blue text, font unchanged
[summary] 12 pass, 1 fail, 2 manual
```

The maintainer runs `:t<NNN>`, writes the observed result on each `[manual]` line, and pastes
the whole block back. Nothing needs interpreting — that round trip is the format's point.

- **A suite stands ALONE.** Its one command is the whole verification of that task. Where its proof
  rests on something an older suite also checks, it **duplicates the assertion** — assume no other
  suite is ever run. Needing a second command is a missing assertion, never a request to make.
- **Automate everything the API can read back.** A refusal is a check too: `pcall` the bad call and
  assert it failed *and* said why. `[manual]` is only for what a program cannot **observe** — a
  keypress, a judgement of how something looks, a server-side effect. Not for what it cannot cause:
  where a check needs a receiver only the server can produce, retry on a timer for a bounded window
  and score over what the run reached.
- **A suite never starts itself** (no login hook, no timer), never mutates persistent state, and
  stays around ≤ 15 output lines. More than that means it was two tasks.
- `/implement` copies it to `bin/addons/` to be run, and re-copies it after every fix round. `/end`
  archives it into `specs/NNN-<feature>/addons/` and deletes the copy.
- **An addon is a suite when its folder name reads `<NNN>-<feature>.<X>`, and only then**, and a
  suite is the only thing `addons/` holds. The maintainer's own addons are the sibling repository's:
  never archived, never deleted, never read and never grown to carry a proof — fixed when a change
  breaks one, and that is all. A surface is shown by its own page's example, never by a demo.

## The cycle

**`/plan <feature>`** (the branch off `master`, design, review, no commit) → **`/implement`** (one
task, on the feature's branch; iterate with the maintainer until it passes) → **`/end`** (verify,
close, commit everything — and when the last task closes, fast-forward the branch into `master`).

**The next release's page is written as the work lands, never at the end.** A commit that changes what a
player or an addon author sees — a task's `/end`, or a fix made outside the cycle — carries its own
bullet in `docs/changelog/v<N+1>.md`, N being the newest release tag, by the rules of *The page* in
`.claude/commands/changelog.md`: the page and its row in the index are created when missing, the date is
the commit's, and the opening sentence is kept true of the whole page. Discord announces the
release with the page. An upstream `/merge` gets its line from the next commit that touches the page. A commit
nobody sees the effect of adds nothing.

**`/changelog <version>`** writes the version's page under `docs/changelog/` from the commits since
the previous one, and commits nothing; the maintainer commits it before the release tags it.

Each command states exactly what to read. Read nothing else.
