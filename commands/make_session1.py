"""Builds the command list for the first truck session (16 Dec 2026).

Order matters: commands run one after another in the first check.
  A. quick read-only reports (uploaded as each finishes)
  B. screen pictures, which flip the unit to its home screen: that flip is Woody's cue
  C. a 4-minute capture while Woody works through the action list (lights, signals, reverse...)
  D. a full dump to the USB stick (big files), then sync so the stick is safe to pull
Everything is read-only apart from the HOME key press, files written to the stick and to
Truck Tools' own folder.
"""
import json
import sys

W = "/data/user/0/com.woody.trucktools/files/diag"

# Finds the stick by our own APK on it; falls back to internal storage.
FIND = (
    f"mkdir -p {W}; U=''; for d in /storage/* /mnt/media_rw/* /mnt/usb* /mnt/udisk* /storage/usb*; do "
    "[ -f \"$d/TruckTools-0.2.0.apk\" ] && U=\"$d\" && break; done; "
    "O=\"$U/TruckTools-dump\"; if [ -n \"$U\" ] && mkdir -p \"$O\" 2>/dev/null && touch \"$O/.w\" 2>/dev/null; "
    "then echo \"stick: $U (writable)\"; else echo \"stick: '$U' not writable, using internal storage\"; "
    "O=/sdcard/TruckTools/dump; mkdir -p $O 2>/dev/null || O=" + W + "/dump; mkdir -p $O; fi; echo \"out: $O\"; "
)

LOGTAGS = "syu|steer|qin|video|carlink|zlink|fyt|lsec|TruckTools|AndroidRuntime|canbus|amp|sound|bt|key|ill|lamp|brigh|reverse|back|acc"

def sh(id_, cmd, seconds=60):
    return {"id": "2026-12-16-" + id_, "op": "shell", "args": {"cmd": cmd, "seconds": seconds}}

