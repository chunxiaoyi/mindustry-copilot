#!/bin/sh
# all.sh "scenes" first-seed count: a table of passes; logs in out/
cd "$(dirname "$0")"; mkdir -p out
for S in $1; do for v in 0 1; do
  CHIEF_LOG=1 timeout ${T:-300} ./run.sh $S v=$v seed=${2:-1} seeds=${3:-1} > out/$S-$v.log 2>&1
  printf '%s v%s %s/%s fails: %s\n' $S $v "$(grep -c '"pass":true' out/$S-$v.log)" "${3:-1}" "$(grep '"pass":false' out/$S-$v.log | sed 's/.*"seed":\([0-9]*\).*"why":"\([^"]*\)".*/\1:\2/' | tr '\n' ' ')"
done; done
