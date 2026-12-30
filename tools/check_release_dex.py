#!/usr/bin/env python3
"""Static check of a minified release APK (T-028 / D36): is every entry point still in the dex?

Usage: python3 -I tools/check_release_dex.py <release.apk> <mapping.txt[.gz]> [--sdk /opt/android-sdk] [--require-class NAME]...

Needs `dexdump` (build-tools) and `apkanalyzer` (cmdline-tools). Exit code 1 if a required class is missing.
R8 may rename a class, or remove it after moving its members into another class (static-only `*Kt` file classes are
merged). Both are fine for code that is reached by a plain call. They are NOT fine for classes found by name at run
time, so those are required to exist under their own name (or, if renamed, only where the name is never looked up):
  by name (must be present, unrenamed): every class in the merged manifest, ServiceLoader implementations, JNI classes,
                                         the SQLDelight schema and database implementation
  by call (present, renamed or merged): kotlinx-serialization JSON tree classes, Compose entry points, the app's UI
"""
import gzip
import os
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ElementTree
import zipfile

apk, mapping = sys.argv[1], sys.argv[2]
sdk = sys.argv[sys.argv.index("--sdk") + 1] if "--sdk" in sys.argv else "/opt/android-sdk"
build_tools = sorted(os.listdir(os.path.join(sdk, "build-tools")))
dexdump = next(p for p in (os.path.join(sdk, "build-tools", d, "dexdump") for d in reversed(build_tools)) if os.path.exists(p))
apkanalyzer = os.path.join(sdk, "cmdline-tools", "latest", "bin", "apkanalyzer")

renamed = {}  # original class -> name in the dex, None if R8 removed/merged the class
hosts = {}  # original class -> set of dex classes now holding its (merged or inlined) members
header = None
member = re.compile(r"^\s+(?:\d+:\d+:)?\S+ ([A-Za-z0-9_.$]+)\.[^.(]+\(.*\)(?::\d+)*(?::\d+)? -> \S+$")
# the committed mappings are gzipped; the one a build leaves behind is plain
for line in (gzip.open if mapping.endswith(".gz") else open)(mapping, "rt", encoding="utf-8"):
    m = re.match(r"^(\S+) -> (\S+):$", line)
    if m:
        orig, new = m.groups()
        renamed[orig] = None if new.startswith("R8$$REMOVED$$CLASS$$") else new
        header = renamed[orig]
        continue
    m = member.match(line)
    if m and header and m.group(1) != "":
        hosts.setdefault(m.group(1), set()).add(header)

in_dex = set()
with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(apk) as z:
    for name in z.namelist():
        if re.fullmatch(r"classes\d*\.dex", name):
            out = subprocess.run([dexdump, "-f", z.extract(name, tmp)], capture_output=True, text=True, check=True, errors="replace").stdout
            in_dex |= {m.group(1).replace("/", ".") for m in re.finditer(r"Class descriptor\s*:\s*'L(.*);'", out)}
    services = {n: z.read(n).decode().split() for n in z.namelist() if n.startswith("META-INF/services/")}
manifest = subprocess.run([apkanalyzer, "manifest", "print", apk], capture_output=True, text=True, check=True).stdout

failed = 0
extra = [sys.argv[i + 1] for i, a in enumerate(sys.argv) if a == "--require-class"]

def report(ok, text):
    global failed
    failed += not ok
    print(f"  {'ok     ' if ok else 'MISSING'} {text}")

def by_name(name):
    """Present in the dex under its own name."""
    report(name in in_dex and renamed.get(name, name) == name, name)

def by_call(name):
    """Present, renamed, or merged into a class that is in the dex."""
    new = renamed.get(name, name if name in in_dex else None)
    if new and new in in_dex:
        report(True, name + (f"  ->  {new}" if new != name else ""))
    else:
        where = sorted(h for h in hosts.get(name, ()) if h in in_dex)
        report(bool(where), f"{name}  (class merged; members in {', '.join(where[:3]) or 'NOWHERE'})")