cmds = [
    # A. quick reports
    {"id": "2026-12-15-first-report", "op": "report"},
    {"id": "2026-12-15-first-swc", "op": "swc_table", "args": {"seconds": 5}},
    sh("a1-system",
       "echo '== id'; id; getenforce; echo '== kernel'; cat /proc/version; uptime; echo '== cpu'; cat /proc/cpuinfo | head -40; "
       "echo '== mem'; head -5 /proc/meminfo; echo '== disk'; df -h 2>/dev/null || df; echo '== mounts'; mount | grep -vE 'cgroup|tmpfs|proc|sysfs|selinux|debugfs|pstore|configfs'; "
       "echo '== tools'; for t in base64 timeout screencap uiautomator getevent input strings sqlite3 tinymix tinyplay; do printf '%s: ' $t; command -v $t || echo missing; done; "
       "echo '== getprop'; getprop"),
    sh("a2-packages",
       "echo '== all packages (path, installer, uid)'; pm list packages -f -U -i 2>/dev/null || pm list packages -f; "
       "echo '== home app'; cmd package resolve-activity -a android.intent.action.MAIN -c android.intent.category.HOME 2>&1 | head -20; "
       "echo '== com.syu.ms'; dumpsys package com.syu.ms | head -150"),
    sh("a3-settings", "for n in system secure global; do echo \"== settings $n\"; settings list $n; done"),
    sh("a4-display-power",
       "echo '== backlight'; for b in /sys/class/backlight/*; do echo $b; for f in brightness max_brightness actual_brightness bl_power; do printf '  %s=' $f; cat $b/$f 2>&1; done; done; "
       "echo '== display'; dumpsys display | head -120; echo '== power'; dumpsys power | head -120; echo '== battery (acc / power source)'; dumpsys battery"),
    sh("a5-audio-bt-loc-wifi-usb",
       "echo '== audio'; dumpsys audio | head -300; echo '== media sessions'; dumpsys media_session | head -80; "
       "echo '== bluetooth'; dumpsys bluetooth_manager | head -150; echo '== location (gps)'; dumpsys location | head -150; "
       "echo '== wifi'; dumpsys wifi | head -80; echo '== usb'; dumpsys usb; echo '== input devices'; dumpsys input | head -150; "
       "echo '== alsa cards'; cat /proc/asound/cards; ls -l /dev/snd 2>&1 | head -40", 90),
    sh("a6-processes-files",
       "echo '== processes'; ps -A -o USER,PID,PPID,RSS,NAME 2>/dev/null || ps; echo '== running services'; dumpsys activity services | grep -E 'ServiceRecord' | head -200; "
       "echo '== top activity'; dumpsys activity activities | grep -E 'mResumedActivity|mFocusedActivity|Run #' | head -40; "
       "echo '== /oem'; ls -laR /oem 2>&1 | head -400; echo '== app folders'; ls -la /system/app /system/priv-app /vendor/app 2>&1 | head -400; "
       "echo '== vendor libs'; ls -la /system/lib /system/lib64 /vendor/lib /oem/lib 2>/dev/null | grep -iE 'syu|fyt|cps|carplay|carlink|lsec|mcu|jni|zlink|tima|airplay|dsp|eq'; "
       "echo '== devices'; ls -la /dev | grep -vE 'block|loop|ram' | head -200", 90),
    sh("a7-steer-bl-keys",
       "echo '== Steer log'; logcat -d -v time -s Steer:V | tail -n 300; echo '== props'; getprop | grep -iE 'steer|carlink|fytmanufacturer|lsec|canbus|customer'; "
       "f=$(ls /system/lib/libsyu_jni.so /oem/lib/libsyu_jni.so /vendor/lib/libsyu_jni.so 2>/dev/null | head -1); echo \"== libsyu_jni: $f\"; "
       "[ -n \"$f\" ] && (strings $f 2>/dev/null || toybox strings $f) | grep -E '/dev/|/sys/|/proc/|ioctl|bl_|duty' | head -60; "
       "echo '== customercfg'; cat /sdcard/customercfg/customercfg.txt 2>&1; echo; echo '== /oem/app/config.txt'; cat /oem/app/config.txt 2>&1 | head -120; "
       "echo '== key and launcher packages'; pm list packages | grep -iE 'key|study|voice|siri|launcher|home|navi|ui'"),
    sh("a8-logs-before",
       f"logcat -d -v time -b main,system,crash 2>/dev/null | grep -iE '{LOGTAGS}' | tail -n 6000", 60),

    # B. pictures of the screen; pressing HOME is Woody's cue to start the action list
    sh("b1-screens",
       FIND +
       "screencap -p $O/screen-1-truck-tools.png; input keyevent 3; sleep 4; screencap -p $O/screen-2-home.png; "
       "uiautomator dump $O/home-ui.xml >/dev/null 2>&1; echo '== home screen layout'; cat $O/home-ui.xml 2>&1 | head -c 200000; echo; "
       f"cp $O/screen-2-home.png {W}/home.png 2>/dev/null; ls -la $O", 60),
    sh("b2-home-picture-1", f"(base64 {W}/home.png 2>/dev/null || toybox base64 {W}/home.png) | sed -n '1,6500p'"),
    sh("b3-home-picture-2", f"(base64 {W}/home.png 2>/dev/null || toybox base64 {W}/home.png) | sed -n '6501,13000p'"),
    sh("b4-home-picture-3", f"(base64 {W}/home.png 2>/dev/null || toybox base64 {W}/home.png) | sed -n '13001,19500p'"),

    # C. action capture: 4 minutes of everything the unit logs and every raw input event
    sh("c1-action-capture",
       FIND +
       "(timeout 245 getevent -lt > $O/capture-input-events.txt 2>&1 &); "
       "timeout 240 logcat -v time -T 1 > $O/capture-logcat-all.txt 2>&1; sleep 6; sync; "
       "echo '== input events (first 3000 lines)'; head -n 3000 $O/capture-input-events.txt; "
       f"echo '== unit log during the capture, filtered'; grep -iE '{LOGTAGS}' $O/capture-logcat-all.txt | tail -n 5000", 270),
    sh("c2-after-capture",
       "echo '== settings after'; settings list system | grep -iE 'bright|volume|screen'; echo '== audio after'; dumpsys audio | head -120; "
       "echo '== media after'; dumpsys media_session | head -60; echo '== backlight after'; cat /sys/class/backlight/*/brightness"),
    {"id": "2026-12-16-c3-swc-after", "op": "swc_table", "args": {"seconds": 6}},

    # D. the big dump to the USB stick
    sh("d1-dump-text",
       FIND +
       "getprop > $O/getprop.txt; settings list system > $O/settings-system.txt; settings list secure > $O/settings-secure.txt; settings list global > $O/settings-global.txt; "
       "timeout 150 dumpsys > $O/dumpsys-all.txt 2>&1; logcat -d -v time -b all > $O/logcat-all.txt 2>&1; "
       "ls -laR /system /vendor /oem > $O/file-list.txt 2>&1; pm list packages -f -U > $O/packages.txt 2>&1; sync; ls -la $O; du -sh $O 2>/dev/null", 240),
    sh("d2-dump-oem-config",
       FIND +
       "mkdir -p $O/oem $O/system-etc $O/props; cp -r /oem/. $O/oem/ 2>/dev/null; cp -r /system/etc/. $O/system-etc/ 2>/dev/null; "
       "cp /system/build.prop $O/props/system-build.prop; cp /vendor/build.prop $O/props/vendor-build.prop 2>/dev/null; cp /oem/*.prop $O/props/ 2>/dev/null; "
       "cp -r /sdcard/customercfg $O/ 2>/dev/null; sync; du -sh $O/* 2>/dev/null", 240),
    sh("d3-dump-vendor-apps",
       FIND +
       "mkdir -p $O/apks; pm list packages -f | sed 's/^package://' | while read l; do p=${l%=*}; n=${l##*=}; "
       "case $n in com.google.*|com.android.*|android) case $n in com.android.launcher*|com.android.systemui|com.android.settings) ;; *) continue;; esac;; esac; "
       "case $p in /data/*) continue;; esac; cp \"$p\" \"$O/apks/$n.apk\" 2>/dev/null; done; sync; ls -la $O/apks | head -200; du -sh $O/apks", 280),
    sh("d4-dump-libs",
       FIND +
       "mkdir -p $O/lib $O/framework; cp /system/lib/*.so $O/lib/ 2>/dev/null; cp /vendor/lib/*.so $O/lib/ 2>/dev/null; "
       "cp /system/framework/*.jar $O/framework/ 2>/dev/null; cp /system/framework/*.apk $O/framework/ 2>/dev/null; sync; du -sh $O/lib $O/framework; df -h $O 2>/dev/null | tail -1", 280),
    sh("d5-done", FIND + "date > $O/DONE.txt; sync; du -sh $O; ls $O"),
]

json.dump(cmds, open(sys.argv[1], "w"), indent=1)
print(len(cmds), "commands")
