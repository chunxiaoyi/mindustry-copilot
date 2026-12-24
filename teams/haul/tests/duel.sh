#!/bin/bash
# duel.sh out n seed waves maps-file : the plain attack, the plain dive and ours with the same number of zeniths
O=$1; n=$2; s=$3; w=$4; M=$5; B=${B:-b6}; export B
{ ./raids.sh "unit=zenith limit=45 warm=10 seed=$s waves=$w n=$n mode=attack item=none target=core route=2 who=plain" $(cat $M)
./raids.sh "unit=zenith limit=25 warm=10 seed=$s waves=$w n=$n mode=crash item=blast-compound target=core route=2 who=fool" $(cat $M)
./raids.sh "unit=zenith limit=60 warm=10 seed=$s waves=$w n=$n mode=crash item=blast-compound target=best who=ours say=1" $(cat $M); } 2>&1 | grep '=>\|rror\|xception' > $O
