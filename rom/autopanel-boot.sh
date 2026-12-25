#!/system/bin/sh
# AutoPanel start-up work that needs root. Runs once each time Android has started.

# Other devices on the same Wi-Fi network cannot start a connection to this tablet, apart from what it uses:
# 5288 and 5299 for Android Auto, 2121-2129 for receiving an update while that page is open.
# The phone's own Wi-Fi Direct link is another interface and is not touched.
fw() { # command, icmp name, dhcp client port
    t="$1 -w"
    $t -N autopanel_in 2>/dev/null || $t -F autopanel_in || return
    $t -A autopanel_in -m conntrack --ctstate RELATED,ESTABLISHED -j RETURN && known=1 || known=0
    $t -A autopanel_in -p $2 -j RETURN || return
    $t -A autopanel_in -p udp --dport $3 -j RETURN || return
    for p in 5288 5299 2121:2129; do $t -A autopanel_in -p tcp --dport $p -j RETURN || return; done
    if [ $known = 1 ]; then $t -A autopanel_in -j DROP
    else $t -A autopanel_in -p tcp --syn -j DROP; fi || return # without it, replies cannot be told from new traffic
    $t -C INPUT -i wlan0 -j autopanel_in 2>/dev/null || $t -I INPUT 1 -i wlan0 -j autopanel_in || return
    echo "$1 on, tracking $known"
}
state="$(fw iptables icmp 68), $(fw ip6tables icmpv6 546)"
log -t AutoPanel "firewall: $state"
settings put global autopanel_firewall "$state"

# Compressed memory is fast to read in single pages; the default was made for spinning disks
echo 0 > /proc/sys/vm/page-cluster
