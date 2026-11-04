import glob
import os
import shutil
import subprocess
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

ROOT = r"E:\Minecraft-Particle"
C = ROOT + r"\_tools\gradle-home\caches\modules-2\files-2.1"

PATS = {
    "asm": C + r"\org.ow2.asm\asm\9.10.1\*\asm-9.10.1.jar",
    "joml": C + r"\org.joml\joml\1.10.9\*\joml-1.10.9.jar",
    "guava": C + r"\com.google.guava\guava\33.6.0-jre\*\guava-33.6.0-jre.jar",
    "fastutil": C + r"\it.unimi.dsi\fastutil\8.5.18\*\fastutil-8.5.18.jar",
}

jars = []
for name, pat in PATS.items():
    hits = glob.glob(pat)
    if not hits:
        print("MISSING", name, pat)
        raise SystemExit(1)
    jars.append(hits[0])

cp = ";".join(jars)
out = ROOT + r"\_tools\tmp\exprout"
shutil.rmtree(out, ignore_errors=True)
os.makedirs(out, exist_ok=True)

mod = ROOT + r"\mod"
srcs = glob.glob(mod + r"\src\main\java\com\isgk\pc\expr\*.java")
srcs.append(mod + r"\src\main\java\com\isgk\pc\ExprCli.java")

cmd = [r"D:\Java\jdk-25\bin\javac.exe", "-encoding", "UTF-8", "-d", out, "-cp", cp] + srcs
r = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
print("rc =", r.returncode)
if r.stdout.strip():
    print("--- stdout ---")
    print(r.stdout[-4000:])
if r.stderr.strip():
    print("--- stderr ---")
    print(r.stderr[-8000:])
raise SystemExit(0 if r.returncode == 0 else 1)