def manifest_classes(xml):
    """Every class the merged manifest names. Read as XML: `android:name` may stand anywhere among the attributes."""
    android = "{http://schemas.android.com/apk/res/android}"
    root = ElementTree.fromstring(xml)
    package = root.get("package", "")
    found = []
    for element in root.iter():
        if element.tag == "application":
            found += [element.get(android + a) for a in ("name", "appComponentFactory", "backupAgent")]
        elif element.tag in ("activity", "service", "receiver", "provider"):
            found.append(element.get(android + "name"))
        elif element.tag == "activity-alias":
            found.append(element.get(android + "targetActivity"))  # the alias' own name is no class
        elif element.tag == "meta-data" and element.get(android + "value") == "androidx.startup":
            found.append(element.get(android + "name"))
    return {package + n if n.startswith(".") else n for n in found if n}

print("== manifest components (by name; a class the manifest names that is not in the dex under that name FAILS)")
names = manifest_classes(manifest)
if not names:
    report(False, "no component found in the manifest (parser broken?)")
for n in sorted(names):
    by_name(n)
for n in extra:
    by_name(n)

print("== ServiceLoader files in the APK (implementation must exist in the dex)")
for f, impls in sorted(services.items()):
    for impl in impls:
        report(impl in in_dex, f"{f.rsplit('/', 1)[1]} -> {impl}")
for orig in ("kotlinx.coroutines.android.AndroidDispatcherFactory", "kotlinx.coroutines.android.AndroidExceptionPreHandler"):
    print(f"  (mapping) {orig} -> {renamed.get(orig)}")

print("== JNI (libandroidx.graphics.path.so looks these up by name)")
for n in ("androidx.graphics.path.PathIteratorPreApi34Impl", "androidx.graphics.path.ConicConverter"):
    by_name(n)

print("== SQLDelight schema (create + migrate) and database implementation (kept by rule, by name)")
for n in ("com.kyle.planner.db.PlannerDatabase", "com.kyle.planner.db.PlannerDatabase$Companion",
          "com.kyle.planner.db.shared.PlannerDatabaseImpl", "com.kyle.planner.db.shared.PlannerDatabaseImpl$Schema",
          "com.kyle.planner.db.shared.PlannerDatabaseImplKt"):
    by_name(n)
print("== SQLDelight generated queries and driver (by call)")
for n in sorted(c for c in renamed if re.fullmatch(r"com\.kyle\.planner\.db\.[A-Za-z_]+Queries", c)):
    by_call(n)
for n in ("app.cash.sqldelight.driver.android.AndroidSqliteDriver", "com.kyle.planner.data.AndroidDriverFactory"):
    by_call(n)

print("== kotlinx-serialization (the app has no @Serializable class; JSON is parsed to the JsonElement tree)")
for n in ("kotlinx.serialization.json.Json$Default", "kotlinx.serialization.json.JsonElement", "kotlinx.serialization.json.JsonObject",
          "kotlinx.serialization.json.JsonArray", "kotlinx.serialization.json.JsonPrimitive", "kotlinx.serialization.json.JsonLiteral",
          "kotlinx.serialization.json.JsonNull", "kotlinx.serialization.json.JsonElementSerializer",
          "com.kyle.planner.data.RecurrenceJson", "com.kyle.planner.data.PushedJson"):
    by_call(n)

print("== Compose entry points (by call)")
for n in ("com.kyle.planner.ui.AppKt", "androidx.activity.compose.ComponentActivityKt", "androidx.compose.ui.platform.ComposeView",
          "androidx.compose.ui.platform.AndroidComposeView", "androidx.compose.runtime.Recomposer",
          "androidx.compose.runtime.GapComposer", "androidx.compose.material3.MaterialTheme"):
    by_call(n)
ui = sorted(c for c in set(renamed) | set(hosts) if re.fullmatch(r"com\.kyle\.planner\.ui\.[A-Za-z0-9]*Kt", c))
print(f"== every com.kyle.planner.ui file class with members ({len(ui)})")
for n in ui:
    by_call(n)

print(f"{len(in_dex)} classes in the dex; {failed} required item(s) missing")
sys.exit(1 if failed else 0)
