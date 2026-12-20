# Start here — moving Planner to Claude Code on your PC

About 30 minutes of setup, once. After that you open the folder in Claude Code and say
"continue the board".

## 1. Install (all free)
1. **Git for Windows** — git-scm.com (Claude Code on Windows needs its Git Bash).
2. **JDK 21** — e.g. Eclipse Temurin 21 from adoptium.net.
3. **Android Studio** — developer.android.com/studio. Open it once and let it install the
   Android SDK; note the SDK path (Settings → Languages & Frameworks → Android SDK).
4. **Claude Code** — follow the install steps on docs.claude.com for Windows, then sign in.
5. **Python 3** (optional) — python.org; only for converting future Asana exports.

## 2. Create the private GitHub repo
1. github.com → New repository → name `habit-planner` → **Private** → no README → Create.
2. Unzip this pack to e.g. `C:\Users\<you>\Projects\habit-planner`.
3. In Git Bash inside that folder:
   ```
   git init -b main
   git add .
   git commit -m "Handoff pack: specs, harness, recovery plan"
   git remote add origin https://github.com/<your-username>/habit-planner.git
   git push -u origin main
   ```
   Git will open a browser window to sign in to GitHub the first time.

## 3. Keep the APK safe
`recovery/Planner-prototype-0.1.apk` is the only copy of the 0.1.0 code. It is git-ignored (too
large for the repo), so also keep the copy in the chat. Keep the app installed on your phone until
0.1.1 is ready.

## 4. Start Claude Code
In Git Bash in the repo folder run `claude`, then say:

> Read CLAUDE.md and START-HERE.md, then continue the board, starting with T-019.

It will ask you before every decision, and it may ask to install jadx (a free decompiler) for the
recovery step. When 0.1.1 is ready it will ask you to uninstall 0.1.0 **once** and install the new
build. Every later update installs over the top and keeps your data.

## What's in this pack
See `README.md` → Repository layout. Your Asana export is already converted:
`docs/import/asana-open-tasks.json` (25 projects, 97 open tasks, plus 6 completed parent tasks kept
so their open subtasks stay grouped).
