#!/bin/bash
cd /tmp/work/net; sh srv.sh Fork lab.js; sh cli.sh > /dev/null; sh m.sh "join 127.0.0.1:6767 Tester" | tail -2; sleep 3; sh m.sh "auto army off" | tail -1; sh m.sh "auto on" | tail -1
