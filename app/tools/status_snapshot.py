"""Builds the Truck status page's data files from the two repos.

    python3 -I status_snapshot.py <truck-tools dir> <truck-tools-reports dir> <out dir>

Writes reports.json (one row per report the truck uploaded, newest first) and status.json (one
row: live channel version, truck's last known version, last check-in, queued commands).
"""
import json, os, re, subprocess, sys, datetime

tt, rep, out = sys.argv[1:4]
SERIAL = "90021118286585"

log = subprocess.run(["git", "-C", rep, "log", "--format=%cI|%s", "origin/main"],
                     capture_output=True, text=True, check=True).stdout.splitlines()
rows = []
for line in log:
    when, subj = line.split("|", 1)
    m = re.match(r"report (.+)$", subj)
    if not m:
        continue
    f = m.group(1)
    kind = ("Check-in" if f.startswith("online-v") else "Trip" if f.startswith("trip-")
            else "Crash" if f.startswith("crash-") else "Button test" if f.startswith("button-test")
            else "Install failed" if f.startswith("install-failed") else "Command result")
    v = re.match(r"online-v(\d+)-", f)
    rows.append({"uploaded": when, "file": f, "kind": kind,
                 "version_code": int(v.group(1)) if v else None})

man = json.load(open(os.path.join(tt, "channel", "manifest.json")))
checkins = [r for r in rows if r["kind"] == "Check-in"]
codes = {2: "0.2.0", 3: "0.3.0", 4: "0.4.0", 5: "0.5.0", 6: "0.6.0", 7: "0.6.1"}
truck = codes.get(checkins[0]["version_code"], str(checkins[0]["version_code"])) if checkins else "unknown"
status = [{
    "channel_version": man["app"]["versionName"],
    "truck_version": truck,
    "last_report": rows[0]["uploaded"] if rows else None,
    "reports_total": len(rows),
    "trips_total": sum(1 for r in rows if r["kind"] == "Trip"),
    "crashes_total": sum(1 for r in rows if r["kind"] == "Crash"),
    "queued_commands": len(man.get("commands", [])) + len(man.get("moreCommands", [])),
}]
os.makedirs(out, exist_ok=True)
json.dump(rows, open(os.path.join(out, "reports.json"), "w"), indent=1)
json.dump(status, open(os.path.join(out, "status.json"), "w"), indent=1)
print(json.dumps(status[0]))
