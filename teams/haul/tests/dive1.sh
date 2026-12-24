#!/bin/bash
# fresh server + client on a raid map, automatic on
cd /tmp/work/net; sh srv2.sh ${1:-/tmp/pool/maps/serpulo/hidden/69.msav} lab2.js > /dev/null; echo "host ${2:-69} attack" > s/in; sh cli.sh >/dev/null; sh m.sh "join 127.0.0.1:6767 Tester" >/dev/null; sleep 4; sh m.sh "auto on" >/dev/null; grep -a "LAB ready" s/log | sed 's/\x1b\[[0-9;]*m//g' | cut -c40-
