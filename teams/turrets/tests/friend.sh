#!/bin/sh
# friend.sh x y 炮x 炮y [只看]：在 x,y 放一块队友的微型处理器，接上那门炮（只看：只读弹量，不瞄）
c="radar enemy any any distance turret1 1 t\\ncontrol shootp turret1 t 1 0 0\\n"; [ -n "$5" ] && c="sensor a turret1 @ammo\\n"
~/net/srv.sh "js var t=Vars.world.tile($1,$2);t.setNet(Blocks.microProcessor,Team.sharded,0);var g=Vars.world.build($3,$4);var n=LogicBlock.getLinkName(g.block)+'1';Call.tileConfig(null,t.build,LogicBlock.compress('$c'.split('turret1').join(n),Seq.with(new LogicBlock.LogicLink(g.tileX()-$1,g.tileY()-$2,n,true))));t.build.links.size+' '+t.build.executor.instructions.length"
