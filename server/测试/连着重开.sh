# 重开很多次，看每次「起来了」的时候端口是不是真的开着
for i in $(seq ${1:-12}); do systemctl reset-failed mindustry; systemctl restart mindustry; if ss -Hlnt "sport = :6567" | grep -q 6567; then echo -n "好 "; else echo -n "没开 "; journalctl -u mindustry -n 12 -o cat --no-pager; fi; done; echo
