#!/bin/sh
# 清场：除了核心全拆，兵清掉，核心装满
~/net/srv.sh "js Groups.build.each(b=>b.team==Team.sharded&&!(b instanceof CoreBlock.CoreBuild),b=>b.tile.removeNet());Groups.unit.each(u=>u.team==Team.crux,u=>u.kill());Groups.build.size()" ; ~/net/srv.sh fillitems
