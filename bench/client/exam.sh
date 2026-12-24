#!/bin/bash
# exam.sh <data folder> <minutes> <seed> <n>: everything on at once on n maps drawn from the pool
cd ${MC_WORK:-$HOME/mindustry}; P=${MC_REPO:?path of this repository}/data/maps; l=()
while IFS=$'\t' read -r src file rest; do case $src in 社区) l+=("$P/$file");; 自带) l+=("pool/$file");; esac; done < <(python3 -I $P/draw.py $4 分层 种子=$3)
python3 mod/tests/together.py $1 $2 "${l[@]}"
