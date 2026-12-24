# source: c = Claude's client (data2), x = the other player (data3)
. ${MC_WORK:-$HOME/mindustry}/env.sh
c(){ MDT_DATA=${MC_WORK:-$HOME/mindustry}/data2 timeout 100 python3 ${MC_WORK:-$HOME/mindustry}/mdt "$@"; }
x(){ MDT_DATA=${MC_WORK:-$HOME/mindustry}/data3 timeout 100 python3 ${MC_WORK:-$HOME/mindustry}/mdt "$@"; }
srv(){ echo "$*" > ${MC_WORK:-$HOME/mindustry}/server/in; sleep 0.4; tail -${N:-3} ${MC_WORK:-$HOME/mindustry}/server/server.log | sed 's/\x1b\[[0-9;]*m//g'; }
