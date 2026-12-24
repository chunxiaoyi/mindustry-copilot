#!/bin/bash
O=$1; shift; : > $O
for s in "$@"; do B=b8 ./raids.sh "unit=${U:-zenith} limit=30 warm=8 seed=$s waves=10 n=mix mode=crash item=blast-compound target=random say=1 upto=20000 $X" $(cat base.txt) 2>&1 | grep --line-buffered '=>\|rror\|xception' >> $O; done
