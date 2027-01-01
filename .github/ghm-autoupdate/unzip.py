# GitHub Manager: extract uploaded zip files inside the repository (kit version 12).
# Runs in GitHub Actions after the zip was uploaded: unpacks it safely, commits the files and pushes.
# A zip can be a file in the repository (path) or, for big zips, a Release asset written release:TAG:NAME.
# Files over 95 MB cannot be stored in a git repository: they are skipped with a warning, everything else goes in.
import os
import subprocess
import sys
import tempfile
import time
import zipfile

zips = [z.strip() for z in (os.environ.get("GHM_ZIPS") or "").split("|") if z.strip()]
dest = (os.environ.get("GHM_DEST") or "").strip().strip("/")
flatten = (os.environ.get("GHM_FLATTEN") or "true").strip().lower() == "true"
root = os.getcwd()
IGNORED = ("__MACOSX/", ".git/")
MAX_FILE = 95 * 1024 * 1024


def fail(msg):
    print("::error::" + msg)
    print(msg)
    sys.exit(1)


def clean(name):
    n = name.replace("\\", "/").lstrip("/")
    parts = [p for p in n.split("/") if p not in ("", ".")]
    if not parts or ".." in parts or ":" in parts[0]:
        return None
    n = "/".join(parts)
    if any(n.startswith(i) or ("/" + i) in ("/" + n) for i in IGNORED) or parts[-1] == ".DS_Store":
        return None
    return n


def git(*args, check=True):
    print("$ git", *args)
    r = subprocess.run(["git"] + list(args), cwd=root)
    if check and r.returncode != 0:
        fail("git " + " ".join(args) + " failed")
    return r.returncode


if not zips:
    fail("No zip file was given.")

total = 0
skipped = []
done_assets = []
labels = []
for z in zips:
    remove_after = None
    if z.startswith("release:"):
        _, tag, name = z.split(":", 2)
        tmp = tempfile.mkdtemp()
        r = subprocess.run(["gh", "release", "download", tag, "-p", name, "-D", tmp, "--clobber"])
        zp = os.path.join(tmp, name)
        if r.returncode != 0 or not os.path.isfile(zp):
            fail("Could not download the zip from the release %s." % tag)
        done_assets.append((tag, name))
        labels.append(name)
    else:
        z = z.strip("/")
        zp = os.path.join(root, *z.split("/"))
        if not os.path.isfile(zp):
            fail("The zip file was not found in the repository: " + z)
        remove_after = zp
        labels.append(os.path.basename(z))
    try:
        zf = zipfile.ZipFile(zp)
    except zipfile.BadZipFile:
        fail(z + " is not a valid zip file.")
    with zf:
        entries = []
        for info in zf.infolist():
            if info.is_dir():
                continue
            n = clean(info.filename)
            if n is None:
                continue
            entries.append((info, n))
        tops = {n.split("/")[0] for _, n in entries if "/" in n}
        single = ""
        if flatten and len(tops) == 1 and all("/" in n for _, n in entries):
            single = next(iter(tops)) + "/"
        base = os.path.join(root, *dest.split("/")) if dest else root
        count = 0
        for info, n in entries:
            rel = n[len(single):] if single and n.startswith(single) else n
            if not rel:
                continue
            if info.file_size > MAX_FILE:
                skipped.append(rel)
                print("::warning::Skipped %s (%d MB): GitHub does not accept files over 100 MB." % (rel, info.file_size // (1024 * 1024)))
                continue
            target = os.path.realpath(os.path.join(base, *rel.split("/")))
            if not target.startswith(os.path.realpath(base) + os.sep):
                fail("Unsafe path in the zip: " + info.filename)
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with zf.open(info) as src, open(target, "wb") as out:
                while True:
                    chunk = src.read(1024 * 1024)
                    if not chunk:
                        break
                    out.write(chunk)
            total += 1
            count += 1
            if count % 500 == 0:
                print("Extracted %d files of %s..." % (count, labels[-1]))
    if remove_after:
        os.remove(remove_after)
    print("Extracted", labels[-1])

print("Files written:", total, "| skipped (over 95 MB):", len(skipped))
git("config", "user.name", "github-actions[bot]")
git("config", "user.email", "41898282+github-actions[bot]@users.noreply.github.com")
git("add", "-A")
pushed = False
if git("diff", "--cached", "--quiet", check=False) == 0:
    print("Nothing changed.")
    pushed = True
else:
    git("commit", "-m", "Extract %s [skip ci]" % ", ".join(labels))
    for _ in range(3):
        subprocess.run(["git", "pull", "--rebase", "--autostash"], cwd=root)
        if subprocess.run(["git", "push"], cwd=root).returncode == 0:
            pushed = True
            break
        time.sleep(3)
if not pushed:
    fail("Could not push the extracted files.")
for tag, name in done_assets:
    subprocess.run(["gh", "release", "delete-asset", tag, name, "--yes"])  # the zip was only the way here
print("Done." + (" %d file(s) over 95 MB were skipped." % len(skipped) if skipped else ""))
