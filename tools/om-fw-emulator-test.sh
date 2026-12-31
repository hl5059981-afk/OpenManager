#!/usr/bin/env bash
# om-fw-emulator-test.sh: the firewall engine of the installed app, on a running emulator with su.
# Two UIDs that no app has try to reach a server of this machine, before and after each policy.
set -euo pipefail

PORT=18080
APP=20180
OTHER=20181

APP_ID="${APP_ID:-com.y.om}"
fw=$(adb shell pm path "$APP_ID" | tr -d '\r' | sed -n 's/^package://p' | head -n 1)
fw="$(dirname "$fw")/lib/$(adb shell getprop ro.product.cpu.abi | tr -d '\r')/libomfw.so"

serve=$(mktemp -d)
echo "it arrived" > "$serve/index.html"
python3 -m http.server "$PORT" --directory "$serve" > /dev/null 2>&1 &
server=$!
# Whatever happens, the emulator gets its network back.
trap 'adb shell "su 0 $fw clear" < /dev/null || true; kill $server; rm -r "$serve"' EXIT

om_fw() { adb shell "su 0 $fw $*" | tr -d '\r'; }
apply() {
    local answer
    answer=$(echo "$1" | adb shell "su 0 $fw apply" | tr -d '\r')
    echo "apply: $answer"
    [[ $answer == '{"ok":true,'* ]]
}
expect() {
    echo "$1 => $2"
    [[ $2 == *"$3"* ]] || { echo "ERROR: om-fw: $1: expected $3"; exit 1; }
}
# 3003 is the group that may open sockets. 10.0.2.2 is the machine of the emulator.
fetch() {
    adb shell "printf 'GET / HTTP/1.0\r\n\r\n' | su $1,$1,3003 nc -w 5 $2 $3 2>&1 || true" < /dev/null | tr -d '\r'
}
arrives() { [[ $(fetch "$1" 10.0.2.2 $PORT) == *"it arrived"* ]]; }
must() { arrives "$1" || { echo "ERROR: om-fw: $2"; exit 1; }; echo "ok: $2"; }
must_not() { ! arrives "$1" || { echo "ERROR: om-fw: $2"; exit 1; }; echo "ok: $2"; }

sleep 1
expect status "$(om_fw status)" '"active":false,"backend":"iptables"'
must $APP "without rules it has a network"

apply "{\"mode\":\"denylist\",\"wifi_blocked\":[$APP],\"mobile_blocked\":[$APP]}"
expect status "$(om_fw status)" '"active":true,"backend":"iptables","mode":"denylist","rules":4'
must_not $APP "a blocked UID has none"
must $OTHER "another one keeps it"
must 0 "so does root"
# Not every kernel can write down what it refuses, and then the rules go without it.
if [[ $(om_fw status) == *'"log":true'* ]]; then
    expect events "$(om_fw events --limit 50)" "\"uid\":$APP,\"action\":\"blocked\",\"proto\":\"tcp\",\"remote\":\"10.0.2.2:$PORT\""
else
    echo "NOTE this kernel does not say what it blocks"
    expect events "$(om_fw events)" '{"ok":true,'
fi

apply "{\"mode\":\"allowlist\",\"wifi_allowed\":[$APP],\"mobile_allowed\":[$APP]}"
expect status "$(om_fw status)" '"active":true,"backend":"iptables","mode":"allowlist","rules":8'
must $APP "the allowed UID has a network"
must_not $OTHER "any other has none"
must 0 "root still has it"
adb shell "su $OTHER,$OTHER,3003 ping -c 1 -W 5 127.0.0.1" < /dev/null
echo "ok: loopback is free for a blocked UID"

expect clear "$(om_fw clear)" '{"ok":true}'
expect status "$(om_fw status)" '"active":false'
[[ -z $(adb shell "su 0 iptables-save; su 0 ip6tables-save" | grep OM_FW || true) ]]
must $OTHER "after clearing everybody has a network"

# A connection that is already open, seen and closed.
adb shell "su $APP,$APP,3003 nc 10.0.2.2 $PORT" < <(sleep 20) > /dev/null 2>&1 &
sleep 2
expect sockets "$(om_fw sockets --uid $APP)" "\"uid\":$APP,"
expect sockets "$(om_fw sockets --uid $APP)" '"backend":"netlink"'
expect kill "$(om_fw kill --uid $APP)" '"killed":1'
[[ $(om_fw sockets --uid $APP) != *ESTABLISHED* ]]
echo "ok: the open connection was closed"

adb shell "su 0 sh -c 'time $fw clear'" < /dev/null
echo ">>> The firewall engine works"
