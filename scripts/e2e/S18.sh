#!/usr/bin/env bash
# S18 "Blocked by mistake" reports
# An app opens the blocker's App info and Strict Mode blocks it; the block screen's report button saves what the app saw
# before HOME (component, reason, which page text matched, the app that led there), doesn't unblock anything, and the
# report is readable via dumpsys. Settings pages that can't turn the blocker off (Wi-Fi, the homepage) stay open (1.0.7).
set -euo pipefail
source "$(dirname "$0")/lib.sh"
scenario_begin
reports() { ashell dumpsys activity service "$A11Y_SERVICE" | tr -d '\r' | sed -n '/^ *\[/,$p'; }

step clear
ashell am force-stop com.android.settings # a Settings task left behind would swallow the deep links below
ashell run-as "$PKG" rm -rf files/block_reports
ctl strict-start --es method TIMER --el ms 600000 --ei options 2
assert_event '.ev=="strict" and .state=="ACTIVE"' 3

step blocked
launch "$T_MAIN"
sleep_s 2
ashell am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d "package:$PKG" >/dev/null
assert_event '.ev=="decision" and .result=="BLOCK" and has_reason("STRICT_SETTINGS")' 3

step report
driver_tap block_report
adb exec-out screencap -p >"$OUT/reported.png"
assert_event '.ev=="block_report" and .saved==true' 5
reports >"$OUT/reports.json"
jq -e --arg t "$T" 'length == 1 and (.[0]
  | .target == "com.android.settings" and (.component | startswith("com.android.settings/"))
  and .reasons[0].source == "STRICT_SETTINGS"
  and (.settingsPage | type) == "string"
  and any(.trail[].foreground[]; startswith($t))
  and (.windows | length) > 0)' "$OUT/reports.json" >/dev/null ||
  fail_test "unexpected report (see $OUT/reports.json)"

step still-blocked
driver_tap block_close
sleep_s 1
ashell am start -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS >/dev/null
assert_event '.ev=="decision" and .result=="BLOCK" and has_reason("STRICT_SETTINGS")' 3

# The Accessibility list stays open (the blocker is only a tappable row there); tapping the row opens the blocker's own
# page, with the switch that turns it off, which is blocked. (That page can't be deep-linked from the shell:
# OPEN_ACCESSIBILITY_DETAILS_SETTINGS.)
step accessibility-page-blocked
driver_tap block_close
sleep_s 1
ashell am start -a android.settings.ACCESSIBILITY_SETTINGS >/dev/null
assert_allowed com.android.settings 3
ashell uiautomator dump /sdcard/brp-a11y.xml >/dev/null
row=$(ashell cat /sdcard/brp-a11y.xml | tr -d '\r' | grep -o 'text="Brainrot Prevention blocker"[^>]*bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -n 1 |
  sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
[ -n "$row" ] || fail_test "the blocker's row is not on the Accessibility list"
set -- $row
ashell input tap $(((${1} + ${3}) / 2)) $(((${2} + ${4}) / 2))
assert_event '.ev=="decision" and .result=="BLOCK" and has_reason("STRICT_SETTINGS")' 3

# The rest of Settings stays usable: the homepage, and the reported case of an app sending the user to pick a Wi-Fi
# network.
step settings-allowed
driver_tap block_close
sleep_s 1
ashell am start -a android.settings.SETTINGS >/dev/null
assert_allowed com.android.settings 3
# A list that shows the blocker only as a tappable row stays open (the row leads to its protected App info).
ashell am start -a android.settings.MANAGE_APPLICATIONS_SETTINGS >/dev/null
assert_allowed com.android.settings 3
ashell input keyevent KEYCODE_HOME
sleep_s 1
launch "$T_MAIN"
sleep_s 2
ashell am start -a android.settings.WIFI_SETTINGS >/dev/null
assert_allowed com.android.settings 3
# Don't leave the Settings task behind: a later deep link would land in it.
ashell am force-stop com.android.settings
pass
