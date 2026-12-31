#!/usr/bin/env bash
# The firewall in the emulator (API 29): the VPN without root, and the script for the phones with
# root, which is run with the su of adb because the emulator gives none to the apps.
set -u

PKG="${APP_ID:-com.y.om}"
MAIN=$PKG/me.zhanghai.android.files.filelist.FileListActivity
BLOCKED=com.android.settings
FAILED=0

pass() { echo "PASS firewall: $1"; }
fail() { echo "FAIL firewall: $1"; FAILED=1; }
device() { timeout 40 adb shell "$@" 2>/dev/null | tr -d '\r'; }
shot() {
    timeout 40 adb shell screencap -p "/data/local/tmp/$1" && timeout 40 adb pull "/data/local/tmp/$1" "screenshots/$1" >/dev/null || true
}
open_firewall() { timeout 60 adb shell am start -W -S -n "$MAIN" --es SHOW_DEMO_DIALOG firewall "$@" >/dev/null; }
# Android's own list of VPNs, with the UIDs that are in each one (exclude NOT_VPN on Wi-Fi/Cellular).
vpn() { device dumpsys connectivity | grep -E 'NetworkAgentInfo.*(type: VPN|Transports: VPN)' | head -n 3; }

mkdir -p screenshots
device appops set $PKG GET_USAGE_STATS allow

echo ">>> Firewall without root: the VPN that leads nowhere"
device appops set $PKG ACTIVATE_VPN allow
open_firewall --es DEMO_FW_BLOCK $BLOCKED,com.android.chrome,com.android.browser,org.chromium.webview_shell --ez DEMO_FW_ENABLED true
for _ in $(seq 1 15); do [ -n "$(vpn)" ] && break; sleep 1; done
if [ -n "$(vpn)" ]; then pass "the VPN is up"; else fail "there is no VPN"; fi
UID_OM=$(device dumpsys package $PKG | grep -m1 -oE 'userId=[0-9]+' | cut -d= -f2)
vpn
if vpn | grep -oE 'Uids: <[^>]*>' | grep -q "\b$UID_OM\b"; then fail "OpenManager is in its own VPN"; else pass "OpenManager is out of the VPN"; fi
sleep 2
shot 18d_firewall_on.png
device logcat -d -s OMFirewall | tail -n 12

echo ">>> What the VPN stops goes to the recent activity"
BLOCKED_UID=$(device su 0 cat /data/data/$PKG/files/om_fw_demo.sh | grep -oE 'uid-owner [0-9]+ -j \$1' | head -n1 | grep -oE '[0-9]{5,}')
if [ -z "$BLOCKED_UID" ]; then
    fail "no app of the emulator could be chosen"
else
    device "su $BLOCKED_UID,$BLOCKED_UID,3003 toybox nc -w 3 1.1.1.1 443 </dev/null"
    # It is also kept in a file a few seconds later, and shown from there after a restart of the app.
    sleep 7
    if device logcat -d -s OMFirewall | grep -q "event blocked .* tcp 1.1.1.1:443"; then pass "the attempt is written down"
    else fail "the attempt is not written down"; device logcat -d -s OMFirewall | tail -n 20; fi
    if device su 0 cat /data/data/$PKG/no_backup/om_firewall_events.json | grep -q '1.1.1.1:443'; then pass "the attempt is kept"
    else fail "the attempt is not kept"; fi
    SCREEN=$PKG/me.zhanghai.android.files.appmanager.firewall.NetworkStatsActivity
    device su 0 am start -W -n "$SCREEN" >/dev/null; sleep 5
    shot 18d1_network_activity.png
    device su 0 am start -W -S -n "$SCREEN" --ei DEMO_NET_UID "$BLOCKED_UID" >/dev/null; sleep 6
    shot 18d2_network_app_sheet.png
    timeout 40 adb shell uiautomator dump /data/local/tmp/net.xml >/dev/null 2>&1
    if device cat /data/local/tmp/net.xml | grep -q "$PKG:id/btnWifi"; then pass "the sheet of the app is open"
    else fail "the sheet of the app is not open"; fi
