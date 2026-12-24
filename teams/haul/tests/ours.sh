#!/bin/bash
# ours.sh out n seed waves maps-file extra
O=$1; B=${B:-b6}; export B
./raids.sh "unit=zenith limit=60 warm=10 seed=$3 waves=$4 n=$2 mode=crash item=blast-compound target=best who=ours say=1 $6" $(cat $5) 2>&1 | grep '=>\|rror\|xception' > $O
