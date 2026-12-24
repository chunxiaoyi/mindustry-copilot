#!/bin/sh
unset JAVA_TOOL_OPTIONS; export MDT_DATA=$HOME/net/client/data
exec timeout 110 python3 $HOME/net/client/mdt "$@"
