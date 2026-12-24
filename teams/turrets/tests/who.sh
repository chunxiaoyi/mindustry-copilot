#!/bin/sh
# 每门炮有几块处理器在瞄它：应该都是 0 或 1
~/net/srv.sh "js var ts=[],ps=[];Groups.build.each(b=>{if(b instanceof Turret.TurretBuild)ts.push(b);if(b instanceof LogicBlock.LogicBuild&&b.code.indexOf('control shoot')>=0)ps.push(b)});ts.map(b=>{var n=[];ps.forEach(p=>{for(var i=0;i<p.links.size;i++){var k=p.links.get(i);if(Vars.world.build(k.x,k.y)==b)n.push((p.code.indexOf('claude')>=0?'ours':'friend')+'@'+p.tileX()+','+p.tileY())}});return b.block.name+'@'+b.tileX()+','+b.tileY()+' <- '+(n.length?n.join('+'):'nobody')+(n.length>1?' !!TWO':'')}).join(' | ')"