fi

timeout 60 adb shell am start -W -S -n $MAIN --es SHOW_DEMO_DIALOG network_stats >/dev/null; sleep 4
shot 18e_network_stats_access.png
timeout 60 adb shell am start -W -S -n $MAIN --es SHOW_DEMO_DIALOG running_apps >/dev/null; sleep 4
shot 18f_hub_firewall_on.png

echo ">>> Off: nothing is left"
open_firewall --es DEMO_FW_BLOCK com.android.browser,com.android.chrome,org.chromium.webview_shell --ez DEMO_FW_ENABLED false
for _ in $(seq 1 15); do [ -z "$(vpn)" ] && break; sleep 1; done
if [ -z "$(vpn)" ]; then pass "the VPN is gone"; else fail "the VPN goes on"; vpn; fi
if device dumpsys activity services $PKG | grep -q OmBlackholeVpnService; then fail "the service goes on"; else pass "the service is gone"; fi

echo ">>> The rules of the kernel"
FILES=/data/data/$PKG/files
RULES=$(device su 0 cat $FILES/om_fw_demo.sh)
TARGET=$(echo "$RULES" | grep -oE 'uid-owner [0-9]+ -j \$1' | head -n1 | grep -oE '[0-9]{5,}')
echo "rules for UID ${TARGET:-none}"
if [ -z "$TARGET" ]; then
    fail "no app of the emulator could be chosen"
else
    device "su 0 sh $FILES/om_fw_demo.sh; echo status=\$?"
    SAVED=$(device su 0 iptables-save -c -t filter)
    SAVED6=$(device su 0 ip6tables-save -c -t filter)
    echo "$SAVED" | grep omfw_sh
    if echo "$SAVED" | grep -q -- "-A omfw_sh_w -m owner --uid-owner $TARGET -j REJECT"; then pass "IPv4 rules"; else fail "IPv4 rules"; fi
    if echo "$SAVED6" | grep -q -- "-A omfw_sh_w -m owner --uid-owner $TARGET -j REJECT"; then pass "IPv6 rules"; else fail "IPv6 rules"; fi
    if echo "$SAVED" | grep -E -- '-A OUTPUT' | head -n1 | grep -q omfw_sh; then pass "the chain goes first"; else fail "the chain is not first"; fi
    # The host of the emulator, on whatever network it has; wlan0 is the one with rules.
    python3 -m http.server 8099 --bind 0.0.0.0 --directory /tmp >/dev/null 2>&1 &
    SERVER=$!
    sleep 1
    device ip route get 10.0.2.2
    reach() { device "su $1,3003,3003 toybox nc -w 4 10.0.2.2 8099 </dev/null >/dev/null 2>&1; echo \$?" | tail -n1; }
    if device ip route get 10.0.2.2 | grep -q wlan; then
        if [ "$(reach "$TARGET")" != 0 ]; then pass "the blocked app has no network"; else fail "the blocked app gets out"; fi
        if [ "$(reach 19999)" = 0 ]; then pass "another app has network"; else fail "another app has no network"; fi
    else
        echo "SKIP firewall: the emulator does not go out by wlan"
    fi
    device "su 0 sh $FILES/om_fw_demo_clear.sh; echo status=\$?"
    if device su 0 iptables-save | grep -q omfw; then fail "rules are left"; else pass "no rule is left"; fi
    if device su 0 iptables-save | grep -q -- '-A OUTPUT'; then pass "Android's own rules are there"; else fail "Android's own rules are gone"; fi
    [ "$(reach "$TARGET")" = 0 ] && pass "the app has network again" || echo "NOTE the app does not reach the host"
    kill $SERVER 2>/dev/null
fi

if device logcat -d -b crash | grep -q "Process: $PKG"; then fail "OpenManager crashed"; device logcat -d -b crash | tail -n 40; fi
exit $FAILED
